package ch.ksfx.controller.process;

import ch.ksfx.dao.AgentDAO;
import ch.ksfx.dao.IssueTrackerDAO;
import ch.ksfx.dao.user.UserDAO;
import ch.ksfx.model.Agent;
import ch.ksfx.model.Project;
import ch.ksfx.model.issues.IssueTracker;
import ch.ksfx.model.process.*;
import ch.ksfx.model.user.User;
import ch.ksfx.services.issues.IssueAssigneeService;
import ch.ksfx.services.process.ProcessEngine;
import ch.ksfx.services.process.ProcessService;
import ch.ksfx.services.project.ProjectContextService;
import ch.ksfx.services.project.UserScope;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.*;

/**
 * Processes (concept: responsibilities, approvals, process templates, cases) - the human UI.
 * Tabs: My tasks, Cases, Templates, Roles. Reading needs project read access; starting a case or
 * finishing a task needs write access; templates and roles are an OWNER thing; approving needs
 * the role (ProcessEngine.canDecide). The agent-facing counterpart is AgentProcessApiController.
 */
@Controller
@RequestMapping("/processes")
public class ProcessController
{
    private final ProcessService processService;
    private final ProcessEngine processEngine;
    private final ProjectContextService projectContextService;
    private final UserScope userScope;
    private final IssueTrackerDAO issueTrackerDAO;
    private final IssueAssigneeService issueAssigneeService;
    private final UserDAO userDAO;
    private final AgentDAO agentDAO;

    @org.springframework.beans.factory.annotation.Autowired
    private ch.ksfx.services.ServerTexts serverTexts;

    public ProcessController(ProcessService processService, ProcessEngine processEngine, ProjectContextService projectContextService, UserScope userScope,
                             IssueTrackerDAO issueTrackerDAO, IssueAssigneeService issueAssigneeService, UserDAO userDAO, AgentDAO agentDAO)
    {
        this.processService = processService;
        this.processEngine = processEngine;
        this.projectContextService = projectContextService;
        this.userScope = userScope;
        this.issueTrackerDAO = issueTrackerDAO;
        this.issueAssigneeService = issueAssigneeService;
        this.userDAO = userDAO;
        this.agentDAO = agentDAO;
    }

    @GetMapping({"", "/"})
    public String root(jakarta.servlet.http.HttpServletRequest request)
    {
        Project project = requireProject();

        if (ch.ksfx.services.DisplayModeInterceptor.newInterface(request)) { // simple level: workflows first, running cases on the same page
            return "redirect:/processes/templates";
        }

        return processEngine.tasksFor(project, userScope.currentUser()).isEmpty() ? "redirect:/processes/cases" : "redirect:/processes/tasks";
    }

    // ---- my tasks ----

    @GetMapping("/tasks")
    public String tasks(Model model)
    {
        Project project = requireProject();
        base(model, project, "tasks");
        model.addAttribute("tasks", processEngine.tasksFor(project, userScope.currentUser()));
        return "process/process_tasks";
    }

    // ---- cases ----

    @GetMapping("/cases")
    public String cases(@RequestParam(defaultValue = "running") String filter, Model model)
    {
        Project project = requireProject();
        base(model, project, "cases");
        ProcessCaseStatus status = "running".equals(filter) ? ProcessCaseStatus.RUNNING : "done".equals(filter) ? ProcessCaseStatus.COMPLETED
                : "cancelled".equals(filter) ? ProcessCaseStatus.CANCELLED : null;
        List<ProcessCase> cases = processEngine.casesOf(project, status);
        Map<Long, List<ProcessCaseStep>> steps = new HashMap<>();
        cases.forEach(c -> steps.put(c.getId(), processEngine.stepsOf(c)));
        model.addAttribute("filter", filter);
        model.addAttribute("cases", cases);
        model.addAttribute("caseSteps", steps);
        model.addAttribute("runningCount", processEngine.casesOf(project, ProcessCaseStatus.RUNNING).size());
        return "process/process_cases";
    }

