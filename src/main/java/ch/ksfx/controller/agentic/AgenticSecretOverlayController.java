package ch.ksfx.controller.agentic;

import ch.ksfx.dao.AgentDAO;
import ch.ksfx.dao.ProjectSecretDAO;
import ch.ksfx.model.Agent;
import ch.ksfx.model.Project;
import ch.ksfx.model.ProjectSecret;
import ch.ksfx.model.user.User;
import ch.ksfx.services.agentic.ProjectSecretService;
import ch.ksfx.services.project.UserScope;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * The secrets overlay of the chat toolbar (same fragment-swap pattern as the schedules overlay):
 * "This agent" = the secrets the open agent gets, "Whole project" = all of the project. Rights:
 * READER sees everything incl. values, WRITER and OWNER also create, edit and delete. Values are
 * never part of the list HTML - fetched one at a time when someone clicks "show".
 */
@Controller
@RequestMapping("/agentic/secrets")
public class AgenticSecretOverlayController
{
    private final AgentDAO agentDAO;
    private final ProjectSecretDAO projectSecretDAO;
    private final ProjectSecretService projectSecretService;
    private final UserScope userScope;

    public AgenticSecretOverlayController(AgentDAO agentDAO, ProjectSecretDAO projectSecretDAO, ProjectSecretService projectSecretService, UserScope userScope)
    {
        this.agentDAO = agentDAO;
        this.projectSecretDAO = projectSecretDAO;
        this.projectSecretService = projectSecretService;
        this.userScope = userScope;
    }

    @GetMapping("/{agentId}/list")
    public String list(@PathVariable Long agentId, @RequestParam(value = "scope", defaultValue = "agent") String scope, Model model)
    {
        Agent agent = requireAgent(agentId, false);

        return renderList(agent, scope, model);
    }

    @GetMapping("/{agentId}/value/{id}")
    @ResponseBody
    public Map<String, String> value(@PathVariable Long agentId, @PathVariable Long id)
    {
        Agent agent = requireAgent(agentId, false);

        return Collections.singletonMap("value", requireSecret(agent, id).getValue());
    }

    @GetMapping("/{agentId}/edit")
    public String edit(@PathVariable Long agentId, @RequestParam(value = "id", required = false) Long id, Model model)
    {
        Agent agent = requireAgent(agentId, true);
        ProjectSecret secret;

        if (id != null) {
            secret = requireSecret(agent, id);
        } else {
            secret = new ProjectSecret();
            secret.setAgentAccess(ProjectSecret.AgentAccess.SELECTED); // a new secret is for this agent unless widened
            secret.setAgents(new ArrayList<>(Collections.singletonList(agent)));
        }

        return renderForm(agent, secret, null, model);
    }

    @PostMapping("/{agentId}/save")
    public String save(@PathVariable Long agentId,
                       @RequestParam(value = "id", required = false) Long id,
                       @RequestParam("name") String name,
                       @RequestParam(value = "value", required = false) String value,
                       @RequestParam(value = "description", required = false) String description,
                       @RequestParam(value = "service", required = false) String service,
                       @RequestParam(value = "expiresAt", required = false) String expiresAt,
                       @RequestParam(value = "agentAccess", defaultValue = "ALL") ProjectSecret.AgentAccess agentAccess,
                       @RequestParam(value = "agentIds", required = false) List<Long> agentIds,
                       @RequestParam(value = "scope", defaultValue = "agent") String scope,
                       Model model)
    {
        Agent agent = requireAgent(agentId, true);
        Project project = agent.getProject();
        boolean isNew = id == null;
        ProjectSecret secret = isNew ? new ProjectSecret() : requireSecret(agent, id);
        String trimmedName = name != null ? name.trim() : "";

        secret.setName(trimmedName);
        secret.setDescription(blankToNull(description));
        secret.setService(blankToNull(service));
        secret.setAgentAccess(agentAccess);

        List<Agent> chosen = new ArrayList<>();
        if (agentIds != null) {
            for (Agent candidate : agentDAO.getAgentsForProject(project.getId())) {
                if (agentIds.contains(candidate.getId())) {
                    chosen.add(candidate);
                }
            }
        }
        secret.getAgents().clear();
        if (agentAccess == ProjectSecret.AgentAccess.SELECTED) {
            secret.getAgents().addAll(chosen);
        }

        String error = projectSecretService.nameProblem(project.getId(), trimmedName, secret.getId());

        if (error == null && value != null && !value.isEmpty()) {
            secret.setValue(value);
        } else if (error == null && isNew) {
            error = "Please enter the value.";
        }

        if (error == null) {
            try {
                secret.setExpiresAt(blankToNull(expiresAt) != null ? strictDate().parse(expiresAt.trim()) : null);
            } catch (ParseException e) {
                error = "Expiry date: please use YYYY-MM-DD.";
            }
        }

        if (error != null) {
            return renderForm(agent, secret, error, model);
        }

        String who = userName();
        if (isNew) {
            secret.setProject(project);
            secret.setCreatedBy(who);
            secret.setCreatedAt(new Date());
        }
        secret.setUpdatedBy(who);
        secret.setUpdatedAt(new Date());
        projectSecretDAO.saveOrUpdateProjectSecret(secret);

        return renderList(agent, scope, model);
    }

