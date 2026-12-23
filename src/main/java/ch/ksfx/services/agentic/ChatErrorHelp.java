package ch.ksfx.services.agentic;

import org.springframework.stereotype.Component;

/**
 * Says in plain words what a failed turn means and what to do about it (UX findings on the setup
 * walkthrough: "Invalid API key · Fix external API key" or a Docker error told an end user nothing).
 * Returns the message key of a hint for a SYSTEM error message, or null when there is no hint - the
 * technical text stays visible below the hint either way.
 */
@Component("chatErrorHelp")
public class ChatErrorHelp
{
    public String hintKey(String content)
    {
        if (content == null || !content.startsWith("Error")) {
            return null;
        }

        String text = content.toLowerCase();

        if (text.contains("key/token missing") || text.contains("no access")) {
            return "chat.help.nokey";
        }

        if (text.contains("invalid api key") || text.contains("authentication") || text.contains("unauthorized") || text.contains("401")) {
            return "chat.help.badkey";
        }

        if (text.contains("docker") || text.contains("container")) {
            return "chat.help.environment";
        }

        if (text.contains("rate limit") || text.contains("usage limit") || text.contains("overloaded") || text.contains("429")) {
            return "chat.help.limit";
        }

        if (text.contains("stopped by user")) {
            return null;
        }

        return "chat.help.generic";
    }
}
