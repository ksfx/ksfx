package ch.ksfx.services.agentic.provider;

import ch.ksfx.model.Agent;
import ch.ksfx.model.AgenticAccess;
import ch.ksfx.model.AgenticConfig;
import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * One agent CLI KSFX can run a turn on (concept "Codex and Gemini as additional CLI providers",
 * KSFX wiki). Everything CLI-specific of a turn lives behind this: the command line, the
 * environment (credentials, state directory), where the appended system prompt goes, and how the
 * output stream reads. Queue, live stream, persistence, Docker exec and the workspace stay in
 * ClaudeCliSessionService and are the same for every provider.
 */
public interface AgentCliProvider
{
    /** Short id, also the provider directory name: "claude", later "codex", "gemini". */
    String id();

    /** For messages to the user: "Claude CLI". */
    String displayName();

    /** The executable inside a Docker-isolated project's container. */
    String containerExecutable();

    /** Before the turn: credentials that live in files rather than environment variables. */
    void prepareCredentials(Path providerDir, AgenticAccess access);

    /**
     * Puts the appended system prompt where this CLI reads it and returns the file to delete after
     * the turn (null if nothing is to delete) plus the path the CLI is given (container-side for
     * Docker). {@code agentWorkspaceInContainer} is the workspace path inside the container.
     */
    PromptFile writeSystemPrompt(Agent agent, Path workspace, Path providerDir, String prompt, boolean docker, String agentWorkspaceInContainer) throws IOException;

    /** The CLI's arguments, starting with the executable ({@code executable} - host path or container name). */
    List<String> arguments(Agent agent, AgenticAccess access, String executable, String userMessage, String promptPathForCli);

    /** Environment variables for this CLI: credential and state directory ({@code providerDirForCli} - host or container path). */
    Map<String, String> environment(AgenticAccess access, String providerDirForCli);

    /** The executable on the host (non-Docker), from the instance configuration. */
    String hostExecutable(AgenticConfig config);

    /** One line of the CLI's stdout, already parsed as JSON. */
    void handleEvent(JsonNode event, TurnEvents events);

    final class PromptFile
    {
        public final Path fileToDelete;
        public final String pathForCli;

        public PromptFile(Path fileToDelete, String pathForCli)
        {
            this.fileToDelete = fileToDelete;
            this.pathForCli = pathForCli;
        }
    }
}
