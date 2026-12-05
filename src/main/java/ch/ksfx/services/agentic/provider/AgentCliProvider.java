package ch.ksfx.services.agentic.provider;

import ch.ksfx.model.Agent;
import ch.ksfx.model.AgenticAccess;
import ch.ksfx.model.AgenticConfig;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * One agent CLI KSFX can run a turn on (concept "Codex and Gemini as additional CLI providers",
 * KSFX wiki). Everything CLI-specific of a turn lives behind this: the command line, the
 * environment (credentials, state directory), where the appended system prompt goes, and how the
 * output stream reads. Queue, live stream, persistence, Docker exec and the workspace stay in
 * AgentTurnService and are the same for every provider.
 */
public interface AgentCliProvider
{
    /** Short id, also the provider directory name: "claude", later "codex", "gemini". */
    String id();

    /** For messages to the user: "Claude CLI". */
    String displayName();

    /** The executable inside a Docker-isolated project's container. */
    String containerExecutable();

    /**
     * The npm package that brings {@link #containerExecutable()} into a project's container -
     * installed by the container bootstrap, and on first use in containers created before this
     * provider existed (AgenticDockerService.ensureCli).
     */
    String npmPackage();

    /** Before the turn: credentials that live in files rather than environment variables. */
    void prepareCredentials(Path providerDir, AgenticAccess access);

    /**
     * Puts the appended system prompt where this CLI reads it and returns the file to delete after
     * the turn (null if nothing is to delete) plus the path the CLI is given (container-side for
     * Docker). {@code agentWorkspaceInContainer} is the workspace path inside the container.
     */
    PromptFile writeSystemPrompt(Agent agent, AgenticAccess access, Path workspace, Path providerDir, String prompt, boolean docker, String agentWorkspaceInContainer) throws IOException;

    /** The CLI's arguments, starting with the executable ({@code executable} - host path or container name). */
    List<String> arguments(Agent agent, AgenticAccess access, String executable, String userMessage, String promptPathForCli);

    /** Environment variables for this CLI: credential and state directory ({@code providerDirForCli} - host or container path). */
    Map<String, String> environment(AgenticAccess access, String providerDirForCli);

    /** The executable on the host (non-Docker), from the instance configuration. */
    String hostExecutable(AgenticConfig config);

    /** A reader for one turn's output (state per turn, see TurnParser). */
    TurnParser parser(Agent agent, AgenticAccess access, Path providerDir);

    /**
     * Why a turn cannot run on this access yet although it is configured (e.g. a ChatGPT access
     * nobody has signed in to), or null - checked before the turn, shown in the chat.
     */
    default String credentialProblem(AgenticAccess access, Path providerDir)
    {
        return null;
    }

    /**
     * The model configured for this agent (agent override, else the access default), or null -
     * shown and stored when a CLI does not report the model it runs (Codex does not).
     */
    static String configuredModel(Agent agent, AgenticAccess access)
    {
        String model = agent.getModel() != null && !agent.getModel().trim().isEmpty() ? agent.getModel() : access.getDefaultModel();
        return model != null && !model.trim().isEmpty() ? model.trim() : null;
    }

    final class PromptFile
    {
        public final Path fileToDelete;
        public final String pathForCli;
        /**
         * Text to put in front of this turn's message, or null. For CLIs that replay a resumed
         * session's old instructions and offer no way to refresh them (Codex): the changed
         * instructions travel with the next message instead.
         */
        public final String messagePrefix;

        public PromptFile(Path fileToDelete, String pathForCli)
        {
            this(fileToDelete, pathForCli, null);
        }

        public PromptFile(Path fileToDelete, String pathForCli, String messagePrefix)
        {
            this.fileToDelete = fileToDelete;
            this.pathForCli = pathForCli;
            this.messagePrefix = messagePrefix;
        }
    }
}
