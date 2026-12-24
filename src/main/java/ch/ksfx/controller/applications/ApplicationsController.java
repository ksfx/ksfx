package ch.ksfx.controller.applications;

import ch.ksfx.dao.AgentDAO;
import ch.ksfx.dao.ProjectApplicationDAO;
import ch.ksfx.model.Agent;
import ch.ksfx.model.Project;
import ch.ksfx.model.ProjectApplication;
import ch.ksfx.model.user.User;
import ch.ksfx.services.ServerTexts;
import ch.ksfx.services.agentic.ProjectPortsService;
import ch.ksfx.services.project.ProjectContextService;
import ch.ksfx.services.project.UserScope;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * "Applications" (UX redesign, decision E6): what the workspace's team runs - a website, a tool,
 * a test version - as its own place with names instead of port numbers. An application is a name,
 * a sentence, the teammate that looks after it and one of the workspace's published addresses;
 * whether it runs is what the port answers. Starting and stopping stays with the teammate (there
 * is no process control behind this page), so the page leads to that teammate's chat instead.
 */
@Controller
@RequestMapping("/applications")
public class ApplicationsController
{
    private final ProjectContextService projectContextService;
    private final UserScope userScope;
    private final ProjectApplicationDAO projectApplicationDAO;
    private final ProjectPortsService projectPortsService;
    private final AgentDAO agentDAO;
    private final ServerTexts serverTexts;

    public ApplicationsController(ProjectContextService projectContextService, UserScope userScope, ProjectApplicationDAO projectApplicationDAO,
                                  ProjectPortsService projectPortsService, AgentDAO agentDAO, ServerTexts serverTexts)
    {
        this.projectContextService = projectContextService;
        this.userScope = userScope;
        this.projectApplicationDAO = projectApplicationDAO;
        this.projectPortsService = projectPortsService;
        this.agentDAO = agentDAO;
        this.serverTexts = serverTexts;
    }

    /** One application as the page shows it: the stored entry plus what its address says right now. */
    public record Card(ProjectApplication app, ProjectPortsService.PortLink link, boolean running) {}

    @GetMapping({"", "/"})
    public String index(@RequestParam(value = "edit", required = false) Long editId,
                        @RequestParam(value = "port", required = false) Integer newPort, Model model)
    {
        Project project = requireProject();
        List<ProjectPortsService.PortLink> links = projectPortsService.currentProjectPortLinks();
        Map<Integer, Boolean> listening = links.isEmpty() ? Map.of() : projectPortsService.knock(project);
        Map<Integer, ProjectPortsService.PortLink> byContainerPort = new HashMap<>();

        for (ProjectPortsService.PortLink link : links) {
            byContainerPort.put(link.getContainerPort(), link);
        }

        List<Card> cards = new ArrayList<>();
        Set<Integer> named = new HashSet<>();

        for (ProjectApplication app : projectApplicationDAO.getApplicationsForProject(project.getId())) {
            ProjectPortsService.PortLink link = app.getContainerPort() != null ? byContainerPort.get(app.getContainerPort()) : null;

            if (link != null) {
                named.add(link.getContainerPort());
            }

            cards.add(new Card(app, link, link != null && Boolean.TRUE.equals(listening.get(link.getHostPort()))));
        }

        // Something answers on an address nobody has named yet: offer to give it a name.
        List<ProjectPortsService.PortLink> unnamed = new ArrayList<>();

        for (ProjectPortsService.PortLink link : links) {
            if (!named.contains(link.getContainerPort()) && Boolean.TRUE.equals(listening.get(link.getHostPort()))) {
                unnamed.add(link);
            }
        }

        boolean canWrite = userScope.canWrite(userScope.currentUser(), project);
        ProjectApplication editing = null;

        if (canWrite && editId != null) {
            editing = requireApplication(project, editId);
        } else if (canWrite && newPort != null && byContainerPort.containsKey(newPort)) {
            editing = new ProjectApplication();
            editing.setContainerPort(newPort);
        }

        model.addAttribute("project", project);
        model.addAttribute("canWrite", canWrite);
        model.addAttribute("canManage", userScope.canManage(userScope.currentUser(), project));
        model.addAttribute("cards", cards);
        model.addAttribute("unnamed", unnamed);
        model.addAttribute("links", links);
        model.addAttribute("listening", listening);
        model.addAttribute("agents", agentDAO.getAgentsForProject(project.getId()));
        model.addAttribute("editing", editing);

        return "applications/applications";
    }

    /** The workspace's applications for the sidebar (names only - whether they run comes from {@link #status}). */
    public List<ProjectApplication> sidebarApplications(Project project)
    {
        return project == null ? List.of() : projectApplicationDAO.getApplicationsForProject(project.getId());
    }

