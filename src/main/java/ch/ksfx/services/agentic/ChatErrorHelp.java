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

    /**
     * A message the process engine sent to an agent (ProcessEngine.startAgent): a long technical
     * instruction with API paths. The chat shows it as a small card - step, case, link to the task -
     * and keeps the full text behind "instruction". Null for every other message.
     */
    public record ProcessStepMessage(boolean approval, String step, String caseTitle, String process, String trackerId, String issueNumber) {}

    private static final java.util.regex.Pattern STEP_MESSAGE = java.util.regex.Pattern.compile(
            "^\\[Prozess-(Schritt|Freigabe)\\] .*? \\d+ \"(.*?)\" im Vorgang \"(.*?)\" \\(Prozess \"(.*?)\"\\)", java.util.regex.Pattern.DOTALL);
    private static final java.util.regex.Pattern STEP_ISSUE = java.util.regex.Pattern.compile("#(\\d+) im Tracker (\\d+)");

    public ProcessStepMessage processStep(String content)
    {
        if (content == null || !content.startsWith("[Prozess-")) {
            return null;
        }

        java.util.regex.Matcher message = STEP_MESSAGE.matcher(content);

        if (!message.find()) {
            return null;
        }

        java.util.regex.Matcher issue = STEP_ISSUE.matcher(content);
        boolean hasIssue = issue.find();

        return new ProcessStepMessage("Freigabe".equals(message.group(1)), message.group(2), message.group(3), message.group(4),
                hasIssue ? issue.group(2) : null, hasIssue ? issue.group(1) : null);
    }
}