    @PostMapping("/{agentId}/delete/{id}")
    public String delete(@PathVariable Long agentId, @PathVariable Long id, @RequestParam(value = "scope", defaultValue = "agent") String scope, Model model)
    {
        Agent agent = requireAgent(agentId, true);
        projectSecretDAO.deleteProjectSecret(requireSecret(agent, id));

        return renderList(agent, scope, model);
    }

    private String renderList(Agent agent, String scope, Model model)
    {
        boolean projectScope = "project".equals(scope);
        List<ProjectSecret> secrets = projectScope
                ? projectSecretDAO.getSecretsForProject(agent.getProject().getId())
                : projectSecretService.secretsFor(agent);

        model.addAttribute("agent", agent);
        model.addAttribute("secrets", secrets);
        model.addAttribute("projectScope", projectScope);
        model.addAttribute("canWrite", userScope.canWrite(userScope.currentUser(), agent.getProject()));

        return "agentic/secret/agentic_secret_overlay :: secretList";
    }

    private String renderForm(Agent agent, ProjectSecret secret, String error, Model model)
    {
        model.addAttribute("agent", agent);
        model.addAttribute("secret", secret);
        model.addAttribute("error", error);
        model.addAttribute("projectAgents", agentDAO.getAgentsForProject(agent.getProject().getId()).stream()
                .sorted((a, b) -> a.getName().compareToIgnoreCase(b.getName())).collect(Collectors.toList()));
        model.addAttribute("selectedAgentIds", secret.getAgents().stream().map(Agent::getId).collect(Collectors.toList()));
        model.addAttribute("expiresAtText", secret.getExpiresAt() != null ? new SimpleDateFormat("yyyy-MM-dd").format(secret.getExpiresAt()) : "");

        return "agentic/secret/agentic_secret_overlay :: secretForm";
    }

    /** The open agent; secrets need a project. write = WRITER or OWNER, else READER is enough. */
    private Agent requireAgent(Long agentId, boolean write)
    {
        Agent agent = agentDAO.getAgentForId(agentId);

        if (agent == null || agent.getProject() == null) {
            throw new IllegalArgumentException("No agent " + agentId + " with a project");
        }

        if (write) {
            userScope.requireWrite(agent.getProject());
        } else {
            userScope.requireRead(agent.getProject());
        }

        return agent;
    }

    private ProjectSecret requireSecret(Agent agent, Long id)
    {
        ProjectSecret secret = projectSecretDAO.getProjectSecretForId(id);

        if (secret == null || !secret.getProject().getId().equals(agent.getProject().getId())) {
            throw new IllegalArgumentException("No secret " + id + " in project " + agent.getProject().getId());
        }

        return secret;
    }

    private String userName()
    {
        User user = userScope.currentUser();

        return user != null ? user.getUsername() : "unknown";
    }

    private static String blankToNull(String value)
    {
        return value == null || value.trim().isEmpty() ? null : value.trim();
    }

    private static SimpleDateFormat strictDate()
    {
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd");
        format.setLenient(false);
        return format;
    }
}
