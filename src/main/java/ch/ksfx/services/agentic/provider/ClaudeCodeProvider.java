package ch.ksfx.services.agentic.provider;

import ch.ksfx.model.Agent;
import ch.ksfx.model.AgenticAccess;
import ch.ksfx.model.AgenticAuthMode;
import ch.ksfx.model.AgenticConfig;
import ch.ksfx.services.agentic.ClaudeCliEnvironment;
import ch.ksfx.services.agentic.PromptRenderPointService;
import ch.ksfx.services.systemlogger.SystemLogger;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Anthropic's Claude Code CLI ({@code claude -p ... --output-format stream-json}) - the provider
 * every agent ran on before providers existed. Moved here unchanged from AgentTurnService
 * (2026-12-03): command line, credentials (API key / setup token as env var, OAuth via the host's
 * credentials file), the appended system prompt as a file plus the prompt-render-point workaround,
 * and the stream-json parser.
 */
@Service
public class ClaudeCodeProvider implements AgentCliProvider
{
    private final PromptRenderPointService promptRenderPointService;
    private final SystemLogger systemLogger;

    public ClaudeCodeProvider(PromptRenderPointService promptRenderPointService, SystemLogger systemLogger)
    {
        this.promptRenderPointService = promptRenderPointService;
        this.systemLogger = systemLogger;
    }

    @Override
    public String id()
    {
        return "claude";
    }

    @Override
    public String displayName()
    {
        return "Claude CLI";
    }

    @Override
    public String containerExecutable()
    {
        return "claude";
    }

    @Override
    public String npmPackage()
    {
        return "@anthropic-ai/claude-code";
    }

    @Override
    public String hostExecutable(AgenticConfig config)
    {
        return config.getClaudeCliPath();
    }

    /**
     * OAUTH mode keeps its token in a credentials file, which the CLI now looks for in the agent's
     * provider directory (CLAUDE_CONFIG_DIR) rather than in ~/.claude. So before every turn the
     * host's live ~/.claude/.credentials.json (refreshed by the host's own interactive login) is
     * copied there - for Docker and non-Docker agents alike, since the provider directory is a host
     * path either way (bind-mounted into the container). Copied fresh each turn, never mounted or
     * symlinked: the CLI refreshes the file by atomic rename, which would sever a symlink and
     * freeze a stale token (see AgenticDockerService.buildRunCommand's comment, ksfx/ksfx#41).
     * Best-effort - a failure here surfaces as the CLI's own "Not logged in" downstream.
     * No-op for API_KEY/SETUP_TOKEN, where the token travels as an environment variable.
     */
    @Override
    public void prepareCredentials(Path providerDir, AgenticAccess access)
    {
        if (access == null || access.getAuthMode() != AgenticAuthMode.OAUTH) {
            return;
        }

        Path hostCredentials = Paths.get(System.getProperty("user.home"), ".claude", ".credentials.json");

        if (!Files.isRegularFile(hostCredentials)) {
            return;
        }

        try {
            Path target = providerDir.resolve(".credentials.json");
            Files.copy(hostCredentials, target, StandardCopyOption.REPLACE_EXISTING);

            try {
                Files.setPosixFilePermissions(target, PosixFilePermissions.fromString("rw-------"));
            } catch (UnsupportedOperationException e) {
                // Windows - no POSIX permissions, the directory ACL has to do.
            }
        } catch (IOException e) {
            systemLogger.logMessage("AGENTIC", "Could not copy the OAuth credentials into '" + providerDir + "' - "
                    + "the next turn will likely fail with 'Not logged in' if this doesn't clear up on retry.", e);
        }
    }

    /**
     * The appended system prompt (scheduling instructions + downloads/ convention + the agent's own
     * prompt) is written to a file and passed via --append-system-prompt-file instead of
     * --append-system-prompt <text> directly - Java's ProcessBuilder on Windows (confirmed
     * empirically, JDK 8) silently truncates long command-line arguments containing many embedded
     * double quotes (this prompt's curl/JSON examples have several), dropping everything after a
     * certain point with no error. A short file path as the actual argument sidesteps that
     * entirely. For a Docker-isolated agent the file has to live inside the bind-mounted workspace
     * (a host temp file wouldn't be visible to `docker exec`); for a host agent a plain temp file is
     * simplest. Deleted again after the turn either way.
     *
     * A resumed session would keep the CLI's stored prompt - see PromptRenderPointService.
     */
    @Override
    public PromptFile writeSystemPrompt(Agent agent, AgenticAccess access, Path workspace, Path providerDir, String prompt, boolean docker, String agentWorkspaceInContainer) throws IOException
    {
        Path file = docker
                ? workspace.resolve(".agentic-system-prompt.txt")
                : Files.createTempFile("agentic-system-prompt-", ".txt");
        Files.write(file, prompt.getBytes(StandardCharsets.UTF_8));
        promptRenderPointService.renderPointIfPromptChanged(providerDir, agent, prompt);

        // Inside the container the workspace is bind-mounted at agentWorkspaceInContainer - the
        // file is a host path under that same folder, so this is just its container-side view.
        String pathForCli = docker ? agentWorkspaceInContainer + "/" + file.getFileName() : file.toAbsolutePath().toString();

        return new PromptFile(file, pathForCli);
    }

