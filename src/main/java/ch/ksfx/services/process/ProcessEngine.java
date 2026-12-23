package ch.ksfx.services.process;

import ch.ksfx.dao.IssueCommentDAO;
import ch.ksfx.model.Agent;
import ch.ksfx.model.Project;
import ch.ksfx.model.issues.Issue;
import ch.ksfx.model.issues.IssueComment;
import ch.ksfx.model.issues.IssuePriority;
import ch.ksfx.model.issues.IssueStatus;
import ch.ksfx.model.issues.IssueTracker;
import ch.ksfx.model.process.*;
import ch.ksfx.model.user.User;
import ch.ksfx.services.agentic.AgentTurnService;
import ch.ksfx.services.issues.IssuePlanningService;
import ch.ksfx.services.issues.IssueSavedEvent;
import ch.ksfx.services.issues.IssueService;
import ch.ksfx.services.process.ProcessService.ProcessField;
import ch.ksfx.services.project.UserScope;
import ch.ksfx.services.systemlogger.SystemLogger;
import io.ebean.DB;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.*;

/**
 * Runs process cases. A case is a small step graph (each step lists the positions it waits for);
 * every step is backed by a normal issue in the template's tracker, so cases show up in Issues and
 * the Planner without extra work. Lifecycle of a step: PENDING -> ACTIVE (all predecessors done) ->
 * DONE. A TASK is done when its issue is closed (by a human or an agent); an APPROVAL is done when
 * enough eligible humans approved it in the current round - closing its issue does not approve
 * it. A rejection sends the case back to an earlier step: that step and everything after it run
 * again (next round). An agent responsible for an active TASK is started automatically through the
 * normal chat queue. Everything that happens is written to the case's append-only protocol.
 */
@Service
public class ProcessEngine
{
    /** Request attribute the agent APIs set to the calling agent's id, so the engine knows who acted. */
    public static final String AGENT_ACTOR_ATTRIBUTE = "ksfx.process.agentId";

    /** Nested engine writes to issues must not be mistaken for user actions (see onIssueSaved). */
    private static final ThreadLocal<Integer> ENGINE_WRITING = ThreadLocal.withInitial(() -> 0);

    private final ProcessService processService;
    private final IssueService issueService;
    private final IssuePlanningService issuePlanningService;
    private final IssueCommentDAO issueCommentDAO;
    private final UserScope userScope;
    private final AgentTurnService agentTurnService;
    private final SystemLogger systemLogger;

    public ProcessEngine(ProcessService processService, IssueService issueService, IssuePlanningService issuePlanningService,
                         IssueCommentDAO issueCommentDAO, UserScope userScope, @Lazy AgentTurnService agentTurnService, SystemLogger systemLogger)
    {
        this.processService = processService;
        this.issueService = issueService;
        this.issuePlanningService = issuePlanningService;
        this.issueCommentDAO = issueCommentDAO;
        this.userScope = userScope;
        this.agentTurnService = agentTurnService;
        this.systemLogger = systemLogger;
    }

    /** Who did something: a human, an agent, or KSFX itself (both null). */
    public record Actor(User user, Agent agent)
    {
        public String name()
        {
            return user != null ? user.getUsername() : agent != null ? agent.getName() : "KSFX";
        }

        public static Actor system()
        {
            return new Actor(null, null);
        }
    }

    public Actor currentActor()
    {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        Object agentId = attributes == null ? null : attributes.getAttribute(AGENT_ACTOR_ATTRIBUTE, RequestAttributes.SCOPE_REQUEST);

        if (agentId instanceof Long id) {
            return new Actor(null, DB.find(Agent.class, id));
        }

        return new Actor(attributes == null ? null : userScope.currentUser(), null);
    }

    // ---- queries ----

    public ProcessCase caseForId(Long id)
    {
        return id == null ? null : DB.find(ProcessCase.class, id);
    }

    public ProcessCaseStep stepForId(Long id)
    {
        return id == null ? null : DB.find(ProcessCaseStep.class, id);
    }

    public List<ProcessCaseStep> stepsOf(ProcessCase processCase)
    {
        return DB.find(ProcessCaseStep.class).where().eq("processCase.id", processCase.getId()).orderBy("position").findList();
    }

    public ProcessCaseStep stepForIssue(Issue issue)
    {
        return issue == null || issue.getId() == null ? null : DB.find(ProcessCaseStep.class).where().eq("issue.id", issue.getId()).findOne();
    }

    public List<ProcessCase> casesOf(Project project, ProcessCaseStatus status)
    {
        var query = DB.find(ProcessCase.class).where().eq("project.id", project.getId());

        if (status != null) {
            query.eq("status", status);
        }

        return query.orderBy("startedAt desc, id desc").findList();
    }

