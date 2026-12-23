package ch.ksfx.services.issues;

import ch.ksfx.dao.IssueDAO;
import ch.ksfx.dao.IssueTrackerDAO;
import ch.ksfx.model.issues.Issue;
import ch.ksfx.model.issues.IssueDependency;
import ch.ksfx.model.issues.IssueTracker;
import io.ebean.DB;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.*;

/**
 * Planner step 1 (KSFX issue #23): dates and dependencies of issues, shared by the web form and the
 * agent API so both validate the same way.
 *
 * Rules: day precision; a milestone has only a due date (its start is cleared); due may not lie
 * before start; a dependency links two different issues of the same project (trackers may differ)
 * and may not close a cycle.
 */
@Service
public class IssuePlanningService
{
    public static final int MAX_ESTIMATE_DAYS = 3650;

    private final IssueDAO issueDAO;
    private final IssueTrackerDAO issueTrackerDAO;

    public IssuePlanningService(IssueDAO issueDAO, IssueTrackerDAO issueTrackerDAO)
    {
        this.issueDAO = issueDAO;
        this.issueTrackerDAO = issueTrackerDAO;
    }

    /**
     * Applies schedule fields. Each value: null = leave unchanged, "" = clear, otherwise the new
     * value (dates as YYYY-MM-DD). Returns an error message, or null when everything was applied.
     * Nothing is changed when an error is returned.
     */
    public String applySchedule(Issue issue, String startDate, String dueDate, String estimateDays, Boolean milestone)
    {
        LocalDate start = issue.getStartDate();
        LocalDate due = issue.getDueDate();
        Integer estimate = issue.getEstimateDays();
        boolean isMilestone = milestone != null ? milestone : issue.getMilestone();

        try {
            if (startDate != null) {
                start = startDate.trim().isEmpty() ? null : LocalDate.parse(startDate.trim());
            }

            if (dueDate != null) {
                due = dueDate.trim().isEmpty() ? null : LocalDate.parse(dueDate.trim());
            }
        } catch (DateTimeParseException e) {
            return "Dates must be given as YYYY-MM-DD.";
        }

        if (estimateDays != null) {
            if (estimateDays.trim().isEmpty()) {
                estimate = null;
            } else {
                try {
                    estimate = Integer.valueOf(estimateDays.trim());
                } catch (NumberFormatException e) {
                    return "The estimate must be a whole number of days.";
                }

                if (estimate < 1 || estimate > MAX_ESTIMATE_DAYS) {
                    return "The estimate must be between 1 and " + MAX_ESTIMATE_DAYS + " days.";
                }
            }
        }

        if (isMilestone) {
            if (due == null) {
                due = start; // a milestone given only a start date: that day is the milestone
            }
            start = null;
        }

        if (start != null && due != null && due.isBefore(start)) {
            return "The due date may not lie before the start date.";
        }

        issue.setStartDate(start);
        issue.setDueDate(due);
        issue.setEstimateDays(estimate);
        issue.setMilestone(isMilestone);

        return null;
    }

    public List<IssueDependency> predecessorsOf(Issue issue)
    {
        return DB.find(IssueDependency.class).fetch("predecessor").fetch("predecessor.issueTracker")
                .where().eq("successor.id", issue.getId()).orderBy("predecessor.issueTracker.id, predecessor.number").findList();
    }

    public List<IssueDependency> successorsOf(Issue issue)
    {
        return DB.find(IssueDependency.class).fetch("successor").fetch("successor.issueTracker")
                .where().eq("predecessor.id", issue.getId()).orderBy("successor.issueTracker.id, successor.number").findList();
    }

    /** Adds "successor depends on predecessor". Returns an error message, or null on success (also when it already exists). */
    public String addDependency(Issue successor, Issue predecessor)
    {
        String problem = dependencyProblem(successor, predecessor);

        if (problem != null) {
            return problem;
        }

        if (exists(predecessor, successor)) {
            return null;
        }

        IssueDependency dependency = new IssueDependency();
        dependency.setPredecessor(predecessor);
        dependency.setSuccessor(successor);
        dependency.setCreatedAt(new Date());
        DB.insert(dependency);

        return null;
    }

    public void removeDependency(Issue successor, Issue predecessor)
    {
        DB.find(IssueDependency.class).where().eq("successor.id", successor.getId()).eq("predecessor.id", predecessor.getId()).delete();
    }

    /** Sets exactly these predecessors (agent API "dependsOn"). All or nothing: on an error nothing changes. */
    public String replaceDependencies(Issue successor, List<Issue> predecessors)
    {
        Set<Long> wanted = new LinkedHashSet<>();

        for (Issue predecessor : predecessors) {
            String problem = dependencyProblem(successor, predecessor);

            if (problem != null) {
                return problem;
            }

            wanted.add(predecessor.getId());
        }

        // A cycle needs a path back through this issue, so links that are about to go away (all of
        // them end at this issue) never decide it - dependencyProblem above already checked.
        Set<Long> removed = new HashSet<>();

        for (IssueDependency existing : predecessorsOf(successor)) {
            if (!wanted.contains(existing.getPredecessor().getId())) {
                removed.add(existing.getPredecessor().getId());
            }
        }

        for (Long predecessorId : removed) {
            DB.find(IssueDependency.class).where().eq("successor.id", successor.getId()).eq("predecessor.id", predecessorId).delete();
        }

        for (Issue predecessor : predecessors) {
            if (!exists(predecessor, successor)) {
                IssueDependency dependency = new IssueDependency();
                dependency.setPredecessor(predecessor);
                dependency.setSuccessor(successor);
                dependency.setCreatedAt(new Date());
                DB.insert(dependency);
            }
        }

        return null;
    }

