package ch.ksfx.controller.agentic;

import ch.ksfx.dao.AgentDAO;
import ch.ksfx.model.Agent;
import ch.ksfx.model.process.*;
import ch.ksfx.services.process.ProcessEngine;
import ch.ksfx.services.process.ProcessService;
import ch.ksfx.services.project.AgentScope;
import io.ebean.DB;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/**
 * Processes for agents: list the processes (templates) and running cases the agent may see,
 * start a case (e.g. "an invoice arrived"), read a case. Working on a step needs nothing here -
 * a step is a normal issue (Issue API), closing it moves the case on. Agents never approve: an
 * approval is a human decision by design (ProcessEngine).
 */
@RestController
@RequestMapping("/agentic/api/processes")
public class AgentProcessApiController
{
    private final AgentDAO agentDAO;
    private final ProcessService processService;
    private final ProcessEngine processEngine;

    public AgentProcessApiController(AgentDAO agentDAO, ProcessService processService, ProcessEngine processEngine)
    {
        this.agentDAO = agentDAO;
        this.processService = processService;
        this.processEngine = processEngine;
    }

    public static class DecideDto
    {
        public String decision;
        public String comment;
    }

    /** Only for approval steps whose process allows agents to approve, and only for an agent holding the role (four eyes apply). */
    @PostMapping("/case/{caseId}/step/{stepId}/decide")
    public ResponseEntity<?> decide(HttpServletRequest request, @PathVariable Long caseId, @PathVariable Long stepId, @RequestBody DecideDto body)
    {
        Agent agent = authenticate(request);

        if (agent == null) {
            return error(HttpStatus.UNAUTHORIZED, "Unauthorized");
        }

        ProcessCaseStep step = processEngine.stepForId(stepId);

        if (step == null || !step.getProcessCase().getId().equals(caseId) || !AgentScope.canAccess(agent, step.getProcessCase().getProject())) {
            return error(HttpStatus.NOT_FOUND, "Step not found");
        }

        if (body.decision == null || (!"approve".equalsIgnoreCase(body.decision) && !"reject".equalsIgnoreCase(body.decision))) {
            return error(HttpStatus.BAD_REQUEST, "decision must be \"approve\" or \"reject\"");
        }

        String failure = processEngine.decide(step, new ProcessEngine.Actor(null, agent), "approve".equalsIgnoreCase(body.decision), body.comment);

        if (failure != null) {
            return error(HttpStatus.FORBIDDEN, failure);
        }

        return ResponseEntity.ok(detail(step.getProcessCase()));
    }

    public static class StartDto
    {
        public String title;
        public Map<String, Object> fields;
    }

    @GetMapping({"", "/"})
    public ResponseEntity<?> list(HttpServletRequest request)
    {
        Agent agent = authenticate(request);

        if (agent == null) {
            return error(HttpStatus.UNAUTHORIZED, "Unauthorized");
        }

        List<Map<String, Object>> templates = new ArrayList<>();

        for (ProcessTemplate template : DB.find(ProcessTemplate.class).orderBy("name, id").findList()) {
            if (!AgentScope.canAccess(agent, template.getProject())) {
                continue;
            }

            Map<String, Object> dto = new LinkedHashMap<>();
            dto.put("id", template.getId());
            dto.put("name", template.getName());
            dto.put("description", template.getDescription());
            dto.put("projectId", template.getProject().getId());
            dto.put("trackerId", template.getTracker() == null ? null : template.getTracker().getId());
            List<Map<String, Object>> fields = new ArrayList<>();

            for (ProcessService.ProcessField field : processService.fieldsOf(template)) {
                fields.add(Map.of("key", field.key, "label", field.label, "type", field.type, "required", field.required));
            }

            dto.put("fields", fields);
            List<Map<String, Object>> steps = new ArrayList<>();

            for (ProcessTemplateStep step : processService.stepsOf(template)) {
                Map<String, Object> s = new LinkedHashMap<>();
                s.put("position", step.getPosition());
                s.put("name", step.getName());
                s.put("type", step.getStepType().name());
                s.put("role", step.getRole() == null ? null : step.getRole().getName());
                s.put("parallel", step.getParallel());
                steps.add(s);
            }

            dto.put("steps", steps);
            templates.add(dto);
        }

        List<Map<String, Object>> cases = new ArrayList<>();

        for (ProcessCase processCase : DB.find(ProcessCase.class).where().eq("status", ProcessCaseStatus.RUNNING).orderBy("startedAt desc").findList()) {
            if (AgentScope.canAccess(agent, processCase.getProject())) {
                cases.add(summary(processCase));
            }
        }

        return ResponseEntity.ok(Map.of("processes", templates, "runningCases", cases));
    }

