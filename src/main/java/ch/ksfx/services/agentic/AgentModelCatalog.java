package ch.ksfx.services.agentic;

import ch.ksfx.dao.AgenticConfigDAO;
import ch.ksfx.model.AgenticAuthMode;
import ch.ksfx.model.AgenticConfig;
import ch.ksfx.model.AgenticProvider;
import ch.ksfx.services.agentic.provider.CodexProvider;
import ch.ksfx.services.systemlogger.SystemLogger;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * The models the model dropdowns offer, per provider - asked from the installed CLIs where they can
 * tell (verified 2026-12-09):
 *
 * - Claude Code (2.1.336): no list command, but the SDK protocol answers an {@code initialize}
 *   control request (stream-json input) with the /model picker's list - aliases with display name,
 *   description and, on API keys, prices. Asked with a DUMMY credential of the access's kind: the
 *   list differs between API key (default Opus) and subscription (default Sonnet), but needs no
 *   real key - no secret ever goes into this.
 * - Codex (0.173.0): {@code codex debug models} prints its model catalog; entries with visibility
 *   "list" are the ones its own picker shows.
 * - Gemini (0.72.0): no list in the CLI - a maintained list (its aliases auto/pro/flash/flash-lite
 *   and current ids).
 *
 * Cached per provider (Claude: per API key / subscription) for six hours, filled in the background
 * at startup so the first form does not wait for a CLI. A CLI that is missing or fails (e.g. an
 * instance whose agents all run in Docker, with no CLI on the host) yields the maintained fallback
 * list instead. The dropdown always offers "Other model..." as well - a list is a help, never a limit.
 */
@Service
public class AgentModelCatalog
{
    private static final long CACHE_MS = TimeUnit.HOURS.toMillis(6);
    private static final long FALLBACK_CACHE_MS = TimeUnit.MINUTES.toMillis(10); // retry the CLI soon
    private static final int CLI_TIMEOUT_SECONDS = 45;

    private final AgenticConfigDAO agenticConfigDAO;
    private final CodexProvider codexProvider;
    private final ObjectMapper objectMapper;
    private final SystemLogger systemLogger;

    private final Map<String, Catalog> cache = new ConcurrentHashMap<>();

    public AgentModelCatalog(AgenticConfigDAO agenticConfigDAO, CodexProvider codexProvider, ObjectMapper objectMapper, SystemLogger systemLogger)
    {
        this.agenticConfigDAO = agenticConfigDAO;
        this.codexProvider = codexProvider;
        this.objectMapper = objectMapper;
        this.systemLogger = systemLogger;
    }

    public static class ModelOption
    {
        private final String value;
        private final String label;

        ModelOption(String value, String label)
        {
            this.value = value;
            this.label = label;
        }

        public String getValue() { return value; }
        public String getLabel() { return label; }
    }

    public static class Catalog
    {
        private final List<ModelOption> models;
        /** What "no model set" means on this provider, e.g. "Claude's default (Opus 5.5)". */
        private final String defaultLabel;
        /** "cli" (asked from the installed CLI) or "list" (maintained in KSFX). */
        private final String source;
        private final transient long loadedAt = System.currentTimeMillis();

        Catalog(List<ModelOption> models, String defaultLabel, String source)
        {
            this.models = models;
            this.defaultLabel = defaultLabel;
            this.source = source;
        }

        public List<ModelOption> getModels() { return models; }
        public String getDefaultLabel() { return defaultLabel; }
        public String getSource() { return source; }

        boolean isFresh()
        {
            return System.currentTimeMillis() - loadedAt < ("cli".equals(source) ? CACHE_MS : FALLBACK_CACHE_MS);
        }
    }

    @EventListener(ApplicationReadyEvent.class)
    public void warmUp()
    {
        Thread warmUp = new Thread(() -> {
            catalogFor(AgenticProvider.CLAUDE, AgenticAuthMode.API_KEY);
            catalogFor(AgenticProvider.CLAUDE, AgenticAuthMode.SETUP_TOKEN);
            catalogFor(AgenticProvider.CODEX, AgenticAuthMode.API_KEY);
        }, "agent-model-catalog-warm-up");
        warmUp.setDaemon(true);
        warmUp.start();
    }

    public Catalog catalogFor(AgenticProvider provider, AgenticAuthMode authMode)
    {
        String key = provider == AgenticProvider.CLAUDE ? "CLAUDE-" + (authMode == AgenticAuthMode.API_KEY ? "key" : "subscription") : provider.name();
        Catalog cached = cache.get(key);

        if (cached != null && cached.isFresh()) {
            return cached;
        }

        Catalog loaded;
        switch (provider) {
            case CODEX:
                loaded = codexCatalog();
                break;
            case GEMINI:
                loaded = geminiCatalog();
                break;
            default:
                loaded = claudeCatalog(authMode == AgenticAuthMode.API_KEY);
        }

        cache.put(key, loaded);

        return loaded;
    }

