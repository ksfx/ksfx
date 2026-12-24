package ch.ksfx.controller.agentic;

import ch.ksfx.model.ProjectLogo;
import ch.ksfx.services.project.ProjectLogoService;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.multipart.MultipartFile;
import java.util.concurrent.TimeUnit;
import java.util.List;
import ch.ksfx.model.user.User;
import org.springframework.data.domain.PageImpl;
import org.springframework.beans.factory.annotation.Autowired;
import ch.ksfx.services.project.UserScope;
import org.springframework.web.bind.annotation.RequestParam;
import ch.ksfx.services.project.ProjectDeletionService;
import ch.ksfx.dao.AgentDAO;
import ch.ksfx.dao.AgenticConfigDAO;
import ch.ksfx.dao.ProjectDAO;
import ch.ksfx.model.Agent;
import ch.ksfx.model.AgenticConfig;
import ch.ksfx.model.Project;
import ch.ksfx.services.agentic.AgentWorkspaceService;
import ch.ksfx.services.agentic.AgenticDockerService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import jakarta.validation.Valid;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Date;

@Controller
@RequestMapping("/agentic/projects")
public class ProjectController
{
    @Autowired
    private UserScope userScope;

    private final ProjectDAO projectDAO;
    private final AgentDAO agentDAO;
    private final AgenticConfigDAO agenticConfigDAO;
    private final AgentWorkspaceService agentWorkspaceService;
    private final AgenticDockerService agenticDockerService;
    private final ProjectDeletionService projectDeletionService;

    @Autowired
    private ProjectLogoService projectLogoService;

    // First-day setup of a new project (UX redesign, wiki "UX Redesign: Betrieb einrichten").
    @Autowired
    private ch.ksfx.dao.ProjectMembershipDAO projectMembershipDAO;

    @org.springframework.beans.factory.annotation.Autowired
    private ch.ksfx.services.ServerTexts serverTexts;
    @Autowired
    private ch.ksfx.dao.IssueTrackerDAO issueTrackerDAO;
    @Autowired
    private ch.ksfx.dao.WikiDAO wikiDAO;
    @Autowired
    private ch.ksfx.services.project.ProjectContextService projectContextService;

    public ProjectController(ProjectDAO projectDAO,
                                     AgentDAO agentDAO,
                                     AgenticConfigDAO agenticConfigDAO,
                                     AgentWorkspaceService agentWorkspaceService,
                                     AgenticDockerService agenticDockerService,
                                     ProjectDeletionService projectDeletionService)
    {
        this.projectDAO = projectDAO;
        this.agentDAO = agentDAO;
        this.agenticConfigDAO = agenticConfigDAO;
        this.agentWorkspaceService = agentWorkspaceService;
        this.agenticDockerService = agenticDockerService;
        this.projectDeletionService = projectDeletionService;
    }

    @GetMapping("/")
    public String index(Pageable pageable, Model model)
    {
        User user = userScope.currentUser();
        List<Project> accessible = userScope.accessibleProjects(user);
        Page<Project> projectsPage = userScope.isAdmin(user) ? projectDAO.getProjectsForPageable(pageable) : new PageImpl<>(accessible, pageable, accessible.size());

        model.addAttribute("projectsPage", projectsPage);

        return "agentic/project/agentic_project";
    }

    @GetMapping({"/edit", "/edit/{id}"})
    public String edit(@PathVariable(value = "id", required = false) Long id, Model model)
    {
        Project project = id != null ? projectDAO.getProjectForId(id) : new Project();

        if (id != null) {
            userScope.requireRead(project); // the form is the member's way to Code Libs; saving needs OWNER
        } else {
            userScope.requireAdmin(); // new projects start with no members - an instance act
        }
        // Refresh the displayed container status rather than showing a possibly-stale DB snapshot - a
        // plain read-only inspect (never ensureContainer, which would resurrect a container the user
        // just explicitly Stopped just because this page happened to reload).
        if (project.getId() != null && project.getDockerIsolationEnabled()) {
            agenticDockerService.refreshStatus(project);
        }

        model.addAttribute("project", project);
        model.addAttribute("billingUsers", billingUsers());
        addDockerSetupDescription(project, model);

        return "agentic/project/agentic_project_edit";
    }

