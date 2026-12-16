package ch.ksfx.controller.agentic;

import ch.ksfx.dao.AgentDAO;
import ch.ksfx.dao.ProjectSecretDAO;
import ch.ksfx.model.Agent;
import ch.ksfx.model.ProjectSecret;
import ch.ksfx.services.agentic.ProjectSecretService;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The secret store for agents themselves (curl with $KSFX_AGENT_TOKEN, like the schedule API -
 * same inline bearer-token check, path permitAll). An agent sees only the secrets it has access to,
 * creates secrets only for itself (humans can share them further) and changes or deletes only the
 * ones it created. The list carries no values; one secret by name does.
 */
@RestController
@RequestMapping("/agentic/api/secrets")
public class AgentSecretApiController
{
    private final AgentDAO agentDAO;
    private final ProjectSecretDAO projectSecretDAO;
    private final ProjectSecretService projectSecretService;

    public AgentSecretApiController(AgentDAO agentDAO, ProjectSecretDAO projectSecretDAO, ProjectSecretService projectSecretService)
    {
        this.agentDAO = agentDAO;
        this.projectSecretDAO = projectSecretDAO;
        this.projectSecretService = projectSecretService;
    }

    @GetMapping
    public ResponseEntity<?> list(HttpServletRequest request)
    {
        Agent agent = authenticate(request);

        if (agent == null) {
            return error(HttpStatus.UNAUTHORIZED, "Unauthorized");
        }

        List<Map<String, Object>> secrets = new ArrayList<>();

        for (ProjectSecret secret : projectSecretService.secretsFor(agent)) {
            secrets.add(describe(secret, agent, false));
        }

        return ResponseEntity.ok(secrets);
    }

    @GetMapping("/{name}")
    public ResponseEntity<?> get(HttpServletRequest request, @PathVariable String name)
    {
        Agent agent = authenticate(request);

        if (agent == null) {
            return error(HttpStatus.UNAUTHORIZED, "Unauthorized");
        }

        ProjectSecret secret = visibleSecret(agent, name);

        return secret != null ? ResponseEntity.ok(describe(secret, agent, true)) : notFound(name);
    }

    @PostMapping
    public ResponseEntity<?> create(HttpServletRequest request, @RequestBody JsonNode body)
    {
        Agent agent = authenticate(request);

        if (agent == null) {
            return error(HttpStatus.UNAUTHORIZED, "Unauthorized");
        }

        if (agent.getProject() == null) {
            return error(HttpStatus.BAD_REQUEST, "You belong to no project - secrets are per project.");
        }

        String name = text(body, "name");
        String nameProblem = projectSecretService.nameProblem(agent.getProject().getId(), name, null);

        if (nameProblem != null) {
            return error(HttpStatus.BAD_REQUEST, nameProblem);
        }

        if (!body.hasNonNull("value") || body.path("value").asText().isEmpty()) {
            return error(HttpStatus.BAD_REQUEST, "\"value\" is required.");
        }

        ProjectSecret secret = new ProjectSecret();
        secret.setProject(agent.getProject());
        secret.setName(name);
        secret.setAgentAccess(ProjectSecret.AgentAccess.SELECTED);
        secret.setAgents(new ArrayList<>(Collections.singletonList(agent)));
        secret.setCreatedByAgent(agent);
        secret.setCreatedBy("Agent " + agent.getName());
        secret.setCreatedAt(new Date());

        String problem = apply(secret, body);
        if (problem != null) {
            return error(HttpStatus.BAD_REQUEST, problem);
        }

        projectSecretDAO.saveOrUpdateProjectSecret(secret);

        return ResponseEntity.status(HttpStatus.CREATED).body(describe(secret, agent, false));
    }