    @GetMapping("/case/{caseId}")
    public String viewCase(@PathVariable Long caseId, Model model)
    {
        ProcessCase processCase = requireCase(caseId);
        base(model, processCase.getProject(), "cases");
        User me = userScope.currentUser();
        List<ProcessCaseStep> steps = processEngine.stepsOf(processCase);
        Map<Long, Boolean> canDecide = new HashMap<>();
        Map<Long, String> whyNot = new HashMap<>();
        Map<Long, List<ProcessApproval>> approvals = new HashMap<>();
        Map<Long, String> approvers = new HashMap<>();

        for (ProcessCaseStep step : steps) {
            if (step.getStepType() == ProcessStepType.APPROVAL) {
                canDecide.put(step.getId(), processEngine.canDecide(step, me));
                whyNot.put(step.getId(), serverTexts.tr(processEngine.whyNotDecide(step, me)));
                approvals.put(step.getId(), processEngine.approvalsOf(step));
                StringJoiner names = new StringJoiner(", ");
                processEngine.eligibleApprovers(step).forEach(a -> names.add(a.agent() != null ? a.agent().getName() + " (agent)" : a.name()));
                approvers.put(step.getId(), names.toString());
            }
        }

        List<String[]> fields = new ArrayList<>();
        processEngine.fieldsOf(processCase).forEach(f -> fields.add(new String[]{f.label(), f.value()}));

        model.addAttribute("processCase", processCase);
        model.addAttribute("steps", steps);
        model.addAttribute("fields", fields);
        model.addAttribute("events", processEngine.eventsOf(processCase));
        model.addAttribute("canDecide", canDecide);
        model.addAttribute("whyNot", whyNot);
        model.addAttribute("approvals", approvals);
        model.addAttribute("approvers", approvers);
        model.addAttribute("canCancel", processCase.getStatus() == ProcessCaseStatus.RUNNING && (projectContextService.canManage()
                || (me != null && processCase.getStartedByUser() != null && processCase.getStartedByUser().getId().equals(me.getId()))));
        return "process/process_case";
    }

    @PostMapping("/case/{caseId}/step/{stepId}/decide")
    public String decide(@PathVariable Long caseId, @PathVariable Long stepId, @RequestParam String decision,
                         @RequestParam(required = false) String comment, @RequestParam(required = false) String back, RedirectAttributes redirectAttributes)
    {
        ProcessCaseStep step = requireStep(caseId, stepId);
        userScope.requireRead(step.getProcessCase().getProject());
        String error = processEngine.decide(step, new ProcessEngine.Actor(userScope.currentUser(), null), "approve".equals(decision), comment);
        flash(redirectAttributes, error, "approve".equals(decision) ? "Approved." : "Rejected - the case went back.");
        return "redirect:" + backTo(back, "/processes/case/" + caseId);
    }

    @PostMapping("/case/{caseId}/step/{stepId}/done")
    public String done(@PathVariable Long caseId, @PathVariable Long stepId, RedirectAttributes redirectAttributes)
    {
        ProcessCaseStep step = requireStep(caseId, stepId);
        userScope.requireWrite(step.getProcessCase().getProject());
        flash(redirectAttributes, processEngine.completeTask(step, processEngine.currentActor()), "Step done.");
        return "redirect:/processes/case/" + caseId;
    }

    @PostMapping("/case/{caseId}/cancel")
    public String cancel(@PathVariable Long caseId, @RequestParam(required = false) String reason, RedirectAttributes redirectAttributes)
    {
        ProcessCase processCase = requireCase(caseId);
        User me = userScope.currentUser();
        boolean starter = me != null && processCase.getStartedByUser() != null && processCase.getStartedByUser().getId().equals(me.getId());

        if (!starter) {
            userScope.requireManage(processCase.getProject());
        } else {
            userScope.requireWrite(processCase.getProject());
        }

        processEngine.cancel(processCase, processEngine.currentActor(), reason);
        flash(redirectAttributes, null, "Case cancelled.");
        return "redirect:/processes/case/" + caseId;
    }

    // ---- start ----

    @GetMapping("/start/{templateId}")
    public String startForm(@PathVariable Long templateId, Model model)
    {
        ProcessTemplate template = requireTemplate(templateId);
        userScope.requireWrite(template.getProject());
        base(model, template.getProject(), "cases");
        model.addAttribute("template", template);
        model.addAttribute("fields", processService.fieldsOf(template));
        model.addAttribute("steps", processService.stepsOf(template));
        return "process/process_start";
    }

