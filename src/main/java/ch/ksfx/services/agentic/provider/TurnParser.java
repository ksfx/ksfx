package ch.ksfx.services.agentic.provider;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Reads one turn's output: created per turn by {@link AgentCliProvider#parser}, so a provider can
 * keep state across the lines of a turn (Codex turns its thread-total usage into per-turn usage).
 */
public interface TurnParser
{
    /** One line of the CLI's stdout, already parsed as JSON. */
    void handleEvent(JsonNode event, TurnEvents events);

    /** After the last line of a successful turn. */
    default void finish()
    {
    }
}
