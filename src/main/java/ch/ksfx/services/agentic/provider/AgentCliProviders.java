package ch.ksfx.services.agentic.provider;

import ch.ksfx.model.AgenticAccess;
import org.springframework.stereotype.Service;

/** Which {@link AgentCliProvider} runs an agent's turn - decided by its access (account). */
@Service
public class AgentCliProviders
{
    private final ClaudeCodeProvider claudeCode;

    public AgentCliProviders(ClaudeCodeProvider claudeCode)
    {
        this.claudeCode = claudeCode;
    }

    /** Today every access is a Claude account; the provider column on the access comes next. */
    public AgentCliProvider providerFor(AgenticAccess access)
    {
        return claudeCode;
    }
}
