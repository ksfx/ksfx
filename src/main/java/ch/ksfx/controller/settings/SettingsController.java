package ch.ksfx.controller.settings;

import ch.ksfx.dao.AgentDAO;
import ch.ksfx.dao.ProjectMembershipDAO;
import ch.ksfx.dao.ProjectSecretDAO;
import ch.ksfx.model.Agent;
import ch.ksfx.model.Project;
import ch.ksfx.model.ProjectSecret;
import ch.ksfx.model.user.User;
import ch.ksfx.services.ServerTexts;
import ch.ksfx.services.agentic.AgenticAccessService;
import ch.ksfx.services.agentic.ProjectPortsService;
import ch.ksfx.services.agentic.ProjectSecretService;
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
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * "Settings" of the simple UI level (UX redesign): one page that says what belongs to the current
 * workspace - people, AI accounts, credentials, applications - and leads to the existing pages
 * behind it. Credentials and applications get their own plain pages here (decision E6: they are
 * their own places, not hidden in a chat overlay / the rocket menu). Nothing here is a second
 * data model: credentials are the project's secrets, applications are its published ports.
 */
@Controller
@RequestMapping("/settings")
public class SettingsController
{
    private final ProjectContextService projectContextService;
    private final UserScope userScope;
    private final ProjectMembershipDAO projectMembershipDAO;
    private final AgenticAccessService agenticAccessService;
    private final ProjectSecretDAO projectSecretDAO;
    private final ProjectSecretService projectSecretService;
    private final ProjectPortsService projectPortsService;
    private final AgentDAO agentDAO;
    private final ServerTexts serverTexts;

    @org.springframework.beans.factory.annotation.Autowired
    private ch.ksfx.dao.user.UserDAO userDAO;

    public SettingsController(ProjectContextService projectContextService, UserScope userScope, ProjectMembershipDAO projectMembershipDAO,
                              AgenticAccessService agenticAccessService, ProjectSecretDAO projectSecretDAO, ProjectSecretService projectSecretService,
                              ProjectPortsService projectPortsService, AgentDAO agentDAO, ServerTexts serverTexts)
    {
        this.projectContextService = projectContextService;
        this.userScope = userScope;
        this.projectMembershipDAO = projectMembershipDAO;
        this.agenticAccessService = agenticAccessService;
        this.projectSecretDAO = projectSecretDAO;
        this.projectSecretService = projectSecretService;
        this.projectPortsService = projectPortsService;
        this.agentDAO = agentDAO;
        this.serverTexts = serverTexts;
    }

    @GetMapping({"", "/"})
    public String index(Model model)
    {
        Project project = requireProject();
        model.addAttribute("project", project);
        model.addAttribute("canManage", canManage(project));
        model.addAttribute("members", projectMembershipDAO.getMembershipsForProject(project.getId()));
        model.addAttribute("agents", agentDAO.getAgentsForProject(project.getId()));
        model.addAttribute("accessCards", agenticAccessService.cardsFor(project));
        model.addAttribute("secretCount", projectSecretDAO.getSecretsForProject(project.getId()).size());
        model.addAttribute("applications", projectPortsService.currentProjectPortLinks());

        return "settings/settings";
    }

    // ---- credentials (the project's secrets) ----

    @GetMapping("/credentials")
    public String credentials(Model model)
    {
        Project project = requireProject();
        model.addAttribute("project", project);
        model.addAttribute("canWrite", userScope.canWrite(userScope.currentUser(), project));
        model.addAttribute("secrets", projectSecretDAO.getSecretsForProject(project.getId()));
        model.addAttribute("agents", agentDAO.getAgentsForProject(project.getId()));

        return "settings/credentials";
    }

