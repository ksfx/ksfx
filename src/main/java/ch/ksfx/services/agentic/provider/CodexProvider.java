package ch.ksfx.services.agentic.provider;

import ch.ksfx.model.Agent;
import ch.ksfx.model.AgenticAccess;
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
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * OpenAI's Codex CLI ({@code codex exec --json}), API key only for now. Verified 2026-12-04 against
 * the real CLI 0.173.0 talking to a local Responses API stub (no OpenAI key at hand):
 *
 * - State: CODEX_HOME = {@code <agent provider dir>/codex} (a subdirectory of the agent's provider
 *   directory, so it moves, mounts into the project container and is backed up with it).
 * - Credential: CODEX_API_KEY (read by `codex exec`).
 * - Our appended system prompt: {@code developer_instructions} in the profile file
 *   {@code $CODEX_HOME/ksfx.config.toml}, selected with {@code -p ksfx} - Codex sends it as its own
 *   developer message. A file, not a -c argument: long quoted text on the command line is what
 *   broke on Windows before (see ClaudeCodeProvider).
 * - Resume: {@code codex exec [options] resume <thread id> <message>} - options BEFORE the
 *   subcommand. A resumed thread replays its old developer message and ignores a changed
 *   developer_instructions (like Claude's prompt snapshot), so a changed prompt goes in front of
 *   the next message (PromptFile.messagePrefix).
 * - Workspaces are not git repositories: --skip-git-repo-check.
 * - stdin must be closed, else it waits for input ("Reading additional input from stdin...") -
 *   AgentTurnService redirects stdin from the null device for every provider.
 * - JSONL events: thread.started {thread_id}, turn.started, item.started/updated/completed {item:
 *   agent_message | reasoning | command_execution | file_change | mcp_tool_call | web_search |
 *   todo_list | error}, turn.completed {usage - the THREAD's totals, not the turn's}, turn.failed
 *   {error}, error {message}. Codex does not report the model; the configured one is shown.
 */
@Service
public class CodexProvider implements AgentCliProvider
{
    static final String STATE_SUBDIRECTORY = "codex";
    static final String PROFILE = "ksfx";
    private static final String PROMPT_HASH_FILE = "ksfx-prompt.sha256";
    private static final String USAGE_FILE = "ksfx-thread-usage.json";

    private final ObjectMapper objectMapper;
    private final SystemLogger systemLogger;

    public CodexProvider(ObjectMapper objectMapper, SystemLogger systemLogger)
    {
        this.objectMapper = objectMapper;
        this.systemLogger = systemLogger;
    }

    @Override
    public String id()
    {
        return "codex";
    }

    @Override
    public String displayName()
    {
        return "Codex CLI";
    }

    @Override
    public String containerExecutable()
    {
        return "codex";
    }

    @Override
    public String npmPackage()
    {
        return "@openai/codex";
    }

    @Override
    public String hostExecutable(AgenticConfig config)
    {
        return config.getCodexCliPath() != null && !config.getCodexCliPath().trim().isEmpty() ? config.getCodexCliPath().trim() : "codex";
    }

    @Override
    public void prepareCredentials(Path providerDir, AgenticAccess access)
    {
        // API key only - it travels as CODEX_API_KEY (environment).
    }

    @Override
    public PromptFile writeSystemPrompt(Agent agent, Path workspace, Path providerDir, String prompt, boolean docker, String agentWorkspaceInContainer) throws IOException
    {
        Path codexHome = providerDir.resolve(STATE_SUBDIRECTORY);
        Files.createDirectories(codexHome);

        // A TOML basic string is a JSON string (same escapes; Jackson does not escape '/', which
        // TOML would reject) - no hand-rolled quoting.
        String profile = "# Written by KSFX before every turn - the agent's platform instructions.\n"
                + "developer_instructions = " + objectMapper.writeValueAsString(prompt) + "\n";
        Files.write(codexHome.resolve(PROFILE + ".config.toml"), profile.getBytes(StandardCharsets.UTF_8));

        return new PromptFile(null, null, instructionsUpdate(codexHome, agent.getClaudeSessionId(), prompt));
    }

    /**
     * A resumed thread keeps the developer message it started with. When the prompt changed since
     * (hash per agent, next to the CLI state), the new instructions go in front of this turn's
     * message. A new thread needs nothing - it starts with the current profile.
     */
    private String instructionsUpdate(Path codexHome, String sessionId, String prompt)
    {
        try {
            String hash = sha256(prompt);
            Path hashFile = codexHome.resolve(PROMPT_HASH_FILE);
            String[] stored = Files.exists(hashFile) ? new String(Files.readAllBytes(hashFile), StandardCharsets.UTF_8).trim().split("\\s+") : new String[0];
            String storedHash = stored.length > 0 ? stored[0] : null;
            String storedSession = stored.length > 1 ? stored[1] : "";
            boolean resumed = sessionId != null && !sessionId.isEmpty();
            boolean sameThread = resumed && (storedSession.isEmpty() || storedSession.equals(sessionId));

            Files.write(hashFile, (hash + " " + (resumed ? sessionId : "") + "\n").getBytes(StandardCharsets.UTF_8));

            if (sameThread && storedHash != null && !storedHash.equals(hash)) {
                return "<ksfx_platform_instructions_update>\n"
                        + "Your platform instructions have changed. From now on they read as follows and replace the earlier ones:\n\n"
                        + prompt
                        + "\n</ksfx_platform_instructions_update>\n\n";
            }
        } catch (Exception e) {
            systemLogger.logMessage("AGENTIC", "Codex: could not check for changed instructions - the turn runs with the thread's earlier ones", e);
        }

        return null;
    }

    /**
     * KSFX permission modes mapped to Codex (headless runs cannot answer approval prompts, so the
     * approval policy is "never" in every case): bypassPermissions -> no sandbox at all (meant for
     * externally isolated runs - our Docker projects); plan -> read-only sandbox; default and
     * acceptEdits -> workspace-write sandbox with network access (the agents call the KSFX API with
     * curl).
     */
    @Override
    public List<String> arguments(Agent agent, AgenticAccess access, String executable, String userMessage, String promptPathForCli)
    {
        String permissionMode = agent.getPermissionMode() != null && !agent.getPermissionMode().trim().isEmpty() ? agent.getPermissionMode().trim()
                : access.getDefaultPermissionMode() != null && !access.getDefaultPermissionMode().trim().isEmpty() ? access.getDefaultPermissionMode().trim() : "default";

        List<String> args = new ArrayList<>();
        args.add(executable);
        args.add("exec");
        args.add("--json");
        args.add("--skip-git-repo-check");
        args.add("-p");
        args.add(PROFILE);

        if ("bypassPermissions".equals(permissionMode)) {
            args.add("--dangerously-bypass-approvals-and-sandbox");
        } else if ("plan".equals(permissionMode)) {
            args.add("-s");
            args.add("read-only");
        } else {
            args.add("-s");
            args.add("workspace-write");
            args.add("-c");
            args.add("sandbox_workspace_write.network_access=true");
        }

        String model = AgentCliProvider.configuredModel(agent, access);
        if (model != null) {
            args.add("-m");
            args.add(model);
        }

        String sessionId = agent.getClaudeSessionId();
        if (sessionId != null && !sessionId.isEmpty()) {
            args.add("resume");
            args.add(sessionId);
        }

        args.add(userMessage);

        return args;
    }

    @Override
    public Map<String, String> environment(AgenticAccess access, String providerDirForCli)
    {
        Map<String, String> env = new LinkedHashMap<>();
        env.put("CODEX_API_KEY", access.getApiKey());
        env.put("CODEX_HOME", providerDirForCli + "/" + STATE_SUBDIRECTORY);

        return env;
    }

    @Override
    public TurnParser parser(Agent agent, Path providerDir)
    {
        return new CodexTurnParser(providerDir.resolve(STATE_SUBDIRECTORY).resolve(USAGE_FILE));
    }

    /**
     * One Codex turn. turn.completed reports the THREAD's total usage (codex-rs exec:
     * usage_from_last_total), KSFX stores per turn - so the totals of the thread's previous turn are
     * kept next to the CLI state and subtracted.
     */
    private class CodexTurnParser implements TurnParser
    {
        private final Path usageFile;
        private String threadId;
        private JsonNode totals;

        CodexTurnParser(Path usageFile)
        {
            this.usageFile = usageFile;
        }

        @Override
        public void handleEvent(JsonNode event, TurnEvents events)
        {
            switch (event.path("type").asText("")) {
                case "thread.started":
                    if (event.hasNonNull("thread_id")) {
                        threadId = event.path("thread_id").asText();
                        events.sessionId(threadId);
                    }
                    break;
                case "item.started":
                    itemStarted(event.path("item"), events);
                    break;
                case "item.completed":
                    itemCompleted(event.path("item"), events);
                    break;
                case "turn.completed":
                    totals = event.path("usage");
                    usage(totals, previousTotals(), events);
                    break;
                case "turn.failed":
                    events.error(event.path("error").path("message").asText("Codex turn failed"));
                    break;
                default:
                    // turn.started, item.updated, top-level "error" (reconnect notices - the final
                    // failure comes as turn.failed): nothing to show
            }
        }

        @Override
        public void finish()
        {
            if (threadId == null || totals == null) {
                return;
            }

            try {
                ObjectNode record = objectMapper.createObjectNode();
                record.put("thread", threadId);
                record.set("totals", totals);
                Files.write(usageFile, objectMapper.writeValueAsBytes(record));
            } catch (IOException e) {
                systemLogger.logMessage("AGENTIC", "Codex: could not store the thread's usage totals - the next turn's usage will be too high", e);
            }
        }

        /** The thread's totals after its previous turn, or null for a new thread. */
        private JsonNode previousTotals()
        {
            try {
                if (threadId != null && Files.exists(usageFile)) {
                    JsonNode record = objectMapper.readTree(usageFile.toFile());
                    return threadId.equals(record.path("thread").asText()) ? record.path("totals") : null;
                }
            } catch (IOException e) {
                systemLogger.logMessage("AGENTIC", "Codex: could not read the thread's previous usage totals", e);
            }

            return null;
        }
    }

    /** Commands are shown when they start, so the chat says what the agent is doing while it runs. */
    private void itemStarted(JsonNode item, TurnEvents events)
    {
        if ("command_execution".equals(item.path("type").asText(""))) {
            ObjectNode input = objectMapper.createObjectNode();
            input.put("command", item.path("command").asText(""));
            events.toolUse("Shell", input);
        }
    }

    private void itemCompleted(JsonNode item, TurnEvents events)
    {
        switch (item.path("type").asText("")) {
            case "agent_message":
                events.text(item.path("text").asText(""));
                break;
            case "command_execution":
                String output = item.path("aggregated_output").asText("");
                String status = item.path("status").asText("");
                events.toolResult(item.hasNonNull("exit_code") && item.path("exit_code").asInt() != 0
                        ? output + "\n[exit code " + item.path("exit_code").asInt() + "]"
                        : "declined".equals(status) ? "[declined]" : output);
                break;
            case "file_change":
                ObjectNode changes = objectMapper.createObjectNode();
                changes.set("changes", item.path("changes"));
                events.toolUse("Edit files", changes);
                events.toolResult(item.path("status").asText(""));
                break;
            case "mcp_tool_call":
                events.toolUse(item.path("server").asText("mcp") + "/" + item.path("tool").asText("tool"), item.path("arguments"));
                events.toolResult(item.hasNonNull("error") ? "error: " + item.path("error").path("message").asText("")
                        : item.path("result").path("content").toString());
                break;
            case "web_search":
                ObjectNode query = objectMapper.createObjectNode();
                query.put("query", item.path("query").asText(""));
                events.toolUse("Web search", query);
                events.toolResult(item.hasNonNull("results") ? item.path("results").toString() : "");
                break;
            case "todo_list":
                ObjectNode todos = objectMapper.createObjectNode();
                todos.set("items", item.path("items"));
                events.toolUse("Plan", todos);
                break;
            default:
                // reasoning (not shown, like Claude's thinking), error items (warnings such as
                // "model metadata not found" - a failed turn arrives as turn.failed)
        }
    }

    /**
     * Per-turn usage = thread totals now - thread totals after the previous turn. OpenAI counts
     * cached input inside input_tokens; KSFX (like Claude's usage) keeps input and cache reads
     * apart - input = input_tokens - cached_input_tokens. Reasoning tokens are part of output_tokens.
     */
    private void usage(JsonNode now, JsonNode before, TurnEvents events)
    {
        long input = delta(now, before, "input_tokens");
        long cached = delta(now, before, "cached_input_tokens");

        events.usage(
                (int) (input - cached),
                (int) delta(now, before, "output_tokens"),
                (int) delta(now, before, "cache_write_input_tokens"),
                (int) cached,
                null);
    }

    private static long delta(JsonNode now, JsonNode before, String field)
    {
        long value = now.path(field).asLong(0) - (before != null ? before.path(field).asLong(0) : 0);
        return Math.max(0, value); // a reset counter (e.g. after a compaction) never yields negative usage
    }

    private static String sha256(String text) throws Exception
    {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder();

        for (byte b : digest) {
            hex.append(String.format("%02x", b));
        }

        return hex.toString();
    }
}