    @PostMapping("/start/{templateId}")
    public String start(@PathVariable Long templateId, @RequestParam Map<String, String> params, RedirectAttributes redirectAttributes)
    {
        ProcessTemplate template = requireTemplate(templateId);
        userScope.requireWrite(template.getProject());
        Map<String, String> values = new HashMap<>();
        params.forEach((key, value) -> {
            if (key.startsWith("field_")) {
                values.put(key.substring("field_".length()), value);
            }
        });

        try {
            ProcessCase processCase = processEngine.start(template, params.get("title"), values, processEngine.currentActor());
            return "redirect:/processes/case/" + processCase.getId();
        } catch (IllegalArgumentException e) {
            flash(redirectAttributes, e.getMessage(), null);
            redirectAttributes.addFlashAttribute("formValues", params);
            return "redirect:/processes/start/" + templateId;
        }
    }

    // ---- templates ----

    @GetMapping("/templates")
    public String templates(Model model)
    {
        Project project = requireProject();
        base(model, project, "templates");
        List<ProcessTemplate> templates = processService.templatesOf(project);
        Map<Long, List<ProcessTemplateStep>> steps = new HashMap<>();
        templates.forEach(t -> steps.put(t.getId(), processService.stepsOf(t)));
        model.addAttribute("templateSteps", steps);
        model.addAttribute("trackers", trackersOf(project));
        List<ProcessCase> runningCases = processEngine.casesOf(project, ProcessCaseStatus.RUNNING);
        Map<Long, List<ProcessCaseStep>> caseSteps = new HashMap<>();
        runningCases.forEach(c -> caseSteps.put(c.getId(), processEngine.stepsOf(c)));
        model.addAttribute("runningCases", runningCases);
        model.addAttribute("caseSteps", caseSteps);
        return "process/process_templates";
    }

    @PostMapping("/templates/create")
    public String createTemplate(@RequestParam String name, RedirectAttributes redirectAttributes)
    {
        Project project = requireProject();
        userScope.requireManage(project);

        if (name == null || name.isBlank()) {
            flash(redirectAttributes, "A process needs a name.", null);
            return "redirect:/processes/templates";
        }

        List<IssueTracker> trackers = trackersOf(project);

        if (trackers.isEmpty()) {
            // Steps become issues, so a process needs a tracker - create one instead of sending the
            // user away to Issues first (the editor could not even be saved without one).
            IssueTracker tracker = new IssueTracker();
            tracker.setProject(project);
            tracker.setName("Aufgaben");
            tracker.setCreatedAt(new java.util.Date());
            issueTrackerDAO.saveOrUpdateIssueTracker(tracker);
            trackers = List.of(tracker);
        }

        User me = userScope.currentUser();
        ProcessTemplate template = processService.createTemplate(project, name, trackers.isEmpty() ? null : trackers.get(0), me == null ? null : me.getUsername());
        return "redirect:/processes/templates/" + template.getId();
    }

    @GetMapping("/templates/{templateId}")
    public String editTemplate(@PathVariable Long templateId, Model model)
    {
        ProcessTemplate template = requireTemplate(templateId);
        base(model, template.getProject(), "templates");
        model.addAttribute("template", template);
        model.addAttribute("trackers", trackersOf(template.getProject()));
        model.addAttribute("roles", processService.rolesOf(template.getProject()));
        // editor state: the saved template, or the rejected draft after a failed save (flash attributes)
        Object draftFields = model.asMap().get("draftFieldsJson");
        Object draftSteps = model.asMap().get("draftStepsJson");
        model.addAttribute("editorJson", editorJson(draftFields != null ? (String) draftFields : template.getFields() == null ? "[]" : template.getFields(),
                draftSteps != null ? (String) draftSteps : processService.stepsJson(template), processService.rolesOf(template.getProject()), humansPerRole(template.getProject()),
                membersPerRole(template.getProject()), candidates(template.getProject())));
        model.addAttribute("steps", processService.stepsOf(template));
        model.addAttribute("fields", processService.fieldsOf(template));
        return "process/process_template";
    }

    @PostMapping("/templates/{templateId}/save")
    public String saveTemplate(@PathVariable Long templateId, @RequestParam String name, @RequestParam(required = false) String description,
                               @RequestParam(required = false) Long trackerId, @RequestParam String fieldsJson, @RequestParam String stepsJson,
                               RedirectAttributes redirectAttributes)
    {
        ProcessTemplate template = requireTemplate(templateId);
        userScope.requireManage(template.getProject());
        IssueTracker tracker = trackerId == null ? null : issueTrackerDAO.getIssueTrackerForId(trackerId);
        stepsJson = resolveDirectAssignees(template.getProject(), stepsJson);
        String error = processService.saveTemplate(template, name, description, tracker, fieldsJson, stepsJson);

        if (error != null) {
            flash(redirectAttributes, error, null);
            redirectAttributes.addFlashAttribute("draftFieldsJson", fieldsJson);
            redirectAttributes.addFlashAttribute("draftStepsJson", stepsJson);
        } else {
            flash(redirectAttributes, null, "Process saved. Running cases keep the version they were started with.");
        }

        return "redirect:/processes/templates/" + templateId;
    }