    public List<ProcessEvent> eventsOf(ProcessCase processCase)
    {
        return DB.find(ProcessEvent.class).where().eq("processCase.id", processCase.getId()).orderBy("createdAt, id").findList();
    }

    public List<ProcessApproval> approvalsOf(ProcessCaseStep step)
    {
        return DB.find(ProcessApproval.class).where().eq("caseStep.id", step.getId()).orderBy("createdAt, id").findList();
    }

    /** One field of a case as stored with it (label copied at start, so the case stays readable when its template changes or goes away). */
    public record CaseField(String key, String label, String value) {}

    public List<CaseField> fieldsOf(ProcessCase processCase)
    {
        List<CaseField> fields = new ArrayList<>();

        try {
            if (processCase.getFieldValues() != null) {
                for (com.fasterxml.jackson.databind.JsonNode node : ProcessService.JSON.readTree(processCase.getFieldValues())) {
                    fields.add(new CaseField(node.path("key").asText(), node.path("label").asText(), node.path("value").asText("")));
                }
            }
        } catch (Exception e) {
            // unreadable: show no fields rather than failing the page
        }

        return fields;
    }

    /** key -> value (agent API). */
    public Map<String, String> fieldValuesOf(ProcessCase processCase)
    {
        Map<String, String> values = new LinkedHashMap<>();
        fieldsOf(processCase).forEach(f -> values.put(f.key(), f.value()));
        return values;
    }

    /** Active steps waiting for this user: tasks whose issue is assigned to them, approvals they may still decide. */
    public List<ProcessCaseStep> tasksFor(Project project, User user)
    {
        List<ProcessCaseStep> result = new ArrayList<>();

        if (user == null) {
            return result;
        }

        List<ProcessCaseStep> active = DB.find(ProcessCaseStep.class).where()
                .eq("processCase.project.id", project.getId()).eq("processCase.status", ProcessCaseStatus.RUNNING)
                .eq("status", ProcessStepStatus.ACTIVE).orderBy("activatedAt").findList();

        for (ProcessCaseStep step : active) {
            if (step.getStepType() == ProcessStepType.APPROVAL) {
                if (canDecide(step, user)) {
                    result.add(step);
                }
            } else if (step.getIssue() != null && step.getIssue().getAssigneeUser() != null && step.getIssue().getAssigneeUser().getId().equals(user.getId())) {
                result.add(step);
            }
        }

        return result;
    }

    // ---- start ----

