package ch.ksfx.controller.planner;

import ch.ksfx.model.Agent;
import ch.ksfx.model.Project;
import ch.ksfx.model.issues.*;
import ch.ksfx.model.planner.PlannerPlan;
import ch.ksfx.model.user.User;
import ch.ksfx.services.issues.IssueAssigneeService;
import ch.ksfx.services.issues.IssuePlanningService;
import ch.ksfx.services.issues.IssueService;
import ch.ksfx.services.planner.PlanSettings;
import ch.ksfx.services.planner.PlannerService;
import ch.ksfx.services.project.ProjectContextService;
import ch.ksfx.services.project.UserScope;
import io.ebean.DB;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.time.LocalDate;
import java.util.*;

/**
 * Planner (KSFX issue #23, step 2): any number of saved plans per project, each a Gantt view of the
 * project's issues with its own filters, row grouping and time scale. Plan id 0 is the unsaved
 * default view a reader gets in a project nobody has created a plan for yet. Moving a bar changes
 * the issue's own dates (same validation as the issue form), so all plans stay in sync.
 */
@Controller
@RequestMapping("/planner")
public class PlannerController
{
    private final PlannerService plannerService;
    private final IssuePlanningService issuePlanningService;
    private final IssueService issueService;
    private final IssueAssigneeService issueAssigneeService;
    private final ProjectContextService projectContextService;
    private final UserScope userScope;

    public PlannerController(PlannerService plannerService, IssuePlanningService issuePlanningService, IssueService issueService,
                             IssueAssigneeService issueAssigneeService, ProjectContextService projectContextService, UserScope userScope)
    {
        this.plannerService = plannerService;
        this.issuePlanningService = issuePlanningService;
        this.issueService = issueService;
        this.issueAssigneeService = issueAssigneeService;
        this.projectContextService = projectContextService;
        this.userScope = userScope;
    }

    /** Session attribute prefix (+ project id): the plan last opened in that project, where /planner/ leads back to. */
    private static final String LAST_PLAN_ATTRIBUTE = "plannerLastPlan:";

    @GetMapping({"", "/"})
    public String root(jakarta.servlet.http.HttpSession session)
    {
        Project project = projectContextService.current();

        if (project == null) {
            return "redirect:/dashboard/";
        }

        userScope.requireRead(project);
        List<PlannerPlan> plans = plannerService.plansOf(project);

        if (plans.isEmpty() && projectContextService.canWrite()) {
            plans = List.of(plannerService.createPlan(project, PlannerService.STARTER_PLAN_NAME, new PlanSettings(), username()));
        }

        Object last = session.getAttribute(LAST_PLAN_ATTRIBUTE + project.getId());

        for (PlannerPlan plan : plans) {
            if (plan.getId().equals(last)) {
                return "redirect:/planner/" + plan.getId();
            }
        }

        return "redirect:/planner/" + (plans.isEmpty() ? 0 : plans.get(0).getId());
    }

    @GetMapping("/{planId}")
    public String view(@PathVariable Long planId, Model model, jakarta.servlet.http.HttpSession session)
    {
        PlannerPlan plan = requirePlan(planId);
        Project project = plan.getProject();

        if (plan.getId() != null) {
            session.setAttribute(LAST_PLAN_ATTRIBUTE + project.getId(), plan.getId());
        }

        PlanSettings settings = plannerService.settingsOf(plan);

        model.addAttribute("plan", plan);
        model.addAttribute("plans", plannerService.plansOf(project));
        model.addAttribute("settings", settings);
        model.addAttribute("trackers", plannerService.trackersOf(project));
        model.addAttribute("labelNames", labelNames(project));
        model.addAttribute("assigneeOptions", assigneeOptions(project));
        model.addAttribute("statuses", IssueStatus.values());

        return "planner/planner";
    }