    @PostMapping("/templates/{templateId}/delete")
    public String deleteTemplate(@PathVariable Long templateId, RedirectAttributes redirectAttributes)
    {
        ProcessTemplate template = requireTemplate(templateId);
        userScope.requireManage(template.getProject());
        processService.deleteTemplate(template);
        flash(redirectAttributes, null, "Process deleted - its cases stay as they are.");
        return "redirect:/processes/templates";
    }

    // ---- roles ----

    @GetMapping("/roles")
    public String roles(Model model)
    {
        Project project = requireProject();
        base(model, project, "roles");
        List<ProcessRole> roles = processService.rolesOf(project);
        Map<Long, List<ProcessRoleMember>> members = new HashMap<>();
        roles.forEach(r -> members.put(r.getId(), processService.membersOf(r)));
        model.addAttribute("roleMembers", members);
        // which workflows name each role - so nobody removes a name a workflow still counts on
        Map<Long, List<ProcessTemplate>> roleUse = new HashMap<>();
        for (ProcessTemplate template : processService.templatesOf(project)) {
            processService.stepsOf(template).forEach(step -> {
                if (step.getRole() != null) {
                    List<ProcessTemplate> list = roleUse.computeIfAbsent(step.getRole().getId(), k -> new ArrayList<>());
                    if (!list.contains(template)) {
                        list.add(template);
                    }
                }
            });
        }
        model.addAttribute("roleUse", roleUse);
        // readers only read: roles hold people who may write in the project (approving and doing tasks are writes)
        model.addAttribute("userCandidates", issueAssigneeService.userCandidates(project).stream().filter(u -> userScope.canWrite(u, project)).toList());
        model.addAttribute("agentCandidates", issueAssigneeService.agentCandidates(project, userScope.currentUser()));
        return "process/process_roles";
    }

    @PostMapping("/roles/create")
    public String createRole(@RequestParam String name, @RequestParam(required = false) String description, RedirectAttributes redirectAttributes)
    {
        Project project = requireProject();
        userScope.requireManage(project);
        ProcessRole role = new ProcessRole();
        role.setProject(project);
        flash(redirectAttributes, processService.saveRole(role, name, description), "Role created.");
        return "redirect:/processes/roles";
    }

    @PostMapping("/roles/{roleId}/save")
    public String saveRole(@PathVariable Long roleId, @RequestParam String name, @RequestParam(required = false) String description, RedirectAttributes redirectAttributes)
    {
        ProcessRole role = requireRole(roleId);
        flash(redirectAttributes, processService.saveRole(role, name, description), "Role saved.");
        return "redirect:/processes/roles";
    }

    @PostMapping("/roles/{roleId}/delete")
    public String deleteRole(@PathVariable Long roleId, RedirectAttributes redirectAttributes)
    {
        processService.deleteRole(requireRole(roleId));
        flash(redirectAttributes, null, "Role deleted.");
        return "redirect:/processes/roles";
    }

    @PostMapping("/roles/{roleId}/member/add")
    public String addMember(@PathVariable Long roleId, @RequestParam String member, RedirectAttributes redirectAttributes)
    {
        ProcessRole role = requireRole(roleId);

        if (!issueAssigneeService.isAllowed(role.getProject(), member, userScope.currentUser()) || member.isBlank()) {
            flash(redirectAttributes, "This person or agent is not available in this project.", null);
            return "redirect:/processes/roles";
        }

        User user = member.startsWith("user:") ? userDAO.getUser(Long.valueOf(member.substring(5))) : null;
        Agent agent = member.startsWith("agent:") ? agentDAO.getAgentForId(Long.valueOf(member.substring(6))) : null;
        if (user != null && !userScope.canWrite(user, role.getProject())) {
            flash(redirectAttributes, user.getUsername() + " may only read in this project - roles need people who may write.", null);
            return "redirect:/processes/roles";
        }

        flash(redirectAttributes, processService.addMember(role, user, agent), null);
        return "redirect:/processes/roles";
    }