    /** Starts a case. Returns the case, or throws IllegalArgumentException with a user-facing message. */
    public ProcessCase start(ProcessTemplate template, String title, Map<String, String> rawValues, Actor actor)
    {
        List<ProcessTemplateStep> templateSteps = processService.stepsOf(template);
        IssueTracker tracker = template.getTracker();

        if (templateSteps.isEmpty()) {
            throw new IllegalArgumentException("This process has no steps yet.");
        }

        if (tracker == null) {
            throw new IllegalArgumentException("This process has no tracker for its step issues - edit the process first.");
        }

        if (title == null || title.isBlank()) {
            throw new IllegalArgumentException("A case needs a title.");
        }

        Map<String, String> values = new LinkedHashMap<>();
        List<Map<String, String>> stored = new ArrayList<>();

        for (ProcessField field : processService.fieldsOf(template)) {
            String value = rawValues == null ? null : rawValues.get(field.key);

            if (value == null && rawValues != null) {
                value = rawValues.get(field.label); // agents may send labels instead of keys
            }

            value = value == null ? "" : value.trim();

            if (value.isEmpty()) {
                if (field.required) {
                    throw new IllegalArgumentException("\"" + field.label + "\" is required.");
                }
                continue;
            }

            if ("number".equals(field.type)) {
                try {
                    new java.math.BigDecimal(value.replace("'", "").replace(" ", ""));
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException("\"" + field.label + "\" must be a number.");
                }
            }

            if ("date".equals(field.type)) {
                try {
                    LocalDate.parse(value);
                } catch (DateTimeParseException e) {
                    throw new IllegalArgumentException("\"" + field.label + "\" must be a date (YYYY-MM-DD).");
                }
            }

            values.put(field.key, value);
        }

        for (ProcessField field : processService.fieldsOf(template)) {
            stored.add(Map.of("key", field.key, "label", field.label, "value", values.getOrDefault(field.key, "")));
        }

        ProcessCase processCase = new ProcessCase();
        processCase.setProject(template.getProject());
        processCase.setTemplate(template);
        processCase.setTemplateName(template.getName());
        processCase.setTracker(tracker);
        processCase.setTitle(ProcessService.limit(title.trim()));
        processCase.setStatus(ProcessCaseStatus.RUNNING);
        processCase.setStartedByUser(actor.user());
        processCase.setStartedByAgent(actor.agent());
        processCase.setStartedAt(new Date());

        try {
            processCase.setFieldValues(ProcessService.JSON.writeValueAsString(stored));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }

        DB.save(processCase);

        // copy the steps; consecutive "parallel" steps form one stage, a stage waits for the whole previous stage
        List<ProcessCaseStep> steps = new ArrayList<>();
        List<List<ProcessCaseStep>> stages = new ArrayList<>();
        Map<Integer, Integer> durations = new HashMap<>();

        for (ProcessTemplateStep templateStep : templateSteps) {
            if (!templateStep.getParallel() || stages.isEmpty()) {
                stages.add(new ArrayList<>());
            }

            ProcessCaseStep step = new ProcessCaseStep();
            step.setProcessCase(processCase);
            step.setPosition(templateStep.getPosition());
            step.setName(templateStep.getName());
            step.setStepType(templateStep.getStepType());
            step.setRole(templateStep.getRole());
            step.setRoleName(templateStep.getRole() == null ? null : templateStep.getRole().getName());
            step.setApprovalsRequired(templateStep.getApprovalsRequired());
            step.setFourEyes(templateStep.getFourEyes());
            step.setRejectToPosition(templateStep.getRejectToPosition());
            step.setAgentsMayApprove(templateStep.getAgentsMayApprove());
            step.setInstructions(templateStep.getInstructions());
            step.setStatus(ProcessStepStatus.PENDING);
            step.setRound(0);

            if (stages.size() > 1) {
                StringJoiner predecessors = new StringJoiner(",");
                stages.get(stages.size() - 2).forEach(p -> predecessors.add(String.valueOf(p.getPosition())));
                step.setPredecessors(predecessors.toString());
            }

            stages.get(stages.size() - 1).add(step);
            steps.add(step);
            durations.put(step.getPosition(), Math.max(1, templateStep.getDurationDays()));
        }

        // planned dates: a stage starts the day after the previous stage's longest step ends
        LocalDate stageStart = LocalDate.now(ZoneId.systemDefault());
        Map<Integer, LocalDate[]> dates = new HashMap<>();

        for (List<ProcessCaseStep> stage : stages) {
            LocalDate stageEnd = stageStart;

            for (ProcessCaseStep step : stage) {
                LocalDate end = stageStart.plusDays(durations.get(step.getPosition()) - 1);
                dates.put(step.getPosition(), new LocalDate[]{stageStart, end});
                stageEnd = end.isAfter(stageEnd) ? end : stageEnd;
            }

            stageStart = stageEnd.plusDays(1);
        }

        engineWrite(() -> {
            Map<Integer, Issue> issues = new HashMap<>();

            for (ProcessCaseStep step : steps) {
                Issue issue = new Issue();
                issue.setIssueTracker(tracker);
                issue.setTitle(ProcessService.limit(step.getName() + " - " + processCase.getTitle()));
                issue.setStatus(IssueStatus.OPEN);
                issue.setPriority(IssuePriority.MEDIUM);
                issue.setCreatedAt(new Date());
                issue.setCreatedByUser(actor.user());
                issue.setCreatedByAgent(actor.agent());
                LocalDate[] span = dates.get(step.getPosition());
                issue.setStartDate(span[0]);
                issue.setDueDate(span[1]);
                issue.setEstimateDays(durations.get(step.getPosition()));
                assign(issue, step);
                issue.setDescription(describe(processCase, step, steps, values, template));
                issueService.saveNewIssue(issue);
                step.setIssue(issue);
                DB.save(step);
                issues.put(step.getPosition(), issue);
            }

            for (ProcessCaseStep step : steps) {
                for (Integer predecessor : predecessorsOf(step)) {
                    issuePlanningService.addDependency(issues.get(step.getPosition()), issues.get(predecessor));
                }
            }
        });

        log(processCase, null, actor, "STARTED", "Case started (" + steps.size() + " steps).");
        advance(processCase);

        return processCase;
    }

    // ---- moving on ----

    /** Activates every pending step whose predecessors are all done; completes the case when nothing is left. */
    private void advance(ProcessCase processCase)
    {
        if (processCase.getStatus() != ProcessCaseStatus.RUNNING) {
            return;
        }

        for (int guard = 0; guard < 1000; guard++) {
            List<ProcessCaseStep> steps = stepsOf(processCase);
            Map<Integer, ProcessCaseStep> byPosition = new HashMap<>();
            steps.forEach(s -> byPosition.put(s.getPosition(), s));
            ProcessCaseStep ready = null;

            for (ProcessCaseStep step : steps) {
                if (step.getStatus() == ProcessStepStatus.PENDING
                        && predecessorsOf(step).stream().allMatch(p -> byPosition.get(p) == null || byPosition.get(p).getStatus() == ProcessStepStatus.DONE)) {
                    ready = step;
                    break;
                }
            }

            if (ready == null) {
                if (steps.stream().allMatch(s -> s.getStatus() == ProcessStepStatus.DONE)) {
                    processCase.setStatus(ProcessCaseStatus.COMPLETED);
                    processCase.setCompletedAt(new Date());
                    DB.save(processCase);
                    log(processCase, null, Actor.system(), "COMPLETED", "Case completed.");
                }
                return;
            }

            activate(ready); // may complete the step at once (issue already closed) - loop again
        }
    }