    /**
     * A new credential from the plain form: the user says what it is for ("Supplier shop password"),
     * KSFX derives the technical name (APP_SUPPLIER_SHOP_PASSWORD - also the environment variable the
     * teammates see). An existing one only gets a new value here; everything else is the pro overlay's job.
     */
    @PostMapping("/credentials/save")
    public String saveCredential(@RequestParam(value = "id", required = false) Long id,
                                 @RequestParam(value = "label", required = false) String label,
                                 @RequestParam(value = "value", required = false) String value,
                                 @RequestParam(value = "agentIds", required = false) List<Long> agentIds,
                                 RedirectAttributes redirectAttributes)
    {
        Project project = requireProject();
        userScope.requireWrite(project);
        String error = null;
        ProjectSecret secret;

        if (id != null) {
            secret = requireSecret(project, id);
        } else {
            secret = new ProjectSecret();
            String name = technicalName(label);
            error = label == null || label.trim().isEmpty() ? serverTexts.tr("Please say what the credential is for.") : projectSecretService.nameProblem(project.getId(), name, null);
            secret.setProject(project);
            secret.setName(name);
            secret.setDescription(label == null ? null : label.trim());
            secret.setCreatedBy(userName());
            secret.setCreatedAt(new Date());

            List<Agent> chosen = new ArrayList<>();

            for (Agent agent : agentDAO.getAgentsForProject(project.getId())) {
                if (agentIds != null && agentIds.contains(agent.getId())) {
                    chosen.add(agent);
                }
            }

            // nobody ticked = the whole team may use it
            secret.setAgentAccess(chosen.isEmpty() ? ProjectSecret.AgentAccess.ALL : ProjectSecret.AgentAccess.SELECTED);
            secret.getAgents().addAll(chosen);
        }

        if (error == null && (value == null || value.isEmpty())) {
            error = serverTexts.tr("Please enter the value.");
        }

        if (error != null) {
            redirectAttributes.addFlashAttribute("resultError", true);
            redirectAttributes.addFlashAttribute("resultMessage", error);
            redirectAttributes.addFlashAttribute("draftLabel", label);
            return "redirect:/settings/credentials";
        }

        secret.setValue(value);
        secret.setUpdatedBy(userName());
        secret.setUpdatedAt(new Date());
        projectSecretDAO.saveOrUpdateProjectSecret(secret);
        redirectAttributes.addFlashAttribute("resultMessage", serverTexts.tr("Saved."));

        return "redirect:/settings/credentials";
    }

    @PostMapping("/credentials/{id}/delete")
    public String deleteCredential(@PathVariable Long id, RedirectAttributes redirectAttributes)
    {
        Project project = requireProject();
        userScope.requireWrite(project);
        projectSecretDAO.deleteProjectSecret(requireSecret(project, id));
        redirectAttributes.addFlashAttribute("resultMessage", serverTexts.tr("Deleted."));

        return "redirect:/settings/credentials";
    }

    /** "Supplier shop password" -> APP_SUPPLIER_SHOP_PASSWORD (the APP_ prefix keeps clear of reserved names). */
    static String technicalName(String label)
    {
        String words = label == null ? "" : java.text.Normalizer.normalize(label.trim(), java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "").replace("ß", "ss").toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]+", "_").replaceAll("^_+|_+$", "");
        String name = "APP_" + (words.isEmpty() ? "CREDENTIAL" : words);