    /**
     * Resolves an issue reference relative to a tracker: "12" or "#12" = number 12 in that tracker,
     * "5:12" = number 12 in tracker 5 (which must belong to the same project). Null if unknown.
     */
    public Issue resolveReference(String reference, IssueTracker context)
    {
        if (reference == null) {
            return null;
        }

        String ref = reference.trim();

        if (ref.startsWith("#")) {
            ref = ref.substring(1);
        }

        try {
            int colon = ref.indexOf(':');

            if (colon < 0) {
                return issueDAO.getIssueForTrackerAndNumber(context.getId(), Long.valueOf(ref));
            }

            IssueTracker tracker = issueTrackerDAO.getIssueTrackerForId(Long.valueOf(ref.substring(0, colon)));

            if (tracker == null || !sameProject(tracker, context)) {
                return null;
            }

            String number = ref.substring(colon + 1);

            return issueDAO.getIssueForTrackerAndNumber(tracker.getId(), Long.valueOf(number.startsWith("#") ? number.substring(1) : number));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** The reference of an issue as seen from a tracker: "12" in the same tracker, "5:12" otherwise. */
    public static String referenceOf(Issue issue, IssueTracker context)
    {
        return issue.getIssueTracker().getId().equals(context.getId())
                ? String.valueOf(issue.getNumber())
                : issue.getIssueTracker().getId() + ":" + issue.getNumber();
    }

    /** Candidates for "depends on" in the web form: the project's issues, grouped by tracker. */
    public Map<IssueTracker, List<Issue>> dependencyCandidates(Issue issue)
    {
        Map<IssueTracker, List<Issue>> result = new LinkedHashMap<>();
        Set<Long> taken = new HashSet<>();
        taken.add(issue.getId());

        for (IssueDependency dependency : predecessorsOf(issue)) {
            taken.add(dependency.getPredecessor().getId());
        }

        List<IssueTracker> trackers = new ArrayList<>(issueTrackerDAO.getAllIssueTrackers());
        // the issue's own tracker first, the project's other trackers after it
        trackers.sort(Comparator.comparing((IssueTracker t) -> !t.getId().equals(issue.getIssueTracker().getId())).thenComparing(IssueTracker::getName));

        for (IssueTracker tracker : trackers) {
            if (!sameProject(tracker, issue.getIssueTracker())) {
                continue;
            }

            List<Issue> issues = new ArrayList<>();

            for (Issue candidate : issueDAO.getIssuesForTracker(tracker.getId(), null)) {
                if (!taken.contains(candidate.getId())) {
                    issues.add(candidate);
                }
            }

            issues.sort(Comparator.comparing(Issue::getNumber));

            if (!issues.isEmpty()) {
                result.put(tracker, issues);
            }
        }

        return result;
    }

    private String dependencyProblem(Issue successor, Issue predecessor)
    {
        if (predecessor == null) {
            return "Unknown issue in the dependencies.";
        }

        if (predecessor.getId().equals(successor.getId())) {
            return "An issue cannot depend on itself.";
        }

        if (!sameProject(predecessor.getIssueTracker(), successor.getIssueTracker())) {
            return "Dependencies are only possible within the same project.";
        }

        if (reachesViaPredecessors(predecessor, successor.getId())) {
            return "#" + predecessor.getNumber() + " already depends on this issue - that would be a cycle.";
        }

        return null;
    }

    /** Whether walking the predecessors of {@code start} (transitively) reaches {@code target}. */
    private boolean reachesViaPredecessors(Issue start, Long target)
    {
        Deque<Long> queue = new ArrayDeque<>();
        Set<Long> seen = new HashSet<>();
        queue.add(start.getId());

        while (!queue.isEmpty()) {
            Long current = queue.poll();

            if (current.equals(target)) {
                return true;
            }

            if (seen.add(current)) {
                for (IssueDependency dependency : DB.find(IssueDependency.class).where().eq("successor.id", current).findList()) {
                    queue.add(dependency.getPredecessor().getId());
                }
            }
        }

        return false;
    }

    private boolean exists(Issue predecessor, Issue successor)
    {
        return DB.find(IssueDependency.class).where().eq("successor.id", successor.getId()).eq("predecessor.id", predecessor.getId()).exists();
    }

    private static boolean sameProject(IssueTracker a, IssueTracker b)
    {
        return a.getProject() != null && b.getProject() != null && a.getProject().getId().equals(b.getProject().getId());
    }
}
