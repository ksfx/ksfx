package ch.ksfx.controller.workspace;

import ch.ksfx.dao.AgentDAO;
import ch.ksfx.model.Agent;
import ch.ksfx.model.Project;
import ch.ksfx.services.project.ProjectContextService;
import ch.ksfx.services.project.UserScope;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/**
 * Files and schedules of the whole workspace as pages of their own. Both exist per AI teammate and
 * were only reachable from that teammate's chat; these pages show the same thing for any teammate
 * of the current workspace, chosen at the top. They are shells only: listing, uploading, saving
 * etc. stay with AgenticFileBrowserController / AgenticScheduleOverlayController and their scripts,
 * which also enforce who may do what.
 */
@Controller
public class WorkspacePagesController
{
    private final ProjectContextService projectContextService;
    private final UserScope userScope;
    private final AgentDAO agentDAO;

    public WorkspacePagesController(ProjectContextService projectContextService, UserScope userScope, AgentDAO agentDAO)
    {
        this.projectContextService = projectContextService;
        this.userScope = userScope;
        this.agentDAO = agentDAO;
    }

    @GetMapping({"/files", "/files/"})
    public String files(@RequestParam(value = "agent", required = false) Long agentId, Model model)
    {
        List<Agent> agents = agents(model);
        model.addAttribute("agent", chosen(agents, agentId, true));

        return "workspace/files";
    }

    /** No teammate chosen = the schedules of everyone. */
    @GetMapping({"/schedules", "/schedules/"})
    public String schedules(@RequestParam(value = "agent", required = false) Long agentId, Model model)
    {
        List<Agent> agents = agents(model);
        Agent chosen = chosen(agents, agentId, false);
        model.addAttribute("agent", chosen);
        // the list endpoint needs some teammate of the workspace even for "everyone"
        model.addAttribute("endpointAgent", chosen != null ? chosen : (agents.isEmpty() ? null : agents.get(0)));

        return "workspace/schedules";
    }

    private List<Agent> agents(Model model)
    {
        Project project = projectContextService.current();

        if (project == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No project");
        }

        userScope.requireRead(project);
        List<Agent> agents = agentDAO.getAgentsForProject(project.getId());
        model.addAttribute("project", project);
        model.addAttribute("agents", agents);
        model.addAttribute("canWrite", userScope.canWrite(userScope.currentUser(), project));
        model.addAttribute("canManage", userScope.canManage(userScope.currentUser(), project));

        return agents;
    }

    /** The requested teammate if it belongs to this workspace; otherwise the first one (or nobody). */
    private Agent chosen(List<Agent> agents, Long agentId, boolean firstByDefault)
    {
        for (Agent agent : agents) {
            if (agent.getId().equals(agentId)) {
                return agent;
            }
        }

        return firstByDefault && !agents.isEmpty() ? agents.get(0) : null;
    }
}