    @PutMapping("/{name}")
    public ResponseEntity<?> update(HttpServletRequest request, @PathVariable String name, @RequestBody JsonNode body)
    {
        Agent agent = authenticate(request);

        if (agent == null) {
            return error(HttpStatus.UNAUTHORIZED, "Unauthorized");
        }

        ProjectSecret secret = visibleSecret(agent, name);

        if (secret == null) {
            return notFound(name);
        }

        if (!createdBy(secret, agent)) {
            return error(HttpStatus.FORBIDDEN, "You can only change secrets you created - '" + name + "' was created by " + secret.getCreatedBy() + ". Ask a human of the project.");
        }

        if (body.has("name") && !name.equals(text(body, "name"))) {
            String nameProblem = projectSecretService.nameProblem(agent.getProject().getId(), text(body, "name"), secret.getId());
            if (nameProblem != null) {
                return error(HttpStatus.BAD_REQUEST, nameProblem);
            }
            secret.setName(text(body, "name"));
        }

        if (body.has("value") && body.path("value").asText("").isEmpty()) {
            return error(HttpStatus.BAD_REQUEST, "\"value\" must not be empty.");
        }

        String problem = apply(secret, body);
        if (problem != null) {
            return error(HttpStatus.BAD_REQUEST, problem);
        }

        projectSecretDAO.saveOrUpdateProjectSecret(secret);

        return ResponseEntity.ok(describe(secret, agent, false));
    }

    @DeleteMapping("/{name}")
    public ResponseEntity<?> delete(HttpServletRequest request, @PathVariable String name)
    {
        Agent agent = authenticate(request);

        if (agent == null) {
            return error(HttpStatus.UNAUTHORIZED, "Unauthorized");
        }

        ProjectSecret secret = visibleSecret(agent, name);

        if (secret == null) {
            return notFound(name);
        }

        if (!createdBy(secret, agent)) {
            return error(HttpStatus.FORBIDDEN, "You can only delete secrets you created - ask a human of the project.");
        }

        projectSecretDAO.deleteProjectSecret(secret);

        return ResponseEntity.noContent().build();
    }

    /** Value, description, service, expiresAt from the body - only the fields sent. Null or a problem. */
    private static String apply(ProjectSecret secret, JsonNode body)
    {
        if (body.hasNonNull("value")) {
            secret.setValue(body.path("value").asText());
        }
        if (body.has("description")) {
            secret.setDescription(blankToNull(text(body, "description")));
        }
        if (body.has("service")) {
            secret.setService(blankToNull(text(body, "service")));
        }
        if (body.has("expiresAt")) {
            String expiresAt = blankToNull(text(body, "expiresAt"));
            try {
                secret.setExpiresAt(expiresAt != null ? strictDate().parse(expiresAt) : null);
            } catch (ParseException e) {
                return "\"expiresAt\" must be a date YYYY-MM-DD.";
            }
        }

        secret.setUpdatedBy(secret.getCreatedByAgent() != null ? "Agent " + secret.getCreatedByAgent().getName() : secret.getUpdatedBy());
        secret.setUpdatedAt(new Date());

        return null;
    }

    private Map<String, Object> describe(ProjectSecret secret, Agent agent, boolean withValue)
    {
        Map<String, Object> description = new LinkedHashMap<>();
        description.put("name", secret.getName());
        if (withValue) {
            description.put("value", secret.getValue());
        }
        description.put("description", secret.getDescription());
        description.put("service", secret.getService());
        description.put("expiresAt", secret.getExpiresAt() != null ? new SimpleDateFormat("yyyy-MM-dd").format(secret.getExpiresAt()) : null);
        description.put("createdBy", secret.getCreatedBy());
        description.put("yours", createdBy(secret, agent));

        return description;
    }

    private ProjectSecret visibleSecret(Agent agent, String name)
    {
        if (agent.getProject() == null) {
            return null;
        }

        ProjectSecret secret = projectSecretDAO.getProjectSecretForName(agent.getProject().getId(), name);

        return secret != null && secret.isAvailableTo(agent) ? secret : null;
    }

    private static boolean createdBy(ProjectSecret secret, Agent agent)
    {
        return secret.getCreatedByAgent() != null && secret.getCreatedByAgent().getId().equals(agent.getId());
    }

    private ResponseEntity<?> notFound(String name)
    {
        return error(HttpStatus.NOT_FOUND, "No secret '" + name + "' you have access to.");
    }

    private static ResponseEntity<?> error(HttpStatus status, String message)
    {
        return ResponseEntity.status(status).body(Collections.singletonMap("error", message));
    }

    private static String text(JsonNode body, String field)
    {
        return body.hasNonNull(field) ? body.path(field).asText().trim() : null;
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

    private Agent authenticate(HttpServletRequest request)
    {
        String header = request.getHeader("Authorization");

        if (header == null || !header.startsWith("Bearer ")) {
            return null;
        }

        String token = header.substring("Bearer ".length()).trim();
        Agent agent = token.isEmpty() ? null : agentDAO.getAgentForApiToken(token);

        return agent != null && agent.getEnabled() ? agent : null;
    }
}