    private void activate(ProcessCaseStep step)
    {
        ProcessCase processCase = step.getProcessCase();
        step.setStatus(ProcessStepStatus.ACTIVE);
        step.setRound(step.getRound() + 1);
        step.setActivatedAt(new Date());
        step.setCompletedAt(null);
        step.setCompletedByUser(null);
        step.setCompletedByAgent(null);
        DB.save(step);

        Issue issue = step.getIssue();

        if (step.getStepType() == ProcessStepType.TASK) {
            if (issue != null && issue.getStatus() == IssueStatus.CLOSED) {
                log(processCase, step, Actor.system(), "STEP_ACTIVE", "Step " + step.getPosition() + " \"" + step.getName() + "\" was already closed.");
                complete(step, Actor.system());
                return;
            }

            if (issue != null) {
                engineWrite(() -> {
                    assign(issue, step);
                    issueService.touchAndSave(issue);
                });
            }

            String who = issue == null ? "nobody (issue deleted)" : step.getRole() == null && issue.getAssigneeUser() == null && issue.getAssigneeAgent() == null
                    ? "nobody (no role - anyone in the project can do it)" : responsibleName(issue);
            log(processCase, step, Actor.system(), "STEP_ACTIVE", "Step " + step.getPosition() + " \"" + step.getName() + "\" is now due - responsible: " + who + ".");

            if (issue != null && issue.getAssigneeAgent() != null) {
                startAgent(step, issue.getAssigneeAgent());
            }
        } else {
            if (issue != null) {
                engineWrite(() -> {
                    issue.setStatus(IssueStatus.OPEN);
                    assign(issue, step);
                    issueService.touchAndSave(issue);
                });
            }

            List<Actor> approvers = eligibleApprovers(step);
            log(processCase, step, Actor.system(), "APPROVAL_REQUESTED", "Approval \"" + step.getName() + "\" requested from "
                    + (approvers.isEmpty() ? "NOBODY - role \"" + nameOfRole(step) + "\" has no available member who may approve" : names(approvers))
                    + ("ALL".equals(step.getApprovalsRequired()) ? " (all of them must approve)." : "."));

            if (issue != null && issue.getAssigneeAgent() != null) {
                startAgent(step, issue.getAssigneeAgent());
            }
        }
    }

    private void complete(ProcessCaseStep step, Actor actor)
    {
        step.setStatus(ProcessStepStatus.DONE);
        step.setCompletedAt(new Date());
        step.setCompletedByUser(actor.user());
        step.setCompletedByAgent(actor.agent());
        DB.save(step);
        log(step.getProcessCase(), step, actor, "STEP_DONE", "Step " + step.getPosition() + " \"" + step.getName() + "\" done.");
        advance(step.getProcessCase());
    }

    /** "Mark done" on the case page, for tasks whose issue is gone or that someone wants to finish from there. */
    public String completeTask(ProcessCaseStep step, Actor actor)
    {
        if (step.getProcessCase().getStatus() != ProcessCaseStatus.RUNNING || step.getStatus() != ProcessStepStatus.ACTIVE || step.getStepType() != ProcessStepType.TASK) {
            return "This step is not an open task.";
        }

        Issue issue = step.getIssue();

        if (issue != null && issue.getStatus() != IssueStatus.CLOSED) {
            engineWrite(() -> {
                issue.setStatus(IssueStatus.CLOSED);
                issueService.touchAndSave(issue);
            });
        }

        complete(step, actor);

        return null;
    }

    // ---- approvals ----

    /**
     * Who may approve this step now: the available (not absent) members of its role who may write
     * in the project - humans always, agents only where the step allows agents to approve - minus
     * four-eyes exclusions. In role order, so the first one is the one the issue is assigned to.
     */
    public List<Actor> eligibleApprovers(ProcessCaseStep step)
    {
        List<Actor> result = new ArrayList<>();

        if (step.getRole() == null) {
            return result;
        }

        Project project = step.getProcessCase().getProject();
        Set<String> excluded = step.getFourEyes() ? fourEyesExcluded(step.getProcessCase()) : Set.of();

        for (ProcessRoleMember member : processService.membersOf(step.getRole())) {
            if (member.getAbsent()) {
                continue;
            }

            if (member.getUser() != null && userScope.canWrite(member.getUser(), project) && !excluded.contains("user:" + member.getUser().getId())) {
                result.add(new Actor(member.getUser(), null));
            } else if (member.getAgent() != null && step.getAgentsMayApprove() && agentAvailable(member.getAgent(), project)
                    && !excluded.contains("agent:" + member.getAgent().getId())) {
                result.add(new Actor(null, member.getAgent()));
            }
        }

        return result;
    }

