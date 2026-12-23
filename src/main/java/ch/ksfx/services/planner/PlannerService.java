package ch.ksfx.services.planner;

import ch.ksfx.dao.IssueDAO;
import ch.ksfx.dao.IssueTrackerDAO;
import ch.ksfx.model.Project;
import ch.ksfx.model.issues.Issue;
import ch.ksfx.model.issues.IssueDependency;
import ch.ksfx.model.issues.IssueLabel;
import ch.ksfx.model.issues.IssueStatus;
import ch.ksfx.model.issues.IssueTracker;
import ch.ksfx.model.planner.PlannerPlan;
import ch.ksfx.services.issues.IssueService;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.ebean.DB;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * Planner step 2 (KSFX issue #23): saved plans (= Gantt views) per project, the issue selection a
 * plan shows, and moving successors along when an issue is moved. Dates and dependencies
 * themselves belong to the issues (IssuePlanningService), so every plan shows the same schedule.
 */
@Service
public class PlannerService
{
    public static final String STARTER_PLAN_NAME = "All issues";
    private static final int MAX_CASCADE_STEPS = 10000;

    private final IssueDAO issueDAO;
    private final IssueTrackerDAO issueTrackerDAO;
    private final IssueService issueService;
    private final ObjectMapper objectMapper = new ObjectMapper().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    public PlannerService(IssueDAO issueDAO, IssueTrackerDAO issueTrackerDAO, IssueService issueService)
    {
        this.issueDAO = issueDAO;
        this.issueTrackerDAO = issueTrackerDAO;
        this.issueService = issueService;
    }

    // ---- plans ----

    public List<PlannerPlan> plansOf(Project project)
    {
        return DB.find(PlannerPlan.class).where().eq("project.id", project.getId()).orderBy("name, id").findList();
    }

    public PlannerPlan planForId(Long id)
    {
        return id == null ? null : DB.find(PlannerPlan.class, id);
    }

    public PlannerPlan createPlan(Project project, String name, PlanSettings settings, String createdBy)
    {
        PlannerPlan plan = new PlannerPlan();
        plan.setProject(project);
        plan.setName(name);
        plan.setSettings(write(settings == null ? new PlanSettings() : settings.normalized()));
        plan.setCreatedBy(createdBy);
        plan.setCreatedAt(new Date());
        plan.setUpdatedAt(plan.getCreatedAt());
        DB.save(plan);

        return plan;
    }

    public void savePlan(PlannerPlan plan, String name, PlanSettings settings)
    {
        if (name != null) {
            plan.setName(name);
        }

        if (settings != null) {
            plan.setSettings(write(settings.normalized()));
        }

        plan.setUpdatedAt(new Date());
        DB.save(plan);
    }

    public void deletePlan(PlannerPlan plan)
    {
        DB.delete(plan);
    }

    public PlanSettings settingsOf(PlannerPlan plan)
    {
        if (plan == null || plan.getSettings() == null || plan.getSettings().isBlank()) {
            return new PlanSettings().normalized();
        }

        try {
            return objectMapper.readValue(plan.getSettings(), PlanSettings.class).normalized();
        } catch (Exception e) {
            return new PlanSettings().normalized(); // a broken settings blob should not take the page down
        }
    }

    private String write(PlanSettings settings)
    {
        try {
            return objectMapper.writeValueAsString(settings);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    // ---- issue selection ----

    public List<IssueTracker> trackersOf(Project project)
    {
        List<IssueTracker> trackers = new ArrayList<>();

        for (IssueTracker tracker : issueTrackerDAO.getAllIssueTrackers()) {
            if (tracker.getProject() != null && tracker.getProject().getId().equals(project.getId())) {
                trackers.add(tracker);
            }
        }

        return trackers;
    }

    /** All issues of the project, every status - the base the plan filters work on. */
    public List<Issue> issuesOf(Project project)
    {
        List<Issue> issues = new ArrayList<>();

        for (IssueTracker tracker : trackersOf(project)) {
            issues.addAll(issueDAO.getIssuesForTracker(tracker.getId(), Arrays.asList(IssueStatus.values())));
        }

        return issues;
    }

    public List<Issue> filter(List<Issue> issues, PlanSettings settings)
    {
        List<Issue> result = new ArrayList<>();

        for (Issue issue : issues) {
            if (!settings.trackerIds.isEmpty() && !settings.trackerIds.contains(issue.getIssueTracker().getId())) {
                continue;
            }

            if (!settings.statuses.isEmpty() && !settings.statuses.contains(issue.getStatus().name())) {
                continue;
            }

            if (!settings.assignees.isEmpty() && !settings.assignees.contains(assigneeKey(issue))) {
                continue;
            }

            if (!settings.labels.isEmpty()) {
                boolean hit = false;

                for (IssueLabel label : issue.getLabels() == null ? List.<IssueLabel>of() : issue.getLabels()) {
                    hit |= settings.labels.contains(label.getName());
                }

                if (!hit) {
                    continue;
                }
            }

            result.add(issue);
        }

        return result;
    }

    public static String assigneeKey(Issue issue)
    {
        if (issue.getAssigneeAgent() != null) return "agent:" + issue.getAssigneeAgent().getId();
        if (issue.getAssigneeUser() != null) return "user:" + issue.getAssigneeUser().getId();
        return "none";
    }

    public List<IssueDependency> dependenciesOf(Project project)
    {
        return DB.find(IssueDependency.class).where().eq("successor.issueTracker.project.id", project.getId()).findList();
    }

    // ---- moving ----

    /** First day an issue occupies in the Gantt; an issue with only a due date ends there and lasts its estimate. */
    public static LocalDate effectiveStart(Issue issue)
    {
        if (issue.getStartDate() != null) return issue.getStartDate();
        if (issue.getDueDate() == null) return null;
        return issue.getDueDate().minusDays(duration(issue) - 1);
    }

    public static LocalDate effectiveEnd(Issue issue)
    {
        if (issue.getDueDate() != null) return issue.getDueDate();
        if (issue.getStartDate() == null) return null;
        return issue.getStartDate().plusDays(duration(issue) - 1);
    }

    private static int duration(Issue issue)
    {
        return issue.getEstimateDays() != null && issue.getEstimateDays() > 0 && !issue.getMilestone() ? issue.getEstimateDays() : 1;
    }

    /** Open successors (any tracker of the project) that now start on or before the issue's end. */
    public List<Issue> conflictingSuccessors(Issue issue)
    {
        List<Issue> conflicts = new ArrayList<>();
        LocalDate end = effectiveEnd(issue);

        if (end == null) {
            return conflicts;
        }

        for (IssueDependency dependency : DB.find(IssueDependency.class).where().eq("predecessor.id", issue.getId()).findList()) {
            Issue successor = dependency.getSuccessor();
            LocalDate start = effectiveStart(successor);

            if (successor.getStatus() != IssueStatus.CLOSED && start != null && !start.isAfter(end)) {
                conflicts.add(successor);
            }
        }

        return conflicts;
    }

    /**
     * Pushes every open, dated successor that collides with its predecessor to the day after it,
     * keeping its duration, recursively. Only moves forward and only what collides - successors
     * that already start later stay where they are. Returns the moved issues.
     */
    public Collection<Issue> shiftSuccessors(Issue moved)
    {
        Map<Long, Issue> changed = new LinkedHashMap<>();
        Deque<Issue> queue = new ArrayDeque<>();
        queue.add(moved);
        int steps = 0;

        while (!queue.isEmpty() && steps++ < MAX_CASCADE_STEPS) {
            Issue current = queue.poll();
            LocalDate end = effectiveEnd(current);

            for (Issue successor : conflictingSuccessors(current)) {
                Issue target = changed.getOrDefault(successor.getId(), successor);
                LocalDate start = effectiveStart(target);

                if (start == null || start.isAfter(end)) {
                    continue; // already moved far enough by another predecessor
                }

                long delta = ChronoUnit.DAYS.between(start, end.plusDays(1));
                shift(target, delta);
                issueService.touchAndSave(target);
                changed.put(target.getId(), target);
                queue.add(target);
            }
        }

        return changed.values();
    }

    private static void shift(Issue issue, long days)
    {
        if (issue.getStartDate() != null) issue.setStartDate(issue.getStartDate().plusDays(days));
        if (issue.getDueDate() != null) issue.setDueDate(issue.getDueDate().plusDays(days));
    }
}
