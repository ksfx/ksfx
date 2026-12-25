package ch.ksfx.services.program;

import ch.ksfx.model.Project;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * The one rule that keeps an isolated workspace isolated: Groovy scripts (activities, reports,
 * report resources, code libs) run inside the KSFX process with the full ServiceProvider, so a
 * workspace with Docker isolation must not compile or run any - not even for validation, since
 * Groovy can execute code at compile time (AST transformations). Such a workspace publishes
 * programs from its container instead (see ContainerProgramService). Workspaces without isolation
 * keep Groovy exactly as before. Only a platform admin can switch isolation.
 */
public final class GroovyGate
{
    public static final String MESSAGE = "Groovy scripts are not available in an isolated workspace. Publish a program from the container instead.";

    private GroovyGate()
    {
    }

    public static boolean allowed(Project project)
    {
        return project == null || !project.getDockerIsolationEnabled();
    }

    public static void require(Project project)
    {
        if (!allowed(project)) {
            throw new NotAllowedException();
        }
    }

    @ResponseStatus(value = HttpStatus.FORBIDDEN, reason = MESSAGE)
    public static class NotAllowedException extends RuntimeException
    {
        public NotAllowedException()
        {
            super(MESSAGE);
        }
    }
}