    /** Four eyes: whoever (human or agent) started the case or did one of its tasks may not approve it. */
    private Set<String> fourEyesExcluded(ProcessCase processCase)
    {
        Set<String> keys = new HashSet<>();

        if (processCase.getStartedByUser() != null) keys.add("user:" + processCase.getStartedByUser().getId());
        if (processCase.getStartedByAgent() != null) keys.add("agent:" + processCase.getStartedByAgent().getId());

        for (ProcessCaseStep step : stepsOf(processCase)) {
            if (step.getStepType() == ProcessStepType.TASK && step.getStatus() == ProcessStepStatus.DONE) {
                if (step.getCompletedByUser() != null) keys.add("user:" + step.getCompletedByUser().getId());
                if (step.getCompletedByAgent() != null) keys.add("agent:" + step.getCompletedByAgent().getId());
            }
        }

        return keys;
    }

    private static String keyOf(Actor actor)
    {
        return actor.user() != null ? "user:" + actor.user().getId() : actor.agent() != null ? "agent:" + actor.agent().getId() : "system";
    }

    private static String keyOf(ProcessApproval approval)
    {
        return approval.getUser() != null ? "user:" + approval.getUser().getId() : approval.getAgent() != null ? "agent:" + approval.getAgent().getId() : "?";
    }

    private static boolean agentAvailable(Agent agent, Project project)
    {
        return agent.getEnabled() && ch.ksfx.services.project.AgentScope.canAccess(agent, project);
    }

    public boolean canDecide(ProcessCaseStep step, User user)
    {
        return user != null && canDecide(step, new Actor(user, null));
    }

    public boolean canDecide(ProcessCaseStep step, Actor actor)
    {
        if ((actor.user() == null && actor.agent() == null) || step.getStatus() != ProcessStepStatus.ACTIVE || step.getStepType() != ProcessStepType.APPROVAL
                || step.getProcessCase().getStatus() != ProcessCaseStatus.RUNNING) {
            return false;
        }

        String key = keyOf(actor);

        if (eligibleApprovers(step).stream().noneMatch(a -> keyOf(a).equals(key))) {
            return false;
        }

        return approvalsOf(step).stream().noneMatch(a -> a.getRound() == step.getRound() && keyOf(a).equals(key));
    }

    /** Why may this actor not decide? null = they may (or there is nothing helpful to say). */
    public String whyNotDecide(ProcessCaseStep step, User user)
    {
        return user == null ? null : whyNotDecide(step, new Actor(user, null));
    }

    public String whyNotDecide(ProcessCaseStep step, Actor actor)
    {
        if (canDecide(step, actor) || step.getRole() == null || step.getStatus() != ProcessStepStatus.ACTIVE) {
            return null;
        }

        String key = keyOf(actor);
        boolean member = processService.membersOf(step.getRole()).stream()
                .anyMatch(m -> (m.getUser() != null && ("user:" + m.getUser().getId()).equals(key)) || (m.getAgent() != null && ("agent:" + m.getAgent().getId()).equals(key)));

        if (!member) {
            return null;
        }

        if (actor.agent() != null && !step.getAgentsMayApprove()) {
            return "Agents may not approve this step - a human of the role has to decide.";
        }

        if (step.getFourEyes() && fourEyesExcluded(step.getProcessCase()).contains(key)) {
            return "Four-eyes principle: you started this case or did one of its tasks, so someone else has to approve.";
        }

        return null;
    }

    public String decide(ProcessCaseStep step, Actor actor, boolean approve, String comment)
    {
        if (!canDecide(step, actor)) {
            String why = whyNotDecide(step, actor);
            return why != null ? why : "You cannot decide on this step.";
        }

        if (!approve && (comment == null || comment.isBlank())) {
            return "Please give a reason for the rejection.";
        }

        ProcessApproval approval = new ProcessApproval();
        approval.setCaseStep(step);
        approval.setRound(step.getRound());
        approval.setUser(actor.user());
        approval.setAgent(actor.agent());
        approval.setUserName(actor.agent() != null ? actor.agent().getName() + " (agent)" : actor.name());
        approval.setDecision(approve ? "APPROVED" : "REJECTED");
        approval.setComment(comment == null || comment.isBlank() ? null : comment.trim());
        approval.setCreatedAt(new Date());
        DB.save(approval);

        String text = (approve ? "Approved" : "Rejected") + (approval.getComment() == null ? "" : ": " + approval.getComment());
        comment(step.getIssue(), actor, "**" + text + "**");
        log(step.getProcessCase(), step, actor, approve ? "APPROVED" : "REJECTED", "\"" + step.getName() + "\" " + text);

        if (!approve) {
            sendBack(step, actor);
            return null;
        }

        Set<String> approvedBy = new HashSet<>();
        approvalsOf(step).stream().filter(a -> a.getRound() == step.getRound() && "APPROVED".equals(a.getDecision())).forEach(a -> approvedBy.add(keyOf(a)));
        boolean enough = !"ALL".equals(step.getApprovalsRequired()) || eligibleApprovers(step).stream().allMatch(a -> approvedBy.contains(keyOf(a)));

        if (enough) {
            Issue issue = step.getIssue();

            if (issue != null) {
                engineWrite(() -> {
                    issue.setStatus(IssueStatus.CLOSED);
                    issueService.touchAndSave(issue);
                });
            }

            complete(step, actor);
        }

        return null;
    }

