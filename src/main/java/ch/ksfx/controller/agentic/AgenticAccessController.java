package ch.ksfx.controller.agentic;

import ch.ksfx.dao.AgenticAccessDAO;
import ch.ksfx.dao.ProjectDAO;
import ch.ksfx.model.Agent;
import ch.ksfx.model.AgenticAccess;
import ch.ksfx.services.agentic.AgentModelCatalog;
import ch.ksfx.services.agentic.AgenticAccessService;
import ch.ksfx.services.agentic.CodexLoginService;
import ch.ksfx.services.agentic.provider.GeminiProvider;
import com.fasterxml.jackson.databind.ObjectMapper;
import ch.ksfx.model.AgenticAuthMode;
import ch.ksfx.model.AgenticProvider;
import ch.ksfx.model.Project;
import ch.ksfx.services.project.UserScope;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.io.IOException;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.stream.Collectors;

/**
 * A project's accesses (accounts, see {@link AgenticAccess}) with their defaults (model,
 * permission mode) and enabled switch: add, edit, delete. OWNER-only like the rest of the
 * project's Agentic settings; the OWNER sees the key in plaintext on the edit form (the cards only
 * show it masked). There is no default access - every agent names its own - so an access that
 * agents still run on cannot be deleted.
 */
@Controller
@RequestMapping("/agentic/projects/{projectId}/accesses")
public class AgenticAccessController
{
    private final ProjectDAO projectDAO;
    private final AgenticAccessDAO agenticAccessDAO;
    private final UserScope userScope;
    private final AgenticAccessService agenticAccessService;
    private final CodexLoginService codexLoginService;
    private final ObjectMapper objectMapper;
    private final AgentModelCatalog agentModelCatalog;

    public AgenticAccessController(ProjectDAO projectDAO, AgenticAccessDAO agenticAccessDAO, UserScope userScope, AgenticAccessService agenticAccessService,
                                   CodexLoginService codexLoginService, ObjectMapper objectMapper, AgentModelCatalog agentModelCatalog)
    {
        this.agentModelCatalog = agentModelCatalog;
        this.projectDAO = projectDAO;
        this.agenticAccessDAO = agenticAccessDAO;
        this.userScope = userScope;
        this.agenticAccessService = agenticAccessService;
        this.codexLoginService = codexLoginService;
        this.objectMapper = objectMapper;
    }

    /**
     * {@code returnTo=newAgent}: opened from the new-agent form of a project without an access -
     * after saving, back to that form instead of the settings page.
     */
    @GetMapping("/new")
    public String create(@PathVariable Long projectId, @RequestParam(value = "returnTo", required = false) String returnTo, Model model)
    {
        Project project = requireProject(projectId);
        AgenticAccess access = new AgenticAccess();
        access.setProject(project);

        model.addAttribute("project", project);
        model.addAttribute("access", access);
        model.addAttribute("returnTo", returnTo);
        model.addAttribute("providers", AgenticProvider.values());

        return "agentic/project/agentic_access_edit";
    }

    @GetMapping("/{accessId}/edit")
    public String edit(@PathVariable Long projectId, @PathVariable Long accessId,
                       @RequestParam(value = "returnTo", required = false) String returnTo, Model model)
    {
        Project project = requireProject(projectId);

        AgenticAccess access = requireAccess(project, accessId);

        model.addAttribute("project", project);
        model.addAttribute("access", access);
        model.addAttribute("returnTo", returnTo);
        model.addAttribute("providers", AgenticProvider.values());
        addChatGptLogin(access, model);

        return "agentic/project/agentic_access_edit";
    }

    /**
     * What the model and permission-mode dropdowns offer for a provider and auth mode - for the
     * access form and the agent form (agentic-model-select.js), both OWNER-only like this.
     */
    @GetMapping("/options")
    @ResponseBody
    public Map<String, Object> options(@PathVariable Long projectId, @RequestParam("provider") AgenticProvider provider,
                                       @RequestParam(value = "authMode", defaultValue = "API_KEY") AgenticAuthMode authMode)
    {
        requireProject(projectId);

        AgentModelCatalog.Catalog catalog = agentModelCatalog.catalogFor(provider, authMode);
        List<Map<String, String>> permissionModes = new java.util.ArrayList<>();

        for (String mode : AgenticProvider.PERMISSION_MODES) {
            Map<String, String> option = new LinkedHashMap<>();
            option.put("value", mode);
            option.put("label", provider.permissionModeLabel(mode));
            permissionModes.add(option);
        }

        Map<String, Object> options = new LinkedHashMap<>();
        options.put("models", catalog.getModels());
        options.put("defaultLabel", catalog.getDefaultLabel());
        options.put("source", catalog.getSource());
        options.put("permissionModes", permissionModes);

        return options;
    }