    /** The accounts a workspace can be billed to - the administrator's choice, so only an administrator gets the list. */
    private java.util.List<User> billingUsers()
    {
        return userScope.isAdmin(userScope.currentUser()) ? billingUserDAO.getAllUsers() : new java.util.ArrayList<>();
    }

    @org.springframework.beans.factory.annotation.Autowired
    private ch.ksfx.dao.user.UserDAO billingUserDAO;

    @org.springframework.beans.factory.annotation.Autowired
    private ch.ksfx.services.agentic.AiBillingService aiBillingService;

    @PostMapping({"/edit", "/edit/{id}"})
    public String submit(@PathVariable(value = "id", required = false) Long id, @Valid @ModelAttribute Project project, BindingResult bindingResult, Model model,
                         jakarta.servlet.http.HttpServletRequest request, RedirectAttributes redirectAttributes)
    {
        if (bindingResult.hasErrors()) {
            addDockerSetupDescription(project, model);
            return "agentic/project/agentic_project_edit";
        }

        // dockerContainerName/Status/LastCheckedAt and createdAt aren't form fields - without
        // copying them forward from the persisted row, every save would silently wipe them back to
        // their Java defaults (same class of bug already fixed for AgentController/AgenticConfigController).
        Project previous = project.getId() != null ? projectDAO.getProjectForId(project.getId()) : null;

        if (previous != null) {
            userScope.requireManage(previous);
        } else {
            userScope.requireAdmin();
        }
        // "Admin workspace" (its agents reach every workspace) and the isolation switch are the
        // platform administrator's alone: a workspace owner saving the form keeps what is stored,
        // whatever the request says.
        if (previous != null && !userScope.isAdmin(userScope.currentUser())) {
            project.setAdminProject(previous.getAdminProject());
            project.setDockerIsolationEnabled(previous.getDockerIsolationEnabled());
            project.setBillingUserId(previous.getBillingUserId()); // who pays is the administrator's to say, too
        }

        if (previous != null) {
            project.setDockerContainerName(previous.getDockerContainerName());
            project.setDockerContainerStatus(previous.getDockerContainerStatus());
            project.setDockerContainerLastCheckedAt(previous.getDockerContainerLastCheckedAt());
            project.setCreatedAt(previous.getCreatedAt());
            project.setDefaultProject(previous.getDefaultProject()); // not a form field - never lose the default flag
            project.setDashboardContent(previous.getDashboardContent()); // edited on its own page (Dashboard Manager)
            project.setLogoUpdatedAt(previous.getLogoUpdatedAt()); // uploaded with its own form
        } else {
            project.setCreatedAt(new Date());
        }

        boolean turningOn = project.getDockerIsolationEnabled() && (previous == null || !previous.getDockerIsolationEnabled());

        projectDAO.saveOrUpdateProject(project);

        if (turningOn) {
            AgenticConfig config = agenticConfigDAO.getAgenticConfig();

            if (config != null) {
                try {
                    agenticDockerService.ensureContainer(project, config);
                } catch (IOException ignored) {
                    // non-fatal - the save already succeeded; ensureContainer also runs lazily
                    // pre-turn (see AgentTurnService.executeTurn) as the real safety net
                }
            }
        }

        if (previous == null) {
            setUpNewProject(project, request);
            redirectAttributes.addFlashAttribute("resultMessage", "Project \"" + project.getName() + "\" created. You are its owner, and it has a tracker \"Aufgaben\" and a wiki \"Wissen\" to start with.");

            if (ch.ksfx.services.DisplayModeInterceptor.newInterface(request)) {
                return "redirect:/start";
            }
        } else if (ch.ksfx.services.DisplayModeInterceptor.newInterface(request)) { // simple level: back to the settings overview, with a confirmation
            redirectAttributes.addFlashAttribute("resultMessage", serverTexts.tr("Saved."));
            return "redirect:/settings";
        }

        return "redirect:/agentic/projects/edit/" + project.getId();
    }