    @GetMapping("/{planId}/data")
    @ResponseBody
    public Map<String, Object> data(@PathVariable Long planId)
    {
        PlannerPlan plan = requirePlan(planId);
        Project project = plan.getProject();
        PlanSettings settings = plannerService.settingsOf(plan);
        List<Issue> issues = plannerService.filter(plannerService.issuesOf(project), settings);
        Set<Long> shown = new HashSet<>();
        List<Map<String, Object>> issueDtos = new ArrayList<>();

        for (Issue issue : issues) {
            shown.add(issue.getId());
            issueDtos.add(toDto(issue));
        }

        List<Map<String, Object>> dependencies = new ArrayList<>();

        for (IssueDependency dependency : plannerService.dependenciesOf(project)) {
            if (shown.contains(dependency.getPredecessor().getId()) && shown.contains(dependency.getSuccessor().getId())) {
                dependencies.add(Map.of("from", dependency.getPredecessor().getId(), "to", dependency.getSuccessor().getId()));
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("planId", plan.getId() == null ? 0 : plan.getId());
        result.put("grouping", settings.grouping);
        result.put("scale", settings.scale);
        result.put("today", LocalDate.now().toString());
        result.put("canWrite", projectContextService.canWrite());
        result.put("issues", issueDtos);
        result.put("dependencies", dependencies);

        return result;
    }

    @PostMapping("/create")
    public String create(@RequestParam(required = false) String name, RedirectAttributes redirectAttributes)
    {
        Project project = projectContextService.current();

        if (project == null) {
            return "redirect:/dashboard/";
        }

        userScope.requireWrite(project);

        if (name == null || name.isBlank()) {
            redirectAttributes.addFlashAttribute("resultError", true);
            redirectAttributes.addFlashAttribute("resultMessage", "A plan needs a name.");
            return "redirect:/planner/";
        }

        PlannerPlan plan = plannerService.createPlan(project, limit(name.trim()), new PlanSettings(), username());

        return "redirect:/planner/" + plan.getId();
    }

    @PostMapping("/{planId}/save")
    public String save(@PathVariable Long planId,
                       @RequestParam(required = false) String name,
                       @RequestParam(required = false) List<Long> trackerIds,
                       @RequestParam(required = false) List<String> labels,
                       @RequestParam(required = false) List<String> assignees,
                       @RequestParam(required = false) List<String> statuses,
                       @RequestParam(required = false) String grouping,
                       @RequestParam(required = false) String scale,
                       RedirectAttributes redirectAttributes)
    {
        PlannerPlan plan = requireSavedPlan(planId);

        if (name != null && name.isBlank()) {
            redirectAttributes.addFlashAttribute("resultError", true);
            redirectAttributes.addFlashAttribute("resultMessage", "A plan needs a name.");
            return "redirect:/planner/" + planId;
        }

        PlanSettings settings = new PlanSettings();
        settings.trackerIds = trackerIds == null ? new ArrayList<>() : new ArrayList<>(trackerIds);
        settings.labels = labels == null ? new ArrayList<>() : new ArrayList<>(labels);
        settings.assignees = assignees == null ? new ArrayList<>() : new ArrayList<>(assignees);
        settings.statuses = statuses == null ? new ArrayList<>() : new ArrayList<>(statuses);
        settings.grouping = grouping;
        settings.scale = scale;
        plannerService.savePlan(plan, name == null ? null : limit(name.trim()), settings);

        return "redirect:/planner/" + planId;
    }

    /** The toolbar's day/week/month switch remembers the choice in the plan (writers only; readers just switch the view). */
    @PostMapping("/{planId}/scale")
    @ResponseBody
    public Map<String, Object> scale(@PathVariable Long planId, @RequestParam String scale)
    {
        PlannerPlan plan = requireSavedPlan(planId);
        PlanSettings settings = plannerService.settingsOf(plan);
        settings.scale = scale;
        plannerService.savePlan(plan, null, settings);

        return Map.of("scale", plannerService.settingsOf(plan).scale);
    }

    @PostMapping("/{planId}/delete")
    public String delete(@PathVariable Long planId)
    {
        plannerService.deletePlan(requireSavedPlan(planId));

        return "redirect:/planner/";
    }

    /** A bar was moved/resized or an unplanned issue dropped on the chart. Returns the issue and the open successors it now collides with. */
    @PostMapping("/issue/{issueId}/schedule")
    @ResponseBody
    public Map<String, Object> schedule(@PathVariable Long issueId, @RequestParam(required = false) String startDate,
                                        @RequestParam(required = false) String dueDate)
    {
        Issue issue = requireIssue(issueId);
        String error = issuePlanningService.applySchedule(issue, startDate, dueDate, null, null);

        if (error != null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, error);
        }

        issueService.touchAndSave(issue);
        List<Map<String, Object>> conflicts = new ArrayList<>();

        for (Issue successor : plannerService.conflictingSuccessors(issue)) {
            conflicts.add(Map.of("id", successor.getId(), "ref", ref(successor), "title", successor.getTitle()));
        }

        return Map.of("issue", toDto(issue), "conflicts", conflicts);
    }

    @PostMapping("/issue/{issueId}/shift-successors")
    @ResponseBody
    public Map<String, Object> shiftSuccessors(@PathVariable Long issueId)
    {
        return Map.of("moved", plannerService.shiftSuccessors(requireIssue(issueId)).size());
    }

    /** Dragging from a bar's connector onto another bar: the target depends on the source. */
    @PostMapping("/issue/{issueId}/depends-on/{predecessorId}")
    @ResponseBody
    public Map<String, Object> addDependency(@PathVariable Long issueId, @PathVariable Long predecessorId)
    {
        Issue successor = requireIssue(issueId);
        String error = issuePlanningService.addDependency(successor, DB.find(Issue.class, predecessorId));

        if (error != null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, error);
        }

        return Map.of("ok", true);
    }