    /** The ChatGPT login panel of a Codex access with auth mode OAUTH (see CodexLoginService). */
    private void addChatGptLogin(AgenticAccess access, Model model)
    {
        if (access.getId() != null && access.getProvider() == AgenticProvider.CODEX && access.getAuthMode() == AgenticAuthMode.OAUTH) {
            model.addAttribute("chatGptLogin", true);
            model.addAttribute("chatGptSignedInAs", codexLoginService.signedInAs(access));
        }
    }

    @PostMapping("/{accessId}/chatgpt-login/start")
    @ResponseBody
    public Map<String, Object> startChatGptLogin(@PathVariable Long projectId, @PathVariable Long accessId)
    {
        AgenticAccess access = requireChatGptAccess(projectId, accessId);

        try {
            return loginState(codexLoginService.start(access), access);
        } catch (IOException e) {
            Map<String, Object> state = new LinkedHashMap<>();
            state.put("status", "FAILED");
            state.put("message", "Could not start the Codex CLI: " + e.getMessage());
            return state;
        }
    }

    @GetMapping("/{accessId}/chatgpt-login/status")
    @ResponseBody
    public Map<String, Object> chatGptLoginStatus(@PathVariable Long projectId, @PathVariable Long accessId)
    {
        AgenticAccess access = requireChatGptAccess(projectId, accessId);

        return loginState(codexLoginService.status(access), access);
    }

    @PostMapping("/{accessId}/chatgpt-login/cancel")
    @ResponseBody
    public Map<String, Object> cancelChatGptLogin(@PathVariable Long projectId, @PathVariable Long accessId)
    {
        AgenticAccess access = requireChatGptAccess(projectId, accessId);
        codexLoginService.cancel(access);

        return loginState(null, access);
    }

    @PostMapping("/{accessId}/chatgpt-logout")
    public String chatGptLogout(@PathVariable Long projectId, @PathVariable Long accessId, RedirectAttributes redirectAttributes) throws IOException
    {
        AgenticAccess access = requireChatGptAccess(projectId, accessId);
        codexLoginService.logout(access);
        redirectAttributes.addFlashAttribute("message", "'" + access.getName() + "' is signed out of ChatGPT - its agents cannot run until someone signs in again.");

        return "redirect:/agentic/projects/" + projectId + "/accesses/" + accessId + "/edit";
    }

    private Map<String, Object> loginState(CodexLoginService.Attempt attempt, AgenticAccess access)
    {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("status", attempt != null ? attempt.getStatus() : "NONE");
        state.put("url", attempt != null ? attempt.getUrl() : null);
        state.put("code", attempt != null ? attempt.getCode() : null);
        state.put("message", attempt != null ? attempt.getMessage() : null);
        state.put("signedInAs", codexLoginService.signedInAs(access));

        return state;
    }

    private AgenticAccess requireChatGptAccess(Long projectId, Long accessId)
    {
        AgenticAccess access = requireAccess(requireProject(projectId), accessId);

        if (access.getProvider() != AgenticProvider.CODEX || access.getAuthMode() != AgenticAuthMode.OAUTH) {
            throw new IllegalArgumentException("Access " + accessId + " is not a Codex access with ChatGPT login");
        }

        return access;
    }