    /** A rejection: back to the configured earlier step (default: the closest earlier task); it and everything after it run again. */
    private void sendBack(ProcessCaseStep rejected, Actor actor)
    {
        ProcessCase processCase = rejected.getProcessCase();
        List<ProcessCaseStep> steps = stepsOf(processCase);
        Map<Integer, ProcessCaseStep> byPosition = new HashMap<>();
        steps.forEach(s -> byPosition.put(s.getPosition(), s));

        Set<Integer> ancestors = ancestorsOf(rejected, byPosition);
        Integer target = rejected.getRejectToPosition();

        if (target == null || !ancestors.contains(target)) {
            target = ancestors.stream().filter(p -> byPosition.get(p).getStepType() == ProcessStepType.TASK).max(Integer::compare)
                    .orElse(ancestors.stream().max(Integer::compare).orElse(null));
        }

        if (target == null) {
            // nothing to go back to: the approval itself runs again (new round)
            rejected.setStatus(ProcessStepStatus.PENDING);
            DB.save(rejected);
            log(processCase, rejected, actor, "SENT_BACK", "No earlier step - \"" + rejected.getName() + "\" is requested again.");
            advance(processCase);
            return;
        }

        // the target and everything that (transitively) waits for it
        Set<Integer> reset = new TreeSet<>();
        reset.add(target);
        boolean grown = true;

        while (grown) {
            grown = false;

            for (ProcessCaseStep step : steps) {
                if (!reset.contains(step.getPosition()) && predecessorsOf(step).stream().anyMatch(reset::contains)) {
                    reset.add(step.getPosition());
                    grown = true;
                }
            }
        }

        ProcessCaseStep targetStep = byPosition.get(target);

        for (Integer position : reset) {
            ProcessCaseStep step = byPosition.get(position);
            step.setStatus(ProcessStepStatus.PENDING);
            DB.save(step);
            Issue issue = step.getIssue();

            if (issue != null && issue.getStatus() == IssueStatus.CLOSED) {
                engineWrite(() -> {
                    issue.setStatus(IssueStatus.OPEN);
                    issueService.touchAndSave(issue);
                });
            }
        }

        if (targetStep.getIssue() != null) {
            comment(targetStep.getIssue(), actor, "**Sent back** after the rejection of \"" + rejected.getName() + "\" - please rework this step and close the issue again.");
        }

        log(processCase, rejected, actor, "SENT_BACK", "Back to step " + target + " \"" + targetStep.getName() + "\".");
        advance(processCase);
    }

    private Set<Integer> ancestorsOf(ProcessCaseStep step, Map<Integer, ProcessCaseStep> byPosition)
    {
        Set<Integer> ancestors = new HashSet<>();
        Deque<Integer> queue = new ArrayDeque<>(predecessorsOf(step));

        while (!queue.isEmpty()) {
            Integer position = queue.poll();

            if (ancestors.add(position) && byPosition.containsKey(position)) {
                queue.addAll(predecessorsOf(byPosition.get(position)));
            }
        }

        ancestors.retainAll(byPosition.keySet());

        return ancestors;
    }

    // ---- cancel ----

    public void cancel(ProcessCase processCase, Actor actor, String reason)
    {
        if (processCase.getStatus() != ProcessCaseStatus.RUNNING) {
            return;
        }

        for (ProcessCaseStep step : stepsOf(processCase)) {
            if (step.getStatus() == ProcessStepStatus.DONE) {
                continue;
            }

            step.setStatus(ProcessStepStatus.CANCELLED);
            DB.save(step);
            Issue issue = step.getIssue();

            if (issue != null && issue.getStatus() != IssueStatus.CLOSED) {
                engineWrite(() -> {
                    issue.setStatus(IssueStatus.CLOSED);
                    issueService.touchAndSave(issue);
                });
                comment(issue, actor, "**Case cancelled**" + (reason == null || reason.isBlank() ? "" : ": " + reason.trim()));
            }
        }

        processCase.setStatus(ProcessCaseStatus.CANCELLED);
        processCase.setCompletedAt(new Date());
        DB.save(processCase);
        log(processCase, null, actor, "CANCELLED", "Case cancelled" + (reason == null || reason.isBlank() ? "." : ": " + reason.trim()));
    }