    @PostMapping("/{templateId}/start")
    public ResponseEntity<?> start(HttpServletRequest request, @PathVariable Long templateId, @RequestBody StartDto body)
    {
        Agent agent = authenticate(request);

        if (agent == null) {
            return error(HttpStatus.UNAUTHORIZED, "Unauthorized");
        }

        ProcessTemplate template = processService.templateForId(templateId);

        if (template == null || !AgentScope.canAccess(agent, template.getProject())) {
            return error(HttpStatus.NOT_FOUND, "Process not found");
        }

        Map<String, String> values = new HashMap<>();

        if (body.fields != null) {
            body.fields.forEach((key, value) -> values.put(key, value == null ? null : String.valueOf(value)));
        }

        try {
            ProcessCase processCase = processEngine.start(template, body.title, values, new ProcessEngine.Actor(null, agent));
            return ResponseEntity.ok(detail(processCase));
        } catch (IllegalArgumentException e) {
            return error(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    @GetMapping("/case/{caseId}")
    public ResponseEntity<?> viewCase(HttpServletRequest request, @PathVariable Long caseId)
    {
        Agent agent = authenticate(request);

        if (agent == null) {
            return error(HttpStatus.UNAUTHORIZED, "Unauthorized");
        }

        ProcessCase processCase = processEngine.caseForId(caseId);

        if (processCase == null || !AgentScope.canAccess(agent, processCase.getProject())) {
            return error(HttpStatus.NOT_FOUND, "Case not found");
        }

        return ResponseEntity.ok(detail(processCase));
    }

    private Map<String, Object> summary(ProcessCase processCase)
    {
        Map<String, Object> dto = new LinkedHashMap<>();
        dto.put("caseId", processCase.getId());
        dto.put("title", processCase.getTitle());
        dto.put("process", processCase.getTemplateName());
        dto.put("status", processCase.getStatus().name());
        dto.put("startedAt", processCase.getStartedAt());
        List<String> current = new ArrayList<>();

        for (ProcessCaseStep step : processEngine.stepsOf(processCase)) {
            if (step.getStatus() == ProcessStepStatus.ACTIVE) {
                current.add(step.getPosition() + ". " + step.getName());
            }
        }

        dto.put("currentSteps", current);

        return dto;
    }

    private Map<String, Object> detail(ProcessCase processCase)
    {
        Map<String, Object> dto = summary(processCase);
        dto.put("fields", processEngine.fieldValuesOf(processCase));
        List<Map<String, Object>> steps = new ArrayList<>();

        for (ProcessCaseStep step : processEngine.stepsOf(processCase)) {
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("stepId", step.getId());
            s.put("position", step.getPosition());
            s.put("name", step.getName());
            s.put("type", step.getStepType().name());
            s.put("status", step.getStatus().name());
            s.put("agentsMayApprove", step.getAgentsMayApprove());
            s.put("role", step.getRoleName());
            s.put("issue", step.getIssue() == null ? null : step.getIssue().getIssueTracker().getId() + ":" + step.getIssue().getNumber());
            s.put("assignee", step.getIssue() == null ? null : step.getIssue().getAssigneeAgent() != null ? "agent:" + step.getIssue().getAssigneeAgent().getId()
                    : step.getIssue().getAssigneeUser() != null ? "user:" + step.getIssue().getAssigneeUser().getId() : null);
            steps.add(s);
        }

        dto.put("steps", steps);
        List<String> protocol = new ArrayList<>();

        for (ProcessEvent event : processEngine.eventsOf(processCase)) {
            protocol.add(new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm").format(event.getCreatedAt()) + " " + event.getActorName() + ": " + event.getMessage());
        }

        dto.put("protocol", protocol);

        return dto;
    }

    private Agent authenticate(HttpServletRequest request)
    {
        String header = request.getHeader("Authorization");

        if (header == null || !header.startsWith("Bearer ") || header.substring(7).trim().isEmpty()) {
            return null;
        }

        Agent agent = agentDAO.getAgentForApiToken(header.substring(7).trim());

        if (agent == null || !agent.getEnabled()) {
            return null;
        }

        request.setAttribute(ProcessEngine.AGENT_ACTOR_ATTRIBUTE, agent.getId());

        return agent;
    }

    private static ResponseEntity<?> error(HttpStatus status, String message)
    {
        return ResponseEntity.status(status).body(Collections.singletonMap("error", message));
    }
}