    @PostMapping("/roles/member/{memberId}/update")
    public String updateMember(@PathVariable Long memberId, @RequestParam String change)
    {
        ProcessRoleMember member = processService.memberForId(memberId);

        if (member == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }

        requireRole(member.getRole().getId());

        switch (change) {
            case "up", "down" -> {
                processService.moveMember(member, "up".equals(change));
                return "redirect:/processes/roles";
            }
            case "absent" -> member.setAbsent(!member.getAbsent());
            case "remove" -> {
                processService.removeMember(member);
                return "redirect:/processes/roles";
            }
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }

        processService.saveMember(member);
        return "redirect:/processes/roles";
    }

    // ---- helpers ----

    private void base(Model model, Project project, String tab)
    {
        projectContextService.follow(project);
        model.addAttribute("tab", tab);
        model.addAttribute("project", project);
        model.addAttribute("templates", processService.templatesOf(project));
        model.addAttribute("roles", processService.rolesOf(project));
        model.addAttribute("taskCount", processEngine.tasksFor(project, userScope.currentUser()).size());
    }

    private Project requireProject()
    {
        Project project = projectContextService.current();

        if (project == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No project");
        }

        userScope.requireAccess(project);

        return project;
    }

    private ProcessCase requireCase(Long caseId)
    {
        ProcessCase processCase = processEngine.caseForId(caseId);

        if (processCase == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Case not found");
        }

        userScope.requireRead(processCase.getProject());

        return processCase;
    }