    // ---- issue changes made by people and agents ----

    @EventListener
    public void onIssueSaved(IssueSavedEvent event)
    {
        if (ENGINE_WRITING.get() > 0) {
            return;
        }

        Issue issue = event.issue();
        ProcessCaseStep step = stepForIssue(issue);

        if (step == null || step.getProcessCase().getStatus() != ProcessCaseStatus.RUNNING) {
            return;
        }

        Actor actor = currentActor();

        if (step.getStepType() == ProcessStepType.APPROVAL) {
            if (issue.getStatus() == IssueStatus.CLOSED && step.getStatus() != ProcessStepStatus.DONE) {
                engineWrite(() -> {
                    issue.setStatus(IssueStatus.OPEN);
                    issueService.touchAndSave(issue);
                });
                log(step.getProcessCase(), step, actor, "NOTE", "Closing the approval issue does not approve it - it was reopened. Approve or reject on the case page.");
            }
            return;
        }

        if (issue.getStatus() == IssueStatus.CLOSED && step.getStatus() == ProcessStepStatus.ACTIVE) {
            complete(step, actor);
        } else if (issue.getStatus() != IssueStatus.CLOSED && step.getStatus() == ProcessStepStatus.DONE) {
            log(step.getProcessCase(), step, actor, "NOTE", "The issue of the finished step \"" + step.getName() + "\" was reopened - the case does not go back for that (a rejection does).");
        }
    }

    // ---- helpers ----

    private void startAgent(ProcessCaseStep step, Agent agent)
    {
        ProcessCase processCase = step.getProcessCase();
        Issue issue = step.getIssue();
        String prompt = step.getStepType() == ProcessStepType.APPROVAL
                ? "[Prozess-Freigabe] Du sollst die Freigabe " + step.getPosition() + " \"" + step.getName() + "\" im Vorgang \"" + processCase.getTitle()
                + "\" (Prozess \"" + processCase.getTemplateName() + "\") entscheiden. Lies den Vorgang (GET /agentic/api/processes/case/" + processCase.getId()
                + ") und das Issue #" + issue.getNumber() + " im Tracker " + issue.getIssueTracker().getId() + " mit Anleitung, Feldern und den Ergebnissen der "
                + "vorherigen Schritte. Entscheide dann mit POST /agentic/api/processes/case/" + processCase.getId() + "/step/" + step.getId() + "/decide, "
                + "JSON-Body {\"decision\":\"approve\"} oder {\"decision\":\"reject\",\"comment\":\"Begründung\"} (eine Ablehnung braucht eine Begründung und "
                + "schickt den Vorgang zurück). Bist du unsicher, lehne nicht ab, sondern schreib einen Kommentar ans Issue - dann entscheidet ein Mensch der Rolle."
                : "[Prozess-Schritt] Du bist zuständig für Schritt " + step.getPosition() + " \"" + step.getName() + "\" im Vorgang \""
                + processCase.getTitle() + "\" (Prozess \"" + processCase.getTemplateName() + "\"). Das Issue dazu ist #" + issue.getNumber()
                + " im Tracker " + issue.getIssueTracker().getId() + " (\"" + issue.getIssueTracker().getName() + "\") - lies es über die Issue-API "
                + "(GET /agentic/api/issues/" + issue.getIssueTracker().getId() + "/issue/" + issue.getNumber() + "); dort stehen Anleitung, Vorgangsfelder "
                + "und die Issues der vorherigen Schritte (deren Kommentare enthalten die bisherigen Ergebnisse). Erledige den Schritt, dokumentiere das "
                + "Ergebnis als Kommentar am Issue und setze es dann auf CLOSED - damit geht der Vorgang automatisch weiter. Kannst du den Schritt nicht "
                + "erledigen, schreib einen Kommentar mit dem Grund und lass das Issue offen.";

        try {
            AgentTurnService.TurnStart result = agentTurnService.runTurn(agent.getId(), prompt, null, false, null);

            if ("error".equals(result.status)) {
                log(processCase, step, Actor.system(), "AGENT_FAILED", "Agent " + agent.getName() + " could not be started: " + result.error);
            } else {
                log(processCase, step, Actor.system(), "AGENT_STARTED", "Agent " + agent.getName() + ("queued".equals(result.status) ? " is busy - the step is queued for it." : " was started."));
            }
        } catch (Exception e) {
            systemLogger.logMessage("PROCESS", "Starting agent " + agent.getId() + " for case step " + step.getId() + " failed", e);
            log(processCase, step, Actor.system(), "AGENT_FAILED", "Agent " + agent.getName() + " could not be started: " + e.getMessage());
        }
    }