    /**
     * A new project used to start empty and invisible: no member (so its creator could not hold a
     * process role or be assigned anything), no tracker, no wiki, and the session stayed in the old
     * project. Now the creator becomes its owner, it gets one tracker and one wiki, and the session
     * switches into it.
     */
    private void setUpNewProject(Project project, jakarta.servlet.http.HttpServletRequest request)
    {
        User creator = userScope.currentUser();

        if (creator != null && projectMembershipDAO.getMembership(creator.getId(), project.getId()) == null) {
            ch.ksfx.model.ProjectMembership membership = new ch.ksfx.model.ProjectMembership();
            membership.setUser(creator);
            membership.setProject(project);
            membership.setLevel(ch.ksfx.model.ProjectMembershipLevel.OWNER);
            membership.setCreatedAt(new Date());
            projectMembershipDAO.saveOrUpdateMembership(membership);
        }

        ch.ksfx.model.issues.IssueTracker tracker = new ch.ksfx.model.issues.IssueTracker();
        tracker.setProject(project);
        tracker.setName("Aufgaben");
        tracker.setCreatedAt(new Date());
        issueTrackerDAO.saveOrUpdateIssueTracker(tracker);

        ch.ksfx.model.wiki.Wiki wiki = new ch.ksfx.model.wiki.Wiki();
        wiki.setProject(project);
        wiki.setName("Wissen");
        wiki.setCreatedAt(new Date());
        wikiDAO.saveOrUpdateWiki(wiki);

        projectContextService.set(request.getSession(), project);
    }

    /** The project's logo for every member - versioned URL (Project.getLogoUrl), so cached for good. */
    @GetMapping("/{id}/logo")
    public ResponseEntity<byte[]> logo(@PathVariable(value = "id") Long id)
    {
        Project project = projectDAO.getProjectForId(id);

        if (project == null) {
            return ResponseEntity.notFound().build();
        }

        userScope.requireRead(project);
        ProjectLogo logo = projectLogoService.getLogo(id);

        if (logo == null) {
            return ResponseEntity.notFound().build();
        }

        return ResponseEntity.ok()
                .contentType(MediaType.IMAGE_PNG)
                .cacheControl(CacheControl.maxAge(365, TimeUnit.DAYS).cachePrivate().immutable())
                .header("X-Content-Type-Options", "nosniff")
                .body(logo.getImageData());
    }

    @PostMapping("/{id}/logo")
    public String uploadLogo(@PathVariable(value = "id") Long id, @RequestParam(value = "logo", required = false) MultipartFile file, RedirectAttributes redirectAttributes)
    {
        Project project = projectDAO.getProjectForId(id);
        userScope.requireManage(project);

        try {
            projectLogoService.saveLogo(project, file == null ? null : file.getBytes());
            redirectAttributes.addFlashAttribute("resultMessage", "Logo saved.");
        } catch (IllegalArgumentException | IOException e) {
            redirectAttributes.addFlashAttribute("resultMessage", e instanceof IOException ? "The upload failed." : e.getMessage());
            redirectAttributes.addFlashAttribute("resultError", true);
        }

        return "redirect:/agentic/projects/edit/" + id;
    }

    @PostMapping("/{id}/logo/delete")
    public String deleteLogo(@PathVariable(value = "id") Long id, RedirectAttributes redirectAttributes)
    {
        Project project = projectDAO.getProjectForId(id);
        userScope.requireManage(project);
        projectLogoService.deleteLogo(project);
        redirectAttributes.addFlashAttribute("resultMessage", "Logo removed.");

        return "redirect:/agentic/projects/edit/" + id;
    }

    /**
     * Read-only "what do I actually get" preview of the exact docker commands Enable Docker
     * Isolation runs - see AgenticDockerService.describeSetup, which is pure/side-effect-free so
     * this preview can never drift from what actually executes (same pattern as
     * AgentTurnService.buildAutoAppendedSystemPrompt's system-prompt preview). Shown
     * regardless of whether isolation is currently on, since the point is to inform the decision to
     * turn it on in the first place; silently skipped if Agentic isn't configured yet.
     */
    private void addDockerSetupDescription(Project project, Model model)
    {
        AgenticConfig config = agenticConfigDAO.getAgenticConfig();

        if (config != null) {
            model.addAttribute("dockerSetupDescription", agenticDockerService.describeSetup(project, config));
        }
    }