    private ProcessCaseStep requireStep(Long caseId, Long stepId)
    {
        ProcessCaseStep step = processEngine.stepForId(stepId);

        if (step == null || !step.getProcessCase().getId().equals(caseId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Step not found");
        }

        return step;
    }

    private ProcessTemplate requireTemplate(Long templateId)
    {
        ProcessTemplate template = processService.templateForId(templateId);

        if (template == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Process not found");
        }

        userScope.requireRead(template.getProject());

        return template;
    }

    private ProcessRole requireRole(Long roleId)
    {
        ProcessRole role = processService.roleForId(roleId);

        if (role == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Role not found");
        }

        userScope.requireManage(role.getProject());

        return role;
    }

    private List<IssueTracker> trackersOf(Project project)
    {
        List<IssueTracker> trackers = new ArrayList<>();

        for (IssueTracker tracker : issueTrackerDAO.getAllIssueTrackers()) {
            if (tracker.getProject() != null && tracker.getProject().getId().equals(project.getId())) {
                trackers.add(tracker);
            }
        }

        return trackers;
    }

    /** How many people (not agents) hold each role - the editor warns when four eyes cannot work. */
    private Map<Long, Long> humansPerRole(Project project)
    {
        Map<Long, Long> humans = new HashMap<>();
        processService.rolesOf(project).forEach(r -> humans.put(r.getId(), processService.membersOf(r).stream().filter(m -> m.getUser() != null).count()));
        return humans;
    }

    /** {"fields":[..],"steps":[..],"roles":[{id,name}]} for process-editor.js, safe inside a script element. */
    /** "user:5" / "agent:9" per role, in line order - the editor shows a role held by one person as that person. */
    private Map<Long, List<String>> membersPerRole(Project project)
    {
        Map<Long, List<String>> result = new HashMap<>();

        for (ProcessRole role : processService.rolesOf(project)) {
            List<String> keys = new ArrayList<>();
            processService.membersOf(role).forEach(m -> keys.add(m.getAgent() != null ? "agent:" + m.getAgent().getId() : "user:" + m.getUser().getId()));
            result.put(role.getId(), keys);
        }

        return result;
    }

    /** Who a step can be given to directly: people who may write in the project, and its AI teammates. */
    private Map<String, Object> candidates(Project project)
    {
        List<Map<String, Object>> people = new ArrayList<>();
        List<Map<String, Object>> teammates = new ArrayList<>();
        issueAssigneeService.userCandidates(project).stream().filter(u -> userScope.canWrite(u, project))
                .forEach(u -> people.add(Map.of("key", "user:" + u.getId(), "name", u.getUsername())));
        issueAssigneeService.agentCandidates(project, userScope.currentUser())
                .forEach(a -> teammates.add(Map.of("key", "agent:" + a.getId(), "name", a.getName())));

        return Map.of("people", people, "teammates", teammates);
    }

    /**
     * Steps may name a person or teammate directly ("assignee":"user:5") instead of a role. The
     * engine works with roles, so each such step gets the role that holds exactly this one member -
     * an existing one, or a new one named after them. Returns the steps with roleId filled in.
     */
    private String resolveDirectAssignees(Project project, String stepsJson)
    {
        com.fasterxml.jackson.databind.ObjectMapper json = new com.fasterxml.jackson.databind.ObjectMapper();

        try {
            com.fasterxml.jackson.databind.JsonNode tree = json.readTree(stepsJson);

            if (tree == null || !tree.isArray()) {
                return stepsJson;
            }

            for (com.fasterxml.jackson.databind.JsonNode node : tree) {
                if (!(node instanceof com.fasterxml.jackson.databind.node.ObjectNode step)) {
                    continue;
                }

                com.fasterxml.jackson.databind.JsonNode assignee = step.remove("assignee");

                if (assignee == null || !assignee.isTextual() || assignee.asText().isBlank() || (step.hasNonNull("roleId"))) {
                    continue;
                }

                ProcessRole role = soloRoleFor(project, assignee.asText());

                if (role != null) {
                    step.put("roleId", role.getId());
                }
            }

            return json.writeValueAsString(tree);
        } catch (Exception e) {
            return stepsJson; // unreadable: ProcessService.saveTemplate says so
        }
    }

    private ProcessRole soloRoleFor(Project project, String key)
    {
        if (!issueAssigneeService.isAllowed(project, key, userScope.currentUser())) {
            return null;
        }

        User user = key.startsWith("user:") ? userDAO.getUser(Long.valueOf(key.substring(5))) : null;
        Agent agent = key.startsWith("agent:") ? agentDAO.getAgentForId(Long.valueOf(key.substring(6))) : null;

        if ((user == null && agent == null) || (user != null && !userScope.canWrite(user, project))) {
            return null;
        }

        Map<Long, List<String>> members = membersPerRole(project);
        List<ProcessRole> roles = processService.rolesOf(project);

        for (ProcessRole role : roles) {
            if (members.get(role.getId()).equals(List.of(key))) {
                return role;
            }
        }

        String base = agent != null ? agent.getName() : user.getUsername();
        String name = base;

        for (int n = 2; ; n++) {
            String candidate = name;

            if (roles.stream().noneMatch(r -> r.getName().equalsIgnoreCase(candidate))) {
                break;
            }

            name = base + " (" + n + ")";
        }

        ProcessRole role = new ProcessRole();
        role.setProject(project);

        if (processService.saveRole(role, name, null) != null || processService.addMember(role, user, agent) != null) {
            return null;
        }

        return role;
    }

    private static String editorJson(String fieldsJson, String stepsJson, List<ProcessRole> roles, Map<Long, Long> humans,
                                     Map<Long, List<String>> members, Map<String, Object> candidates)
    {
        com.fasterxml.jackson.databind.ObjectMapper json = new com.fasterxml.jackson.databind.ObjectMapper();
        Map<String, Object> data = new LinkedHashMap<>();

        try {
            data.put("fields", json.readTree(fieldsJson));
        } catch (Exception e) {
            data.put("fields", List.of());
        }

        try {
            data.put("steps", json.readTree(stepsJson));
        } catch (Exception e) {
            data.put("steps", List.of());
        }

        List<Map<String, Object>> roleList = new ArrayList<>();
        roles.forEach(r -> roleList.add(Map.of("id", r.getId(), "name", r.getName(), "humans", humans.getOrDefault(r.getId(), 0L),
                "members", members.getOrDefault(r.getId(), List.of()))));
        data.put("roles", roleList);
        data.putAll(candidates);

        try {
            return json.writeValueAsString(data).replace("<", "\\u003c");
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private void flash(RedirectAttributes redirectAttributes, String error, String success)
    {
        if (error != null) {
            redirectAttributes.addFlashAttribute("resultError", true);
            redirectAttributes.addFlashAttribute("resultMessage", serverTexts.tr(error));
        } else if (success != null) {
            redirectAttributes.addFlashAttribute("resultMessage", serverTexts.tr(success));
        }
    }

    /** Only local paths - the issue page sends people back to itself after a decision. */
    private static String backTo(String back, String fallback)
    {
        return back != null && back.startsWith("/") && !back.startsWith("//") ? back : fallback;
    }
}