    /**
     * Sets the issue's assignee to whoever holds the step's role now: a task goes to the first
     * available member (humans only if they may write in the project, agents if they can work in
     * it), an approval to the first eligible approver.
     */
    private void assign(Issue issue, ProcessCaseStep step)
    {
        issue.setAssigneeUser(null);
        issue.setAssigneeAgent(null);

        if (step.getStepType() == ProcessStepType.APPROVAL) {
            List<Actor> approvers = eligibleApprovers(step);

            if (!approvers.isEmpty()) {
                issue.setAssigneeUser(approvers.get(0).user());
                issue.setAssigneeAgent(approvers.get(0).agent());
            }
            return;
        }

        if (step.getRole() == null) {
            return;
        }

        Project project = step.getProcessCase().getProject();

        for (ProcessRoleMember member : processService.membersOf(step.getRole())) {
            if (member.getAbsent()) {
                continue;
            }

            if ((member.getUser() != null && userScope.canWrite(member.getUser(), project)) || (member.getAgent() != null && agentAvailable(member.getAgent(), project))) {
                issue.setAssigneeUser(member.getUser());
                issue.setAssigneeAgent(member.getAgent());
                return;
            }
        }
    }

    private String describe(ProcessCase processCase, ProcessCaseStep step, List<ProcessCaseStep> steps, Map<String, String> values, ProcessTemplate template)
    {
        StringBuilder text = new StringBuilder();
        text.append("**Step ").append(step.getPosition()).append(" of ").append(steps.size()).append("** in the case [")
                .append(processCase.getTitle().replace("]", "\\]")).append("](/processes/case/").append(processCase.getId()).append(") - process *")
                .append(processCase.getTemplateName()).append("*\n\n");
        text.append(step.getStepType() == ProcessStepType.APPROVAL ? "This is an **approval**: approve or reject it on the case page (closing this issue does not approve it)."
                : "When this step is done, close this issue - the case then moves on.").append("\n\n");

        if (step.getRoleName() != null) {
            text.append("Responsible role: **").append(step.getRoleName()).append("**\n\n");
        }

        if (step.getInstructions() != null) {
            text.append("### Instructions\n\n").append(step.getInstructions()).append("\n\n");
        }

        List<ProcessField> fields = processService.fieldsOf(template);

        if (!fields.isEmpty()) {
            text.append("### Case fields\n\n| Field | Value |\n|---|---|\n");

            for (ProcessField field : fields) {
                text.append("| ").append(field.label.replace("|", "\\|")).append(" | ").append(values.getOrDefault(field.key, "").replace("|", "\\|").replace("\n", " ")).append(" |\n");
            }

            text.append("\n");
        }

        return text.toString();
    }

    static List<Integer> predecessorsOf(ProcessCaseStep step)
    {
        List<Integer> result = new ArrayList<>();

        if (step.getPredecessors() != null) {
            for (String part : step.getPredecessors().split(",")) {
                if (!part.isBlank()) {
                    result.add(Integer.valueOf(part.trim()));
                }
            }
        }

        return result;
    }

    private void comment(Issue issue, Actor actor, String content)
    {
        if (issue == null) {
            return;
        }

        IssueComment comment = new IssueComment();
        comment.setIssue(issue);
        comment.setContent(content);
        comment.setCreatedByUser(actor.user());
        comment.setCreatedByAgent(actor.agent());
        comment.setCreatedAt(new Date());
        issueCommentDAO.saveIssueComment(comment);
    }

    private void log(ProcessCase processCase, ProcessCaseStep step, Actor actor, String type, String message)
    {
        ProcessEvent event = new ProcessEvent();
        event.setProcessCase(processCase);
        event.setCaseStepId(step == null ? null : step.getId());
        event.setActorName(actor.name());
        event.setActorIsAgent(actor.agent() != null);
        event.setEventType(type);
        event.setMessage(message);
        event.setCreatedAt(new Date());
        DB.save(event);
    }

    private void engineWrite(Runnable work)
    {
        ENGINE_WRITING.set(ENGINE_WRITING.get() + 1);

        try {
            work.run();
        } finally {
            ENGINE_WRITING.set(ENGINE_WRITING.get() - 1);
        }
    }

    private static String responsibleName(Issue issue)
    {
        return issue.getAssigneeAgent() != null ? issue.getAssigneeAgent().getName() + " (agent)"
                : issue.getAssigneeUser() != null ? issue.getAssigneeUser().getUsername() : "nobody (role has no available member)";
    }

    private static String nameOfRole(ProcessCaseStep step)
    {
        return step.getRole() != null ? step.getRole().getName() : step.getRoleName() == null ? "?" : step.getRoleName();
    }

    private static String names(List<Actor> actors)
    {
        StringJoiner joiner = new StringJoiner(", ");
        actors.forEach(a -> joiner.add(a.agent() != null ? a.agent().getName() + " (agent)" : a.name()));
        return joiner.toString();
    }
}