    @ExceptionHandler(ResponseStatusException.class)
    @ResponseBody
    public org.springframework.http.ResponseEntity<Map<String, Object>> error(ResponseStatusException e)
    {
        return org.springframework.http.ResponseEntity.status(e.getStatusCode())
                .body(Map.of("error", e.getReason() == null ? "Request failed" : e.getReason()));
    }

    // ---- helpers ----

    /** A saved plan of a project the user may access, or (id 0) the unsaved default of the current project while it has none. */
    private PlannerPlan requirePlan(Long planId)
    {
        if (planId != null && planId == 0) {
            Project project = projectContextService.current();

            if (project == null) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No project");
            }

            userScope.requireRead(project);

            if (!plannerService.plansOf(project).isEmpty()) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Plan not found");
            }

            PlannerPlan plan = new PlannerPlan();
            plan.setProject(project);
            plan.setName(PlannerService.STARTER_PLAN_NAME);
            return plan;
        }

        PlannerPlan plan = plannerService.planForId(planId);

        if (plan == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Plan not found");
        }

        userScope.requireAccess(plan.getProject());
        projectContextService.follow(plan.getProject());

        return plan;
    }

    private PlannerPlan requireSavedPlan(Long planId)
    {
        PlannerPlan plan = plannerService.planForId(planId);

        if (plan == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Plan not found");
        }

        userScope.requireWrite(plan.getProject());

        return plan;
    }

    private Issue requireIssue(Long issueId)
    {
        Issue issue = DB.find(Issue.class, issueId);

        if (issue == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Issue not found");
        }

        userScope.requireWrite(issue.getIssueTracker().getProject());

        return issue;
    }

    private Map<String, Object> toDto(Issue issue)
    {
        Map<String, Object> dto = new LinkedHashMap<>();
        dto.put("id", issue.getId());
        dto.put("ref", ref(issue));
        dto.put("title", issue.getTitle());
        dto.put("url", "/issues/" + issue.getIssueTracker().getId() + "/issue/" + issue.getNumber());
        dto.put("status", issue.getStatus().name());
        dto.put("priority", issue.getPriority().name());
        dto.put("trackerId", issue.getIssueTracker().getId());
        dto.put("trackerName", issue.getIssueTracker().getName());
        dto.put("startDate", issue.getStartDate() == null ? null : issue.getStartDate().toString());
        dto.put("dueDate", issue.getDueDate() == null ? null : issue.getDueDate().toString());
        dto.put("estimateDays", issue.getEstimateDays());
        dto.put("milestone", issue.getMilestone());
        dto.put("overdue", issue.isOverdue());
        dto.put("assignee", PlannerService.assigneeKey(issue));
        dto.put("assigneeName", issue.getAssigneeAgent() != null ? issue.getAssigneeAgent().getName()
                : issue.getAssigneeUser() != null ? issue.getAssigneeUser().getUsername() : null);
        dto.put("assigneeIsAgent", issue.getAssigneeAgent() != null);
        List<Map<String, String>> labels = new ArrayList<>();

        for (IssueLabel label : issue.getLabels() == null ? List.<IssueLabel>of() : issue.getLabels()) {
            labels.add(Map.of("name", label.getName(), "color", label.getColor() == null ? IssueService.DEFAULT_LABEL_COLOR : label.getColor()));
        }

        dto.put("labels", labels);

        return dto;
    }

    private static String ref(Issue issue)
    {
        return issue.getIssueTracker().getName() + " #" + issue.getNumber();
    }

    private List<String> labelNames(Project project)
    {
        TreeSet<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);

        for (IssueTracker tracker : plannerService.trackersOf(project)) {
            for (IssueLabel label : DB.find(IssueLabel.class).where().eq("issueTracker.id", tracker.getId()).findList()) {
                names.add(label.getName());
            }
        }

        return new ArrayList<>(names);
    }

    /** key "user:{id}" / "agent:{id}" / "none" -> label, for the filter form. */
    private Map<String, String> assigneeOptions(Project project)
    {
        Map<String, String> options = new LinkedHashMap<>();

        for (User user : issueAssigneeService.userCandidates(project)) {
            options.put("user:" + user.getId(), user.getUsername());
        }

        for (Agent agent : issueAssigneeService.agentCandidates(project, userScope.currentUser())) {
            options.put("agent:" + agent.getId(), agent.getName() + " (agent)");
        }

        options.put("none", "Unassigned");

        return options;
    }

    private static String limit(String name)
    {
        return name.length() > 255 ? name.substring(0, 255) : name;
    }

    private String username()
    {
        User user = userScope.currentUser();
        return user == null ? null : user.getUsername();
    }
}
