package ch.ksfx.services.agentic.provider;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * What a CLI's output means for KSFX, independent of the CLI: an {@link AgentCliProvider} parses its
 * own stream format and reports through these calls; AgentTurnService turns them into the
 * live stream, the stored answer, usage and session bookkeeping - the same for every provider.
 */
public interface TurnEvents
{
    /** The model the CLI actually runs this turn on (ground truth, not what was asked for). */
    void model(String model);

    /** One block of answer text. */
    void text(String text);

    /** The agent calls a tool. */
    void toolUse(String toolName, JsonNode input);

    /** A tool's result, as text. */
    void toolResult(String result);

    /** The CLI's session id - stored on the agent and resumed next turn. */
    void sessionId(String sessionId);

    /** Token usage and duration of the turn (any value may be null). */
    void usage(Integer inputTokens, Integer outputTokens, Integer cacheCreationInputTokens, Integer cacheReadInputTokens, Integer durationMs);

    /**
     * Why the turn failed, as the CLI reports it - used for the error shown in the chat instead of
     * the raw stderr when the process exits with an error (Codex reports turn.failed).
     */
    void error(String message);

        /** Subscription rate-limit status, where the CLI reports one (Claude Code does). */
    void rateLimit(String status, String rateLimitType, Long resetsAt, String overageStatus, Long overageResetsAt, Boolean usingOverage);
}
