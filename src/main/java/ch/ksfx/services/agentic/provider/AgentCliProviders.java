package ch.ksfx.services.agentic.provider;

import ch.ksfx.model.AgenticAccess;
import org.springframework.stereotype.Service;

/** Which {@link AgentCliProvider} runs an agent's turn - decided by its access (account). */
@Service
public class AgentCliProviders
{
    private final ClaudeCodeProvider claudeCode;
    private final CodexProvider codex;

    public AgentCliProviders(ClaudeCodeProvider claudeCode, CodexProvider codex)
    {
        this.claudeCode = claudeCode;
        this.codex = codex;
    }

    /**
     * The implementation for the access's provider, or null if KSFX cannot run that provider yet
     * (AgentTurnService.validateAgentAndConfig turns that into a clear message before a turn starts).
     */
    public AgentCliProvider providerFor(AgenticAccess access)
    {
        switch (access.getProvider()) {
            case CLAUDE:
                return claudeCode;
            case CODEX:
                return codex;
            default:
                return null; // GEMINI: not built yet
        }
    }
}
