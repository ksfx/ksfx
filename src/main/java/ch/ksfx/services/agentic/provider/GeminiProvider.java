package ch.ksfx.services.agentic.provider;

import ch.ksfx.model.Agent;
import ch.ksfx.model.AgenticAccess;
import ch.ksfx.model.AgenticAuthMode;
import ch.ksfx.model.AgenticConfig;
import ch.ksfx.services.systemlogger.SystemLogger;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Google's Gemini CLI ({@code gemini -p ... -o stream-json}) with an API key or a Google login. Verified
 * 2026-12-04 against the real CLI 0.72.0 talking to a local Gemini API stub (no Google key at hand):
 *
 * - State: GEMINI_CLI_HOME = {@code <agent provider dir>/gemini}; the CLI keeps everything in
 *   {@code $GEMINI_CLI_HOME/.gemini} (settings, sessions under tmp/<workspace dir name>/chats).
 * - Credential: API_KEY -> GEMINI_API_KEY. SETUP_TOKEN ("Google login") -> the content of the
 *   {@code ~/.gemini/oauth_creds.json} a `gemini` login (Login with Google) wrote on any computer,
 *   pasted into the access; KSFX puts it into the agent's {@code .gemini/oauth_creds.json}. The
 *   headless CLI loads cached credentials fine, but cannot log in itself (the code-paste flow needs
 *   an interactive terminal). Google refresh tokens are not single-use, so copies are safe (unlike
 *   Codex). The auth type must be in settings.json ({@code security.auth.selectedType} =
 *   gemini-api-key / oauth-personal) - without it a headless run guesses from the environment and
 *   fails with "Invalid auth method selected" as soon as e.g. GOOGLE_GEMINI_BASE_URL is set.
 * - Our appended system prompt: the global context file {@code $GEMINI_CLI_HOME/.gemini/GEMINI.md}.
 *   Gemini puts it into the system instruction and re-reads it on EVERY run, resumed sessions
 *   included - unlike Claude and Codex there is no stale-prompt problem. (GEMINI_SYSTEM_MD would
 *   replace Gemini's own system prompt with its tool instructions - not what we want.) A GEMINI.md
 *   in the agent's workspace is read in addition, like CLAUDE.md for Claude.
 * - Resume: {@code --resume <session id>}; an unknown id ends with exit code 42 and a plain-text
 *   message on stderr.
 * - Headless runs cannot ask for approval: in every approval mode except yolo the CLI does not
 *   even register its shell tool ("Tool run_shell_command not found"), so an agent that should use
 *   curl (KSFX API) or build things needs bypassPermissions.
 * - --skip-trust: workspaces are not "trusted folders" otherwise.
 * - stream-json events: init {session_id, model}, message {role, content, delta - answer text
 *   arrives in chunks}, tool_use {tool_name, tool_id, parameters}, tool_result {tool_id, status,
 *   output, error}, error {severity, message}, result {status, error, stats - THIS run's usage:
 *   input_tokens incl. cached, cached, input = without cached, output_tokens, duration_ms}.
 */
@Service
public class GeminiProvider implements AgentCliProvider
{
    static final String STATE_SUBDIRECTORY = "gemini";
    private static final String OAUTH_CREDENTIALS_FILE = "oauth_creds.json";

    private final ObjectMapper objectMapper;
    private final SystemLogger systemLogger;

    public GeminiProvider(ObjectMapper objectMapper, SystemLogger systemLogger)
    {
        this.objectMapper = objectMapper;
        this.systemLogger = systemLogger;
    }

    @Override
    public String id()
    {
        return "gemini";
    }

    @Override
    public String displayName()
    {
        return "Gemini CLI";
    }

    @Override
    public String containerExecutable()
    {
        return "gemini";
    }

    @Override
    public String npmPackage()
    {
        return "@google/gemini-cli";
    }

    @Override
    public String hostExecutable(AgenticConfig config)
    {
        return config.getGeminiCliPath() != null && !config.getGeminiCliPath().trim().isEmpty() ? config.getGeminiCliPath().trim() : "gemini";
    }

    @Override
    public void prepareCredentials(Path providerDir, AgenticAccess access)
    {
        if (access.getAuthMode() != AgenticAuthMode.SETUP_TOKEN) {
            return; // API key: GEMINI_API_KEY (environment)
        }

        try {
            JsonNode pasted = objectMapper.readTree(access.getApiKey());
            Path geminiDir = providerDir.resolve(STATE_SUBDIRECTORY).resolve(".gemini");
            Path credentials = geminiDir.resolve(OAUTH_CREDENTIALS_FILE);
            Files.createDirectories(geminiDir);

            // The CLI rewrites the file with every refreshed access token - only a different login
            // (other refresh token) replaces it, so a turn does not start with an expired token.
            if (Files.isRegularFile(credentials)) {
                JsonNode current = objectMapper.readTree(credentials.toFile());
                if (current.path("refresh_token").asText("").equals(pasted.path("refresh_token").asText())) {
                    return;
                }
            }

            Files.write(credentials, objectMapper.writeValueAsBytes(pasted));

            try {
                Files.setPosixFilePermissions(credentials, PosixFilePermissions.fromString("rw-------"));
            } catch (UnsupportedOperationException e) {
                // Windows - no POSIX permissions, the directory ACL has to do.
            }
        } catch (IOException e) {
            systemLogger.logMessage("AGENTIC", "Gemini: could not write the Google login into '" + providerDir + "'", e);
        }
    }

    @Override
    public String credentialProblem(AgenticAccess access, Path providerDir)
    {
        if (access.getAuthMode() != AgenticAuthMode.SETUP_TOKEN) {
            return null;
        }

        String problem = googleLoginProblem(objectMapper, access.getApiKey());

        return problem != null ? "The Google login of the access '" + access.getName() + "' is not usable: " + problem : null;
    }

    /**
     * Whether a pasted Google login (oauth_creds.json) can work: JSON with a refresh token - the
     * access token in it expires within the hour, the refresh token is what lasts. Null if fine.
     */
    public static String googleLoginProblem(ObjectMapper objectMapper, String pasted)
    {
        if (pasted == null || pasted.trim().isEmpty()) {
            return "nothing pasted - paste the content of ~/.gemini/oauth_creds.json.";
        }

        try {
            JsonNode credentials = objectMapper.readTree(pasted);

            if (!credentials.isObject() || credentials.path("refresh_token").asText("").isEmpty()) {
                return "no refresh_token in it - paste the whole content of ~/.gemini/oauth_creds.json after logging in with `gemini` (Login with Google).";
            }
        } catch (IOException e) {
            return "not JSON - paste the whole content of ~/.gemini/oauth_creds.json.";
        }

        return null;
    }

    @Override
    public PromptFile writeSystemPrompt(Agent agent, AgenticAccess access, Path workspace, Path providerDir, String prompt, boolean docker, String agentWorkspaceInContainer) throws IOException
    {
        Path geminiDir = providerDir.resolve(STATE_SUBDIRECTORY).resolve(".gemini");
        Files.createDirectories(geminiDir);

        writeSettings(geminiDir.resolve("settings.json"), access.getAuthMode() == AgenticAuthMode.SETUP_TOKEN ? "oauth-personal" : "gemini-api-key");
        Files.write(geminiDir.resolve("GEMINI.md"), prompt.getBytes(StandardCharsets.UTF_8));

        return new PromptFile(null, null);
    }

    /**
     * The settings KSFX needs, merged into whatever is there (an agent may have changed others with
     * the CLI): the auth type, no update checks or usage statistics from a server process.
     */
    private void writeSettings(Path settingsFile, String authType) throws IOException
    {
        ObjectNode settings = null;

        if (Files.exists(settingsFile)) {
            try {
                JsonNode existing = objectMapper.readTree(settingsFile.toFile());
                settings = existing instanceof ObjectNode ? (ObjectNode) existing : null;
            } catch (IOException e) {
                systemLogger.logMessage("AGENTIC", "Gemini: unreadable " + settingsFile + " - replaced with KSFX's settings", e);
            }
        }

        if (settings == null) {
            settings = objectMapper.createObjectNode();
        }

        settings.with("security").with("auth").put("selectedType", authType);
        settings.with("general").put("enableAutoUpdate", false);
        settings.with("general").put("enableAutoUpdateNotification", false);
        settings.with("privacy").put("usageStatisticsEnabled", false);

        Files.write(settingsFile, objectMapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(settings));
    }

    /**
     * KSFX permission modes mapped to Gemini approval modes: bypassPermissions -> yolo (the only
     * headless mode with a shell, see the class comment), acceptEdits -> auto_edit, plan -> plan,
     * default -> default (reading and editing tools, no shell).
     */
    @Override
    public List<String> arguments(Agent agent, AgenticAccess access, String executable, String userMessage, String promptPathForCli)
    {
        String permissionMode = agent.getPermissionMode() != null && !agent.getPermissionMode().trim().isEmpty() ? agent.getPermissionMode().trim()
                : access.getDefaultPermissionMode() != null && !access.getDefaultPermissionMode().trim().isEmpty() ? access.getDefaultPermissionMode().trim() : "default";

        String approvalMode;
        switch (permissionMode) {
            case "bypassPermissions":
                approvalMode = "yolo";
                break;
            case "acceptEdits":
                approvalMode = "auto_edit";
                break;
            case "plan":
                approvalMode = "plan";
                break;
            default:
                approvalMode = "default";
        }

        List<String> args = new ArrayList<>();
        args.add(executable);
        args.add("-o");
        args.add("stream-json");
        args.add("--approval-mode");
        args.add(approvalMode);
        args.add("--skip-trust");

        String model = AgentCliProvider.configuredModel(agent, access);
        if (model != null) {
            args.add("-m");
            args.add(model);
        }

        String sessionId = agent.getClaudeSessionId();
        if (sessionId != null && !sessionId.isEmpty()) {
            args.add("--resume");
            args.add(sessionId);
        }

        // As the -p value, not a positional prompt: a message starting with "-" stays a message.
        args.add("-p");
        args.add(userMessage);

        return args;
    }

    @Override
    public Map<String, String> environment(AgenticAccess access, String providerDirForCli)
    {
        Map<String, String> env = new LinkedHashMap<>();
        if (access.getAuthMode() == AgenticAuthMode.API_KEY) {
            env.put("GEMINI_API_KEY", access.getApiKey());
        }

        env.put("GEMINI_CLI_HOME", providerDirForCli + "/" + STATE_SUBDIRECTORY);

        return env;
    }

    @Override
    public TurnParser parser(Agent agent, AgenticAccess access, Path providerDir)
    {
        return new GeminiTurnParser();
    }

    /**
     * One Gemini run. Answer text arrives in delta chunks; TurnEvents.text takes whole blocks (it
     * separates blocks with a blank line), so the chunks are collected and handed over as one block
     * when a tool call or the end of the run follows.
     */
    private class GeminiTurnParser implements TurnParser
    {
        private final StringBuilder pendingText = new StringBuilder();
        private TurnEvents events;

        @Override
        public void handleEvent(JsonNode event, TurnEvents events)
        {
            this.events = events;

            switch (event.path("type").asText("")) {
                case "init":
                    if (event.hasNonNull("session_id")) {
                        events.sessionId(event.path("session_id").asText());
                    }
                    if (event.hasNonNull("model")) {
                        events.model(event.path("model").asText());
                    }
                    break;
                case "message":
                    if ("assistant".equals(event.path("role").asText(""))) {
                        pendingText.append(event.path("content").asText(""));
                    }
                    break;
                case "tool_use":
                    flushText(events);
                    events.toolUse(event.path("tool_name").asText("tool"), event.path("parameters"));
                    break;
                case "tool_result":
                    String output = event.path("output").asText("");
                    if ("error".equals(event.path("status").asText(""))) {
                        String message = event.path("error").path("message").asText("");
                        output = "error: " + (message.isEmpty() ? output : message);
                    }
                    events.toolResult(output);
                    break;
                case "error":
                    // Warnings (loop detected, blocked hook) are not failures - only "error" severity is.
                    if ("error".equals(event.path("severity").asText(""))) {
                        events.error(event.path("message").asText("Gemini reported an error"));
                    }
                    break;
                case "result":
                    flushText(events);
                    if ("error".equals(event.path("status").asText(""))) {
                        events.error(event.path("error").path("message").asText("Gemini run failed"));
                    }
                    usage(event.path("stats"), events);
                    break;
                default:
                    // unknown future event types: nothing to show
            }
        }

        @Override
        public void finish()
        {
            // A run cut off before its result event (crashed, stopped) keeps the text it got so far.
            if (events != null) {
                flushText(events);
            }
        }

        private void flushText(TurnEvents events)
        {
            if (pendingText.length() > 0) {
                events.text(pendingText.toString());
                pendingText.setLength(0);
            }
        }
    }

    /**
     * stats are this run's usage (several model calls with tools in between, summed up). Like
     * OpenAI, Gemini counts cached input inside input_tokens; KSFX keeps input and cache reads
     * apart - "input" is already input_tokens - cached.
     */
    private void usage(JsonNode stats, TurnEvents events)
    {
        if (stats.isMissingNode() || stats.isNull()) {
            return;
        }

        events.usage(
                stats.has("input") ? stats.path("input").asInt() : null,
                stats.has("output_tokens") ? stats.path("output_tokens").asInt() : null,
                null,
                stats.has("cached") ? stats.path("cached").asInt() : null,
                stats.has("duration_ms") ? stats.path("duration_ms").asInt() : null);
    }
}