    @PostMapping("/save")
    public String save(@PathVariable Long projectId,
                       @RequestParam(value = "id", required = false) Long accessId,
                       @RequestParam("name") String name,
                       @RequestParam(value = "provider", defaultValue = "CLAUDE") AgenticProvider provider,
                       @RequestParam("authMode") AgenticAuthMode authMode,
                       @RequestParam(value = "apiKey", required = false) String apiKey,
                       @RequestParam(value = "defaultModel", required = false) String defaultModel,
                       @RequestParam(value = "defaultPermissionMode", required = false) String defaultPermissionMode,
                       @RequestParam(value = "enabled", defaultValue = "false") boolean enabled,
                       @RequestParam(value = "ksfxProvided", defaultValue = "false") boolean ksfxProvided,
                       @RequestParam(value = "returnTo", required = false) String returnTo,
                       Model model, RedirectAttributes redirectAttributes)
    {
        Project project = requireProject(projectId);
        AgenticAccess access = accessId != null ? requireAccess(project, accessId) : new AgenticAccess();
        // Offering an access as "KSFX AI" is the platform administrator's act, and only in an admin
        // workspace (whose owners may see its key anyway). Anybody else saving keeps what is stored.
        boolean mayOffer = userScope.isAdmin(userScope.currentUser()) && project.getAdminProject();
        boolean offer = mayOffer ? ksfxProvided : access.isKsfxProvided();

        access.setName(name != null ? name.trim() : "");
        access.setProvider(provider);
        access.setAuthMode(authMode);
        access.setApiKey(authMode == AgenticAuthMode.OAUTH || apiKey == null || apiKey.trim().isEmpty() ? null : apiKey.trim());
        access.setDefaultModel(defaultModel == null || defaultModel.trim().isEmpty() ? null : defaultModel.trim());
        access.setDefaultPermissionMode(defaultPermissionMode == null || defaultPermissionMode.trim().isEmpty() ? "default" : defaultPermissionMode.trim());
        access.setEnabled(enabled);
        access.setKsfxProvided(offer);

        String error = access.getName().isEmpty() ? "Please give the access a name, e.g. \"Company API key\"."
                : offer && authMode != AgenticAuthMode.API_KEY ? "KSFX AI needs an access with an API key - a personal subscription login cannot be shared and has no price per use."
                : !provider.isAvailable() ? provider.getLabel() + " is not available yet - KSFX cannot run agents on it so far."
                : !provider.supports(authMode) ? provider.getLabel() + " accesses support " + authModesText(provider) + " only."
                : !AgenticProvider.isPermissionMode(access.getDefaultPermissionMode()) ? "Unknown permission mode '" + access.getDefaultPermissionMode() + "' - choose one of the list."
                : provider == AgenticProvider.GEMINI && authMode == AgenticAuthMode.SETUP_TOKEN && GeminiProvider.googleLoginProblem(objectMapper, access.getApiKey()) != null
                        ? "Google login: " + GeminiProvider.googleLoginProblem(objectMapper, access.getApiKey())
                : null;

        if (error != null) {
            model.addAttribute("project", project);
            model.addAttribute("access", access);
            model.addAttribute(access.getName().isEmpty() ? "nameError" : "providerError", error);
            model.addAttribute("returnTo", returnTo);
            model.addAttribute("providers", AgenticProvider.values());
            addChatGptLogin(access, model);

            return "agentic/project/agentic_access_edit";
        }

        if (access.getId() == null) {
            access.setProject(project);
            access.setCreatedAt(new Date());
        }

        agenticAccessDAO.saveOrUpdateAgenticAccess(access);

        // A ChatGPT access is only half done before someone signs in - that happens on its edit page.
        if (provider == AgenticProvider.CODEX && authMode == AgenticAuthMode.OAUTH && codexLoginService.signedInAs(access) == null) {
            redirectAttributes.addFlashAttribute("message", "Access '" + access.getName() + "' saved - now sign in with ChatGPT below.");

            return "redirect:/agentic/projects/" + projectId + "/accesses/" + access.getId() + "/edit"
                    + ("newAgent".equals(returnTo) ? "?returnTo=newAgent" : "");
        }

        if ("newAgent".equals(returnTo)) {
            redirectAttributes.addFlashAttribute("resultMessage", "Access '" + access.getName() + "' saved - step 2 of 2: create the first agent, it runs on that access.");

            return "redirect:/agentic/edit";
        }

        redirectAttributes.addFlashAttribute("message", "Access '" + access.getName() + "' saved.");

        return redirectToSettings(projectId);
    }

    @PostMapping("/{accessId}/delete")
    public String delete(@PathVariable Long projectId, @PathVariable Long accessId, RedirectAttributes redirectAttributes)
    {
        Project project = requireProject(projectId);
        AgenticAccess access = requireAccess(project, accessId);

        // No agent may end up without an access: switch them over first.
        List<Agent> users = agenticAccessService.agentsUsing(access);

        if (!users.isEmpty()) {
            redirectAttributes.addFlashAttribute("accessError", "'" + access.getName() + "' is still used by "
                    + users.stream().map(Agent::getName).collect(Collectors.joining(", "))
                    + " - switch them to another access first.");

            return redirectToSettings(projectId);
        }

        agenticAccessDAO.deleteAgenticAccess(access);
        redirectAttributes.addFlashAttribute("message", "Access '" + access.getName() + "' deleted.");

        return redirectToSettings(projectId);
    }

    private static String authModesText(AgenticProvider provider)
    {
        return provider.getAuthModes().stream()
                .map(mode -> mode == AgenticAuthMode.API_KEY ? "API key"
                        : mode == AgenticAuthMode.SETUP_TOKEN ? (provider == AgenticProvider.GEMINI ? "Google login" : "setup token")
                        : provider == AgenticProvider.CODEX ? "ChatGPT login" : "host login")
                .collect(Collectors.joining(", "));
    }

    private String redirectToSettings(Long projectId)
    {
        return "redirect:/agentic/projects/" + projectId + "/settings/";
    }

    private Project requireProject(Long projectId)
    {
        Project project = projectDAO.getProjectForId(projectId);

        if (project == null) {
            throw new IllegalArgumentException("No project with id " + projectId);
        }

        userScope.requireManage(project); // accesses are project configuration - OWNER only

        return project;
    }

    private AgenticAccess requireAccess(Project project, Long accessId)
    {
        AgenticAccess access = agenticAccessDAO.getAgenticAccessForId(accessId);

        if (access == null || access.getProject() == null || !access.getProject().getId().equals(project.getId())) {
            throw new IllegalArgumentException("No access with id " + accessId + " in project " + project.getId());
        }

        return access;
    }
}