    // ---- Claude ----------------------------------------------------------------------------

    private Catalog claudeCatalog(boolean apiKey)
    {
        AgenticConfig config = agenticConfigDAO.getAgenticConfig();
        Path scratch = null;

        try {
            if (config == null || isBlank(config.getClaudeCliPath())) {
                return claudeFallback();
            }

            scratch = Files.createTempDirectory("ksfx-model-catalog-");
            ProcessBuilder builder = cleanProcess(scratch, config.getClaudeCliPath().trim(), "-p", "--input-format", "stream-json", "--output-format", "stream-json", "--verbose");
            builder.environment().put("CLAUDE_CONFIG_DIR", scratch.toString());
            // A dummy of the access's credential kind - enough for the list, see the class comment.
            builder.environment().put(apiKey ? "ANTHROPIC_API_KEY" : "CLAUDE_CODE_OAUTH_TOKEN", apiKey ? "sk-ant-api03-model-catalog" : "sk-ant-oat01-model-catalog");

            Process process = builder.start();

            try (OutputStream stdin = process.getOutputStream()) {
                stdin.write("{\"type\":\"control_request\",\"request_id\":\"ksfx-models\",\"request\":{\"subtype\":\"initialize\"}}\n".getBytes(StandardCharsets.UTF_8));
            }

            JsonNode models = readUntil(process, line -> {
                JsonNode response = line.path("response").path("response");
                return response.has("models") ? response.path("models") : null;
            });

            if (models == null || !models.isArray() || models.size() == 0) {
                return claudeFallback();
            }

            List<ModelOption> options = new ArrayList<>();
            String defaultModel = null;

            for (JsonNode model : models) {
                if ("default".equals(model.path("value").asText())) {
                    defaultModel = model.path("resolvedModel").asText(null);
                }
            }

            String defaultLabel = "Claude's default";

            for (JsonNode model : models) {
                String value = model.path("value").asText("");
                String description = model.path("description").asText("");

                if (value.isEmpty() || "default".equals(value)) {
                    continue;
                }

                options.add(new ModelOption(value, value + " - " + (description.isEmpty() ? model.path("displayName").asText(value) : description)));

                // "Opus 5.5 · Best for ..." -> "Claude's default (Opus 5.5)"
                if (defaultModel != null && defaultModel.equals(model.path("resolvedModel").asText()) && "Claude's default".equals(defaultLabel)) {
                    defaultLabel = "Claude's default (" + description.split(" · ")[0] + ")";
                }
            }

            return new Catalog(options, defaultLabel, "cli");
        } catch (Exception e) {
            systemLogger.logMessage("AGENTIC", "Model list: could not ask the Claude CLI - the dropdown offers KSFX's own list", e);
            return claudeFallback();
        } finally {
            deleteQuietly(scratch);
        }
    }

    private static Catalog claudeFallback()
    {
        return new Catalog(Arrays.asList(
                new ModelOption("opus", "opus - Opus, for everyday complex tasks"),
                new ModelOption("fable", "fable - Fable, most capable, for the hardest and longest tasks"),
                new ModelOption("sonnet", "sonnet - Sonnet, efficient for routine tasks"),
                new ModelOption("haiku", "haiku - Haiku, fastest for quick answers")),
                "Claude's default", "list");
    }

    // ---- Codex -----------------------------------------------------------------------------

    private Catalog codexCatalog()
    {
        AgenticConfig config = agenticConfigDAO.getAgenticConfig();
        Path scratch = null;

        try {
            if (config == null) {
                return codexFallback();
            }

            scratch = Files.createTempDirectory("ksfx-model-catalog-");
            ProcessBuilder builder = cleanProcess(scratch, codexProvider.hostExecutable(config), "debug", "models");
            builder.environment().put("CODEX_HOME", scratch.toString());
            builder.redirectInput(ProcessBuilder.Redirect.from(new File(isWindows() ? "NUL" : "/dev/null")));

            Process process = builder.start();
            StringBuilder output = new StringBuilder();

            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    output.append(line).append('\n');
                }
            }

