package ch.ksfx.services.planner;

import java.util.ArrayList;
import java.util.List;

/**
 * Filters and display options of a plan, stored as JSON in planner_plan.settings. An empty list
 * means "no restriction" (all trackers, all labels, everybody), except statuses where empty also
 * means all.
 */
public class PlanSettings
{
    public static final String GROUP_ASSIGNEE = "assignee";
    public static final String GROUP_TRACKER = "tracker";
    public static final String GROUP_LABEL = "label";
    public static final String GROUP_NONE = "none";

    public static final String SCALE_DAY = "day";
    public static final String SCALE_WEEK = "week";
    public static final String SCALE_MONTH = "month";

    public List<Long> trackerIds = new ArrayList<>();
    public List<String> labels = new ArrayList<>();
    /** "user:{id}", "agent:{id}" or "none" (unassigned). */
    public List<String> assignees = new ArrayList<>();
    public List<String> statuses = new ArrayList<>();
    public String grouping = GROUP_ASSIGNEE;
    public String scale = SCALE_WEEK;

    public PlanSettings normalized()
    {
        if (trackerIds == null) trackerIds = new ArrayList<>();
        if (labels == null) labels = new ArrayList<>();
        if (assignees == null) assignees = new ArrayList<>();
        if (statuses == null) statuses = new ArrayList<>();
        if (!GROUP_ASSIGNEE.equals(grouping) && !GROUP_TRACKER.equals(grouping) && !GROUP_LABEL.equals(grouping) && !GROUP_NONE.equals(grouping)) grouping = GROUP_ASSIGNEE;
        if (!SCALE_DAY.equals(scale) && !SCALE_WEEK.equals(scale) && !SCALE_MONTH.equals(scale)) scale = SCALE_WEEK;
        return this;
    }
}
