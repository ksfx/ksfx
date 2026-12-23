package ch.ksfx.services.issues;

import ch.ksfx.model.issues.Issue;

/** Published (synchronously) after every save of an existing issue through IssueService.touchAndSave - the process engine listens to it. */
public record IssueSavedEvent(Issue issue)
{
}
