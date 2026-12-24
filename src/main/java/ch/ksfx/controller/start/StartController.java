package ch.ksfx.controller.start;

import ch.ksfx.dao.AgentDAO;
import ch.ksfx.dao.AgentMessageDAO;
import ch.ksfx.model.AgentMessage;
import ch.ksfx.model.AgentMessageRole;
import ch.ksfx.model.process.ProcessStepStatus;
import ch.ksfx.model.process.ProcessStepType;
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

import java.util.ArrayList;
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
    private final AgentMessageDAO agentMessageDAO;
    private final org.springframework.context.MessageSource messages;

    /** A step that cannot move on by itself, and why (shown under "Wartet auf dich"). */
    public record Stuck(ProcessCaseStep step, String reason) {}

    public StartController(ProjectContextService projectContextService, UserScope userScope, ProcessEngine processEngine,
                           RecentTasksService recentTasksService, AgentDAO agentDAO, AgentMessageDAO agentMessageDAO, org.springframework.context.MessageSource messages)
    {
        this.projectContextService = projectContextService;
        this.userScope = userScope;
        this.processEngine = processEngine;
        this.recentTasksService = recentTasksService;
        this.agentDAO = agentDAO;
        this.agentMessageDAO = agentMessageDAO;
        this.messages = messages;
    }

    @org.springframework.beans.factory.annotation.Autowired
    private ch.ksfx.dao.ProjectApplicationDAO projectApplicationDAO;

    @org.springframework.beans.factory.annotation.Autowired
    private ch.ksfx.services.agentic.ProjectPortsService projectPortsService;

    @org.springframework.beans.factory.annotation.Autowired
    private ch.ksfx.services.agentic.AgentTurnService agentTurnService;

    /** The AI teammates of the workspace that work on something right now (id + name), in team order. */
    private List<Map<String, Object>> workingAgents(Project project)
    {
        List<Map<String, Object>> working = new ArrayList<>();

        for (var agent : agentDAO.getAgentsForProject(project.getId())) {
            if (agentTurnService.isRunning(agent.getId())) {
                Map<String, Object> entry = new java.util.LinkedHashMap<>();
                entry.put("id", agent.getId());
                entry.put("name", agent.getName());
                working.add(entry);
            }
        }

        return working;
    }

    /** Asked by the start page every few seconds, so "works right now" appears and disappears by itself. */
    @GetMapping("/start/working")
    @org.springframework.web.bind.annotation.ResponseBody
    public List<Map<String, Object>> working()
    {
        Project project = projectContextService.current();

        return project == null ? List.of() : workingAgents(project);
    }

    @GetMapping({"/start", "/start/"})
    public String start(Model model, java.util.Locale locale, jakarta.servlet.http.HttpServletRequest request)
    {
        Project project = projectContextService.current();

        if (project == null) {
            return "redirect:/noproject";
        }

        User user = userScope.currentUser();
        List<ProcessCase> running = processEngine.casesOf(project, ProcessCaseStatus.RUNNING);
        Map<Long, List<ProcessCaseStep>> steps = new HashMap<>();
        running.forEach(c -> steps.put(c.getId(), processEngine.stepsOf(c)));

        // Stuck steps: nobody is told when an agent fails at its step or when an approval has no
        // eligible approver (UX findings P1/P2) - so the start page says it.
        List<Stuck> stuck = new ArrayList<>();

        for (List<ProcessCaseStep> caseSteps : steps.values()) {
            for (ProcessCaseStep step : caseSteps) {
                if (step.getStatus() != ProcessStepStatus.ACTIVE) {
                    continue;
                }

                if (step.getStepType() == ProcessStepType.APPROVAL) {
                    if (processEngine.eligibleApprovers(step).isEmpty()) {
                        stuck.add(new Stuck(step, messages.getMessage("start.reason.noapprover", null, locale)));
                    }
                } else if (step.getIssue() != null && step.getIssue().getAssigneeAgent() != null) {
                    AgentMessage last = agentMessageDAO.getLastMessageForAgent(step.getIssue().getAssigneeAgent().getId());

                    if (last != null && last.getRole() == AgentMessageRole.SYSTEM && last.getContent() != null && last.getContent().startsWith("Error")) {
                        stuck.add(new Stuck(step, messages.getMessage("start.reason.agentfailed", new Object[] {step.getIssue().getAssigneeAgent().getName()}, locale)));
                    }
                } else if (step.getIssue() != null && step.getIssue().getAssigneeUser() == null) {
                    stuck.add(new Stuck(step, messages.getMessage("start.reason.nobody", null, locale)));
                }
            }
        }

        model.addAttribute("stuck", stuck);
        model.addAttribute("project", project);
        model.addAttribute("userName", user != null ? user.getUsername() : "");
        model.addAttribute("waiting", processEngine.tasksFor(project, user));
        model.addAttribute("runningCases", running);
        model.addAttribute("caseSteps", steps);
        model.addAttribute("recentTasks", recentTasksService.recentTasks(project));
        model.addAttribute("agents", agentDAO.getAgentsForProject(project.getId()));
        model.addAttribute("canWrite", projectContextService.canWrite());
        model.addAttribute("workingAgents", workingAgents(project));

        // For professionals: what the workspace runs, with the address of each (whether it runs is
        // filled in by the page afterwards - the check takes a moment, see ApplicationsController.status).
        if (Boolean.TRUE.equals(request.getAttribute(ch.ksfx.services.DisplayModeInterceptor.UI_PRO))) {
            Map<Integer, String> addresses = new HashMap<>();

            for (ch.ksfx.services.agentic.ProjectPortsService.PortLink link : projectPortsService.currentProjectPortLinks()) {
                addresses.put(link.getContainerPort(), link.getUrl());
            }

            model.addAttribute("applications", projectApplicationDAO.getApplicationsForProject(project.getId()));
            model.addAttribute("applicationAddresses", addresses);
        }

        return "start/start";
    }
}
