package ch.ksfx.controller.start;

import ch.ksfx.dao.AgentDAO;
import ch.ksfx.model.Project;
import ch.ksfx.model.process.ProcessCase;
import ch.ksfx.model.process.ProcessCaseStatus;
import ch.ksfx.model.process.ProcessCaseStep;
import ch.ksfx.model.user.User;
import ch.ksfx.services.agentic.RecentTasksService;
import ch.ksfx.services.process.ProcessEngine;
import ch.ksfx.services.project.ProjectContextService;
import ch.ksfx.services.project.UserScope;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Start page of the simple UI (UX redesign, wiki "UX Redesign: Zielbild und Navigation"): what
 * waits for me, what is running, what the team did recently. Reads existing data only - process
 * steps and approvals, running cases, the recent agent tasks and the project's agents.
 */
@Controller
public class StartController
{
    private final ProjectContextService projectContextService;
    private final UserScope userScope;
    private final ProcessEngine processEngine;
    private final RecentTasksService recentTasksService;
    private final AgentDAO agentDAO;

    public StartController(ProjectContextService projectContextService, UserScope userScope, ProcessEngine processEngine,
                           RecentTasksService recentTasksService, AgentDAO agentDAO)
    {
        this.projectContextService = projectContextService;
        this.userScope = userScope;
        this.processEngine = processEngine;
        this.recentTasksService = recentTasksService;
        this.agentDAO = agentDAO;
    }

    @GetMapping({"/start", "/start/"})
    public String start(Model model)
    {
        Project project = projectContextService.current();

        if (project == null) {
            return "redirect:/dashboard/";
        }

        User user = userScope.currentUser();
        List<ProcessCase> running = processEngine.casesOf(project, ProcessCaseStatus.RUNNING);
        Map<Long, List<ProcessCaseStep>> steps = new HashMap<>();
        running.forEach(c -> steps.put(c.getId(), processEngine.stepsOf(c)));

        model.addAttribute("project", project);
        model.addAttribute("userName", user != null ? user.getUsername() : "");
        model.addAttribute("waiting", processEngine.tasksFor(project, user));
        model.addAttribute("runningCases", running);
        model.addAttribute("caseSteps", steps);
        model.addAttribute("recentTasks", recentTasksService.recentTasks(project));
        model.addAttribute("agents", agentDAO.getAgentsForProject(project.getId()));
        model.addAttribute("canWrite", projectContextService.canWrite());

        return "start/start";
    }
}