    @GetMapping("/{id}/docker/start")
    public String dockerStart(@PathVariable(value = "id") Long id, RedirectAttributes redirectAttributes)
    {
        Project project = projectDAO.getProjectForId(id);
        userScope.requireManage(project);
        AgenticConfig config = agenticConfigDAO.getAgenticConfig();

        try {
            agenticDockerService.ensureContainer(project, config);
            redirectAttributes.addFlashAttribute("resultMessage", "Container started.");
        } catch (IOException e) {
            redirectAttributes.addFlashAttribute("resultError", true);
            redirectAttributes.addFlashAttribute("resultMessage", "Could not start container: " + e.getMessage());
        }

        return "redirect:/agentic/projects/edit/" + id;
    }

    @GetMapping("/{id}/docker/stop")
    public String dockerStop(@PathVariable(value = "id") Long id, RedirectAttributes redirectAttributes)
    {
        Project project = projectDAO.getProjectForId(id);
        userScope.requireManage(project);
        try {
            agenticDockerService.stop(project);
            redirectAttributes.addFlashAttribute("resultMessage", "Container stopped.");
        } catch (IOException e) {
            redirectAttributes.addFlashAttribute("resultError", true);
            redirectAttributes.addFlashAttribute("resultMessage", "Could not stop container: " + e.getMessage());
        }

        return "redirect:/agentic/projects/edit/" + id;
    }

    @GetMapping("/{id}/docker/throwaway")
    public String dockerThrowAway(@PathVariable(value = "id") Long id, RedirectAttributes redirectAttributes)
    {
        Project project = projectDAO.getProjectForId(id);
        userScope.requireManage(project);
        AgenticConfig config = agenticConfigDAO.getAgenticConfig();

        try {
            agenticDockerService.throwAway(project, config);
            redirectAttributes.addFlashAttribute("resultMessage", "Container thrown away and rebuilt.");
        } catch (IOException e) {
            redirectAttributes.addFlashAttribute("resultError", true);
            redirectAttributes.addFlashAttribute("resultMessage", "Could not rebuild container: " + e.getMessage());
        }

        return "redirect:/agentic/projects/edit/" + id;
    }

    /**
     * Step 1 of deleting a project: the confirmation page with everything that would go
     * (ProjectDeletionService#summary) and the type-the-name field. Deleting cascades through ALL
     * of the project's content since 2026-10-10 - before that it only ungrouped the agents.
     */
    @GetMapping("/delete/{id}")
    public String deleteConfirm(@PathVariable(value = "id") Long id, Model model, RedirectAttributes redirectAttributes)
    {
        userScope.requireAdmin();

        Project project = projectDAO.getProjectForId(id);

        if (project == null) {
            return "redirect:/agentic/projects/";
        }

        String blocker = projectDeletionService.deletionBlocker(project);

        if (blocker != null) {
            redirectAttributes.addFlashAttribute("resultError", true);
            redirectAttributes.addFlashAttribute("resultMessage", blocker);
            return "redirect:/agentic/projects/";
        }

        model.addAttribute("project", project);
        model.addAttribute("summary", projectDeletionService.summary(project));

        return "agentic/project/agentic_project_delete";
    }

    /** Step 2: only with the project's exact name typed in. */
    @PostMapping("/delete/{id}")
    public String delete(@PathVariable(value = "id") Long id, @RequestParam(value = "confirmName", required = false) String confirmName,
                         RedirectAttributes redirectAttributes)
    {
        userScope.requireAdmin();

        Project project = projectDAO.getProjectForId(id);

        if (project == null) {
            return "redirect:/agentic/projects/";
        }

        if (confirmName == null || !confirmName.trim().equals(project.getName())) {
            redirectAttributes.addFlashAttribute("resultError", true);
            redirectAttributes.addFlashAttribute("resultMessage", "Name did not match - nothing was deleted.");
            return "redirect:/agentic/projects/delete/" + id;
        }

        try {
            projectDeletionService.delete(project);
            redirectAttributes.addFlashAttribute("resultMessage", "Project '" + project.getName() + "' and all its content deleted.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("resultError", true);
            redirectAttributes.addFlashAttribute("resultMessage", "Could not delete project: " + e.getMessage());
        }

        return "redirect:/agentic/projects/";
    }
}