        return name.length() > 64 ? name.substring(0, 64).replaceAll("_+$", "") : name;
    }

    // ---- people (the project's memberships) ----

    @GetMapping("/people")
    public String people(Model model)
    {
        Project project = requireProject();
        model.addAttribute("project", project);
        model.addAttribute("canManage", canManage(project));
        model.addAttribute("members", projectMembershipDAO.getMembershipsForProject(project.getId()));
        model.addAttribute("me", userScope.currentUser());

        return "settings/people";
    }

    /** Adds an existing account by its exact login name or e-mail - no list of all accounts is shown to pick from. */
    @PostMapping("/people/add")
    public String addPerson(@RequestParam String who, @RequestParam(defaultValue = "WRITER") ch.ksfx.model.ProjectMembershipLevel level, RedirectAttributes redirectAttributes)
    {
        Project project = requireProject();
        userScope.requireManage(project);
        String wanted = who == null ? "" : who.trim();
        User found = null;

        for (User user : userDAO.getAllUsers()) {
            if (!wanted.isEmpty() && (wanted.equalsIgnoreCase(user.getUsername()) || wanted.equalsIgnoreCase(user.getEmail()))) {
                found = user;
                break;
            }
        }

        if (found == null) {
            return peopleResult(redirectAttributes, serverTexts.tr("There is no account with this name or e-mail. An administrator has to create the account first."));
        }

        if (projectMembershipDAO.getMembership(found.getId(), project.getId()) != null) {
            return peopleResult(redirectAttributes, serverTexts.tr("This person is already in the workspace."));
        }

        ch.ksfx.model.ProjectMembership membership = new ch.ksfx.model.ProjectMembership();
        membership.setUser(found);
        membership.setProject(project);
        membership.setLevel(level);
        membership.setCreatedAt(new Date());
        projectMembershipDAO.saveOrUpdateMembership(membership);

        return peopleResult(redirectAttributes, null);
    }

    @PostMapping("/people/{userId}/level")
    public String changeLevel(@PathVariable Long userId, @RequestParam ch.ksfx.model.ProjectMembershipLevel level, RedirectAttributes redirectAttributes)
    {
        Project project = requireProject();
        userScope.requireManage(project);
        ch.ksfx.model.ProjectMembership membership = projectMembershipDAO.getMembership(userId, project.getId());

        if (membership == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No such member");
        }

        if (level != ch.ksfx.model.ProjectMembershipLevel.OWNER && isLastOwner(project, membership)) {
            return peopleResult(redirectAttributes, serverTexts.tr("A workspace needs at least one person who manages it."));
        }

        membership.setLevel(level);
        projectMembershipDAO.saveOrUpdateMembership(membership);

        return peopleResult(redirectAttributes, null);
    }

    @PostMapping("/people/{userId}/remove")
    public String removePerson(@PathVariable Long userId, RedirectAttributes redirectAttributes)
    {
        Project project = requireProject();
        userScope.requireManage(project);
        ch.ksfx.model.ProjectMembership membership = projectMembershipDAO.getMembership(userId, project.getId());

        if (membership == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No such member");
        }

        if (isLastOwner(project, membership)) {
            return peopleResult(redirectAttributes, serverTexts.tr("A workspace needs at least one person who manages it."));
        }

        projectMembershipDAO.deleteMembership(membership);

        return peopleResult(redirectAttributes, null);
    }

    private boolean isLastOwner(Project project, ch.ksfx.model.ProjectMembership membership)
    {
        if (membership.getLevel() != ch.ksfx.model.ProjectMembershipLevel.OWNER) {
            return false;
        }

        return projectMembershipDAO.getMembershipsForProject(project.getId()).stream()
                .filter(m -> m.getLevel() == ch.ksfx.model.ProjectMembershipLevel.OWNER).count() <= 1;
    }

    private String peopleResult(RedirectAttributes redirectAttributes, String error)
    {
        redirectAttributes.addFlashAttribute("resultError", error != null);
        redirectAttributes.addFlashAttribute("resultMessage", error != null ? error : serverTexts.tr("Saved."));

        return "redirect:/settings/people";
    }

    // ---- applications (the project's published ports) ----

    @GetMapping("/applications")
    public String applications(Model model)
    {
        Project project = requireProject();
        List<ProjectPortsService.PortLink> links = projectPortsService.currentProjectPortLinks();
        model.addAttribute("project", project);
        model.addAttribute("canManage", canManage(project));
        model.addAttribute("applications", links);
        model.addAttribute("listening", links.isEmpty() ? Map.of() : projectPortsService.knock(project));

        return "settings/applications";
    }

    private ProjectSecret requireSecret(Project project, Long id)
    {
        ProjectSecret secret = projectSecretDAO.getProjectSecretForId(id);

        if (secret == null || secret.getProject() == null || !secret.getProject().getId().equals(project.getId())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No such credential");
        }

        return secret;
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

    private boolean canManage(Project project)
    {
        return userScope.canManage(userScope.currentUser(), project);
    }

    private String userName()
    {
        User user = userScope.currentUser();

        return user != null ? user.getUsername() : "unknown";
    }
}