    @Override
    public List<String> arguments(Agent agent, AgenticAccess access, String executable, String userMessage, String promptPathForCli)
    {
        List<String> args = new ArrayList<>();
        args.add(executable);
        args.add("-p");
        args.add(userMessage);
        args.add("--output-format");
        args.add("stream-json");
        args.add("--verbose");
        args.add("--permission-mode");
        args.add(!isBlank(agent.getPermissionMode()) ? agent.getPermissionMode() : !isBlank(access.getDefaultPermissionMode()) ? access.getDefaultPermissionMode() : "default");

        String model = !isBlank(agent.getModel()) ? agent.getModel() : access.getDefaultModel(); // same chain as EffectiveModelService
        if (!isBlank(model)) {
            args.add("--model");
            args.add(model);
        }

        if (!isBlank(agent.getClaudeSessionId())) {
            args.add("--resume");
            args.add(agent.getClaudeSessionId());
        }

        args.add("--append-system-prompt-file");
        args.add(promptPathForCli);

        return args;
    }

    /**
     * API_KEY -> ANTHROPIC_API_KEY, SETUP_TOKEN -> CLAUDE_CODE_OAUTH_TOKEN (mutually exclusive
     * credential kinds - see AgenticAuthMode), OAUTH -> no credential variable at all, the CLI
     * uses the credentials file (prepareCredentials). The CLI's own state goes to the agent's
     * provider directory instead of ~/.claude.
     */
    @Override
    public Map<String, String> environment(AgenticAccess access, String providerDirForCli)
    {
        Map<String, String> env = new LinkedHashMap<>();
        String authEnvVar = ClaudeCliEnvironment.authEnvironmentVariableName(access.getAuthMode());

        if (authEnvVar != null) {
            env.put(authEnvVar, access.getApiKey());
        }

        env.put("CLAUDE_CONFIG_DIR", providerDirForCli);

        return env;
    }

    /** Stream-json carries no state across lines that KSFX needs - one stateless reader. */
    @Override
    public TurnParser parser(Agent agent, AgenticAccess access, Path providerDir)
    {
        return this::handleEvent;
    }

    /** One stream-json line - see the event types of `claude -p --output-format stream-json --verbose`. */
    void handleEvent(JsonNode event, TurnEvents events)
    {
        String type = event.path("type").asText("");

        if ("system".equals(type) && "init".equals(event.path("subtype").asText(""))) {
            // The CLI announces the effective model here - the ground truth, independent of what
            // the config chain asked for (or didn't).
            events.model(event.hasNonNull("model") ? event.path("model").asText() : null);
        }

        if ("assistant".equals(type)) {
            for (JsonNode contentBlock : event.path("message").path("content")) {
                String blockType = contentBlock.path("type").asText("");

                if ("text".equals(blockType)) {
                    events.text(contentBlock.path("text").asText(""));
                } else if ("tool_use".equals(blockType)) {
                    events.toolUse(contentBlock.path("name").asText("tool"), contentBlock.path("input"));
                }
            }
        } else if ("user".equals(type)) {
            for (JsonNode contentBlock : event.path("message").path("content")) {
                if ("tool_result".equals(contentBlock.path("type").asText(""))) {
                    events.toolResult(contentBlock.path("content").isTextual()
                            ? contentBlock.path("content").asText()
                            : contentBlock.path("content").toString());
                }
            }
        } else if ("rate_limit_event".equals(type)) {
            JsonNode info = event.path("rate_limit_info");
            events.rateLimit(
                    info.path("status").asText(null),
                    info.path("rateLimitType").asText(null),
                    info.hasNonNull("resetsAt") ? info.path("resetsAt").asLong() : null,
                    info.path("overageStatus").asText(null),
                    info.hasNonNull("overageResetsAt") ? info.path("overageResetsAt").asLong() : null,
                    info.hasNonNull("isUsingOverage") ? info.path("isUsingOverage").asBoolean() : null);
        } else if ("result".equals(type)) {
            if (event.hasNonNull("session_id")) {
                events.sessionId(event.path("session_id").asText());
            }

            JsonNode usage = event.path("usage");
            events.usage(
                    usage.hasNonNull("input_tokens") ? usage.path("input_tokens").asInt() : null,
                    usage.hasNonNull("output_tokens") ? usage.path("output_tokens").asInt() : null,
                    usage.hasNonNull("cache_creation_input_tokens") ? usage.path("cache_creation_input_tokens").asInt() : null,
                    usage.hasNonNull("cache_read_input_tokens") ? usage.path("cache_read_input_tokens").asInt() : null,
                    event.hasNonNull("duration_ms") ? event.path("duration_ms").asInt() : null);
        }
    }

    private static boolean isBlank(String value)
    {
        return value == null || value.trim().isEmpty();
    }
}