    /** application id -> runs right now. Asked by the sidebar after the page is there, because the check takes a moment. */
    @GetMapping("/status")
    @org.springframework.web.bind.annotation.ResponseBody
    public Map<Long, Boolean> status()
    {
        Project project = requireProject();
        List<ProjectApplication> applications = projectApplicationDAO.getApplicationsForProject(project.getId());
        Map<Long, Boolean> running = new java.util.LinkedHashMap<>();

        if (applications.isEmpty()) {
            return running;
        }

        List<ProjectPortsService.PortLink> links = projectPortsService.currentProjectPortLinks();
        Map<Integer, Boolean> listening = links.isEmpty() ? Map.of() : projectPortsService.knock(project);

        for (ProjectApplication app : applications) {
            boolean runs = false;

            for (ProjectPortsService.PortLink link : links) {
                if (app.getContainerPort() != null && app.getContainerPort().equals(link.getContainerPort())) {
                    runs = Boolean.TRUE.equals(listening.get(link.getHostPort()));
                }
            }

            running.put(app.getId(), runs);
        }

        return running;
    }

    /**
     * What answers on an address of this workspace without anybody having named it - asked by the
     * start page and the sidebar ("For professionals") after the page is there, like {@link #status}.
     */
    @GetMapping("/unnamed")
    @org.springframework.web.bind.annotation.ResponseBody
    public List<Map<String, Object>> unnamed()
    {
        Project project = requireProject();
        List<ProjectPortsService.PortLink> links = projectPortsService.currentProjectPortLinks();
        List<Map<String, Object>> result = new ArrayList<>();

        if (links.isEmpty()) {
            return result;
        }

        Set<Integer> named = new HashSet<>();

        for (ProjectApplication app : projectApplicationDAO.getApplicationsForProject(project.getId())) {
            if (app.getContainerPort() != null) {
                named.add(app.getContainerPort());
            }
        }

        Map<Integer, Boolean> listening = projectPortsService.knock(project);

        for (ProjectPortsService.PortLink link : links) {
            if (!named.contains(link.getContainerPort()) && Boolean.TRUE.equals(listening.get(link.getHostPort()))) {
                Map<String, Object> entry = new java.util.LinkedHashMap<>();
                entry.put("port", link.getContainerPort());
                entry.put("url", link.getUrl());
                entry.put("label", link.getLabel());
                result.add(entry);
            }
        }

        return result;
    }

    @PostMapping("/save")
    public String save(@RequestParam(value = "id", required = false) Long id,
                       @RequestParam("name") String name,
                       @RequestParam(value = "description", required = false) String description,
                       @RequestParam(value = "containerPort", required = false) Integer containerPort,
                       @RequestParam(value = "agentId", required = false) Long agentId,
                       @RequestParam(value = "version", required = false) String version,
                       RedirectAttributes redirectAttributes)
    {
        Project project = requireProject();
        userScope.requireWrite(project);

        String cleanName = name == null ? "" : name.trim();

        if (cleanName.isEmpty()) {
            redirectAttributes.addFlashAttribute("resultError", true);
            redirectAttributes.addFlashAttribute("resultMessage", serverTexts.tr("Please give the application a name."));

            return "redirect:/applications" + (id != null ? "?edit=" + id : "");
        }

        ProjectApplication app = id != null ? requireApplication(project, id) : new ProjectApplication();

        if (id == null) {
            User user = userScope.currentUser();
            app.setProject(project);
            app.setCreatedBy(user != null ? user.getUsername() : null);
            app.setCreatedAt(new Date());
        }

        // Only an address this workspace really has; anything else would point nowhere.
        boolean knownPort = false;

        if (containerPort != null) {
            for (ProjectPortsService.PortLink link : projectPortsService.currentProjectPortLinks()) {
                knownPort = knownPort || containerPort.equals(link.getContainerPort());
            }
        }

        Agent agent = agentId != null ? agentDAO.getAgentForId(agentId) : null;

        if (agent != null && (agent.getProject() == null || !agent.getProject().getId().equals(project.getId()))) {
            agent = null;
        }

        app.setName(cut(cleanName, 128));
        app.setDescription(cut(description, 512));
        app.setContainerPort(knownPort ? containerPort : null);
        app.setAgent(agent);
        app.setVersion(cut(version, 64));
        projectApplicationDAO.saveOrUpdateApplication(app);

        redirectAttributes.addFlashAttribute("resultMessage", serverTexts.tr("Saved."));

        return "redirect:/applications";
    }

    @PostMapping("/{id}/delete")
    public String delete(@PathVariable("id") Long id, RedirectAttributes redirectAttributes)
    {
        Project project = requireProject();
        userScope.requireWrite(project);
        ProjectApplication app = requireApplication(project, id);
        String name = app.getName();
        projectApplicationDAO.deleteApplication(app);

        redirectAttributes.addFlashAttribute("resultMessage", serverTexts.tr("Removed from the list:") + " " + name);

        return "redirect:/applications";
    }

    private static String cut(String value, int max)
    {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }

        String trimmed = value.trim();

        return trimmed.length() > max ? trimmed.substring(0, max) : trimmed;
    }

    private ProjectApplication requireApplication(Project project, Long id)
    {
        ProjectApplication app = projectApplicationDAO.getApplicationForId(id);

        if (app == null || app.getProject() == null || !app.getProject().getId().equals(project.getId())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No such application");
        }

        return app;
    }

    private Project requireProject()
    {
        Project project = projectContextService.current();

        if (project == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No project");
        }

        userScope.requireRead(project);

        return project;
    }
}