            if (!process.waitFor(CLI_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return codexFallback();
            }

            List<JsonNode> listed = new ArrayList<>();
            for (JsonNode model : objectMapper.readTree(output.toString()).path("models")) {
                if ("list".equals(model.path("visibility").asText()) && !model.path("slug").asText("").isEmpty()) {
                    listed.add(model);
                }
            }

            if (listed.isEmpty()) {
                return codexFallback();
            }

            listed.sort(Comparator.comparingInt(model -> model.path("priority").asInt(Integer.MAX_VALUE)));
            List<ModelOption> options = new ArrayList<>();

            for (JsonNode model : listed) {
                String description = model.path("description").asText("");
                String slug = model.path("slug").asText();
                options.add(new ModelOption(slug, slug + " - " + (description.isEmpty() ? model.path("display_name").asText(slug) : description)));
            }

            return new Catalog(options, "Codex's default", "cli");
        } catch (Exception e) {
            systemLogger.logMessage("AGENTIC", "Model list: could not ask the Codex CLI - the dropdown offers KSFX's own list", e);
            return codexFallback();
        } finally {
            deleteQuietly(scratch);
        }
    }

    private static Catalog codexFallback()
    {
        return new Catalog(Collections.emptyList(), "Codex's default", "list");
    }

    // ---- Gemini ----------------------------------------------------------------------------

    private static Catalog geminiCatalog()
    {
        // Aliases and ids of Gemini CLI 0.72.0 (its bundle: GEMINI_MODEL_ALIAS_*, *_GEMINI_*_MODEL).
        return new Catalog(Arrays.asList(
                new ModelOption("auto", "auto - Gemini CLI picks pro or flash per request"),
                new ModelOption("pro", "pro - the current Pro model"),
                new ModelOption("flash", "flash - the current Flash model, faster and cheaper"),
                new ModelOption("flash-lite", "flash-lite - the current Flash-Lite model, fastest"),
                new ModelOption("gemini-3.1-pro-preview", "gemini-3.1-pro-preview"),
                new ModelOption("gemini-3-pro-preview", "gemini-3-pro-preview"),
                new ModelOption("gemini-3-flash-preview", "gemini-3-flash-preview"),
                new ModelOption("gemini-2.5-pro", "gemini-2.5-pro"),
                new ModelOption("gemini-2.5-flash", "gemini-2.5-flash"),
                new ModelOption("gemini-2.5-flash-lite", "gemini-2.5-flash-lite")),
                "Gemini CLI's default", "list");
    }

    // ---- helpers ---------------------------------------------------------------------------

    /**
     * A CLI process with only the environment it needs - never the server's own (which may hold a
     * real ANTHROPIC_API_KEY or the variables of a Claude session KSFX itself runs in).
     */
    private static ProcessBuilder cleanProcess(Path home, String... command)
    {
        ProcessBuilder builder = new ProcessBuilder(command)
                .redirectError(home.resolve("stderr.log").toFile()) // Java 8: no Redirect.DISCARD - the scratch dir is deleted after
                .directory(home.toFile());
        Map<String, String> inherited = System.getenv();
        Map<String, String> env = builder.environment();
        env.clear();

        for (String name : Arrays.asList("PATH", "Path", "SystemRoot", "TEMP", "TMP", "LANG", "APPDATA", "LOCALAPPDATA")) {
            if (inherited.containsKey(name)) {
                env.put(name, inherited.get(name));
            }
        }

        env.put("HOME", home.toString());
        env.put("USERPROFILE", home.toString());

        return builder;
    }

    private interface LineMatcher
    {
        JsonNode match(JsonNode line);
    }

    /** Reads JSON lines until one matches, then ends the process; null on timeout or end of output. */
    private JsonNode readUntil(Process process, LineMatcher matcher) throws Exception
    {
        final JsonNode[] found = new JsonNode[1];

        Thread reader = new Thread(() -> {
            try (BufferedReader lines = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = lines.readLine()) != null) {
                    if (!line.trim().startsWith("{")) {
                        continue;
                    }
                    try {
                        JsonNode match = matcher.match(objectMapper.readTree(line));
                        if (match != null) {
                            found[0] = match;
                            return;
                        }
                    } catch (IOException ignored) {
                        // not JSON - skip
                    }
                }
            } catch (IOException ignored) {
                // process ended
            }
        }, "agent-model-catalog-reader");
        reader.setDaemon(true);
        reader.start();
        reader.join(TimeUnit.SECONDS.toMillis(CLI_TIMEOUT_SECONDS));
        process.destroyForcibly();

        return found[0];
    }

    private static void deleteQuietly(Path directory)
    {
        if (directory == null) {
            return;
        }

        try (java.util.stream.Stream<Path> paths = Files.walk(directory)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
        } catch (IOException ignored) {
            // a leftover temp directory is harmless
        }
    }

    private static boolean isBlank(String value)
    {
        return value == null || value.trim().isEmpty();
    }

    private static boolean isWindows()
    {
        return System.getProperty("os.name").toLowerCase().contains("win");
    }
}
