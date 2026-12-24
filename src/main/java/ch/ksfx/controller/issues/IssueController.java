package ch.ksfx.controller.issues;

import java.util.List;
import ch.ksfx.services.issues.IssueAssigneeService;
import org.springframework.beans.factory.annotation.Autowired;
import ch.ksfx.services.project.UserScope;
import java.util.ArrayList;
import ch.ksfx.services.project.ProjectContextService;
import ch.ksfx.model.Project;
import ch.ksfx.dao.ProjectDAO;
import ch.ksfx.dao.AgentDAO;
import ch.ksfx.dao.IssueAssetDAO;
import ch.ksfx.dao.IssueCommentDAO;
import ch.ksfx.dao.IssueDAO;
import ch.ksfx.dao.IssueLabelDAO;
import ch.ksfx.dao.IssueTrackerDAO;
import ch.ksfx.dao.user.UserDAO;
import ch.ksfx.model.Agent;
import ch.ksfx.model.issues.*;
import ch.ksfx.model.user.User;
import ch.ksfx.services.issues.IssueService;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.io.IOException;
import java.util.*;

/**
 * The built-in issue tracker (GitHub-analog, sibling of {@link ch.ksfx.controller.wiki.WikiController}
 * and deliberately built on the same patterns): multiple independent {@link IssueTracker}s with a
 * sidebar switcher, markdown everywhere (same vendored Toast UI Editor), images/attachments as DB
 * blobs ({@link IssueAsset}), human-or-agent attribution on issues and comments, per-tracker
 * {@link IssueLabel}s, priorities and a three-state status - but NO versioning (explicit design
 * decision; descriptions are edited in place). Session-authenticated; the parallel agent-facing
 * path is AgentIssueApiController.
 */
@Controller
@RequestMapping("/issues")
public class IssueController
{
    @org.springframework.beans.factory.annotation.Autowired
    private IssueAssigneeService issueAssigneeService;

    @Autowired
    private ch.ksfx.services.issues.IssuePlanningService issuePlanningService;

    @Autowired
    private UserScope userScope;

    @Autowired
    private ch.ksfx.services.process.ProcessEngine processEngine;

    @Autowired
    private ch.ksfx.services.ServerTexts serverTexts;

    private final IssueTrackerDAO issueTrackerDAO;
    private final ProjectContextService projectContextService;
    private final ProjectDAO projectDAO;
    private final IssueDAO issueDAO;
    private final IssueLabelDAO issueLabelDAO;
    private final IssueCommentDAO issueCommentDAO;
    private final IssueAssetDAO issueAssetDAO;
    private final IssueService issueService;
    private final UserDAO userDAO;
    private final AgentDAO agentDAO;

    public IssueController(IssueTrackerDAO issueTrackerDAO, IssueDAO issueDAO, IssueLabelDAO issueLabelDAO,
                            IssueCommentDAO issueCommentDAO, IssueAssetDAO issueAssetDAO, IssueService issueService,
                            UserDAO userDAO, AgentDAO agentDAO, ProjectDAO projectDAO, ProjectContextService projectContextService)
    {
        this.issueTrackerDAO = issueTrackerDAO;
        this.projectContextService = projectContextService;
        this.projectDAO = projectDAO;
        this.issueDAO = issueDAO;
        this.issueLabelDAO = issueLabelDAO;
        this.issueCommentDAO = issueCommentDAO;
        this.issueAssetDAO = issueAssetDAO;
        this.issueService = issueService;
        this.userDAO = userDAO;
        this.agentDAO = agentDAO;
    }

    @GetMapping({"/", ""})
    public String root()
    {
        List<IssueTracker> trackers = trackersOfCurrentProject();
        return trackers.isEmpty() ? "redirect:/issues/none" : "redirect:/issues/" + trackers.get(0).getId() + "/";
    }

    /** The current project's trackers (concept, section 3) - the switcher's list and the root redirect's candidates. */
    private List<IssueTracker> trackersOfCurrentProject()
    {
        Project project = projectContextService.current();
        List<IssueTracker> trackers = new ArrayList<>();

        for (IssueTracker tracker : issueTrackerDAO.getAllIssueTrackers()) {
            if (tracker.getProject() != null && project != null && tracker.getProject().getId().equals(project.getId())) {
                trackers.add(tracker);
            }
        }

        return trackers;
    }

    @GetMapping("/none")
    public String none(Model model)
    {
        model.addAttribute("allTrackers", Collections.emptyList());
        return "issues/issues_none";
    }

    @PostMapping("/create")
    public String create(@RequestParam String name, RedirectAttributes redirectAttributes)
    {
        if (name == null || name.trim().isEmpty()) {
            redirectAttributes.addFlashAttribute("resultError", true);
            redirectAttributes.addFlashAttribute("resultMessage", "A tracker needs a name.");
            return "redirect:/issues/none";
        }

        userScope.requireManage(projectContextService.current()); // a whole tracker is an OWNER thing
        IssueTracker tracker = new IssueTracker();
        tracker.setProject(projectContextService.current()); // created inside the current project
        tracker.setName(name.trim());
        tracker.setCreatedAt(new Date());
        issueTrackerDAO.saveOrUpdateIssueTracker(tracker);

        return "redirect:/issues/" + tracker.getId() + "/";
    }

    /** Same no-flash-message reasoning as WikiController.deleteWiki - the redirect chain would eat it. */
    @PostMapping("/{trackerId}/delete")
    public String deleteTracker(@PathVariable Long trackerId)
    {
        IssueTracker tracker = requireTracker(trackerId);
        userScope.requireManage(tracker.getProject());
        issueTrackerDAO.deleteIssueTracker(tracker);

        return "redirect:/issues/";
    }

    /** The issue list - `filter` open (default, = OPEN + IN_PROGRESS, GitHub-style), closed, or all. */
    @GetMapping("/{trackerId}/")
    public String list(@PathVariable Long trackerId, @RequestParam(defaultValue = "open") String filter, Model model, jakarta.servlet.http.HttpServletRequest request)
    {
        IssueTracker tracker = requireTracker(trackerId);

        List<Issue> issues = issueDAO.getIssuesForTracker(trackerId, statusesForFilter(filter));
        Map<Long, Integer> commentCounts = new HashMap<>();

        for (Issue issue : issues) {
            commentCounts.put(issue.getId(), issueCommentDAO.countCommentsForIssue(issue.getId()));
        }

        baseModel(model, tracker);
        model.addAttribute("issues", issues);
        model.addAttribute("commentCounts", commentCounts);
        model.addAttribute("filter", filter);

        // Approval steps of a process are decided in the task, not ticked off in the list (simple level's "done" button).
        java.util.Set<Long> approvalIssueIds = new java.util.HashSet<>();

        if (ch.ksfx.services.DisplayModeInterceptor.newInterface(request)) {
            for (Issue issue : issues) {
                if (issue.getStatus() != IssueStatus.CLOSED) {
                    ch.ksfx.model.process.ProcessCaseStep step = processEngine.stepForIssue(issue);

                    if (step != null && step.getStepType() == ch.ksfx.model.process.ProcessStepType.APPROVAL) {
                        approvalIssueIds.add(issue.getId());
                    }
                }
            }
        }

        model.addAttribute("approvalIssueIds", approvalIssueIds);

        return "issues/issues_list";
    }

    @GetMapping("/{trackerId}/issue/{issueNumber}")
    public String view(@PathVariable Long trackerId, @PathVariable Long issueNumber, Model model)
    {
        IssueTracker tracker = requireTracker(trackerId);
        Issue issue = requireIssue(trackerId, issueNumber);

        baseModel(model, tracker);
        model.addAttribute("issue", issue);
        model.addAttribute("comments", issueCommentDAO.getCommentsForIssue(issue.getId()));
        model.addAttribute("attachments", issueAssetDAO.getAssetsForIssue(issue.getId()));
        model.addAttribute("predecessors", issuePlanningService.predecessorsOf(issue));
        model.addAttribute("successors", issuePlanningService.successorsOf(issue));
        model.addAttribute("dependencyCandidates", issuePlanningService.dependencyCandidates(issue));
        ch.ksfx.model.process.ProcessCaseStep processStep = processEngine.stepForIssue(issue);
        model.addAttribute("processStep", processStep);
        model.addAttribute("processCanDecide", processStep != null && processEngine.canDecide(processStep, userScope.currentUser()));

        return "issues/issues_view";
    }

    /** "This issue depends on #N" - predecessorId is the internal id from the select on the view page. */
    @PostMapping("/{trackerId}/issue/{issueNumber}/dependency/add")
    public String addDependency(@PathVariable Long trackerId, @PathVariable Long issueNumber, @RequestParam(required = false) Long predecessorId,
                                RedirectAttributes redirectAttributes)
    {
        Issue issue = requireIssue(trackerId, issueNumber);
        Issue predecessor = predecessorId == null ? null : issueDAO.getIssueForId(predecessorId);
        String error = issuePlanningService.addDependency(issue, predecessor);

        if (error != null) {
            redirectAttributes.addFlashAttribute("resultError", true);
            redirectAttributes.addFlashAttribute("resultMessage", error);
        } else {
            issueService.touchAndSave(issue);
        }

        return "redirect:/issues/" + trackerId + "/issue/" + issueNumber;
    }

    @PostMapping("/{trackerId}/issue/{issueNumber}/dependency/{predecessorId}/remove")
    public String removeDependency(@PathVariable Long trackerId, @PathVariable Long issueNumber, @PathVariable Long predecessorId)
    {
        Issue issue = requireIssue(trackerId, issueNumber);
        Issue predecessor = issueDAO.getIssueForId(predecessorId);

        if (predecessor != null) {
            issuePlanningService.removeDependency(issue, predecessor);
            issueService.touchAndSave(issue);
        }

        return "redirect:/issues/" + trackerId + "/issue/" + issueNumber;
    }

    @GetMapping("/{trackerId}/issue/new")
    public String newIssue(@PathVariable Long trackerId, Model model)
    {
        IssueTracker tracker = requireTracker(trackerId);

        baseModel(model, tracker);
        formModel(model, tracker, null);

        return "issues/issues_edit";
    }

    @GetMapping("/{trackerId}/issue/{issueNumber}/edit")
    public String editIssue(@PathVariable Long trackerId, @PathVariable Long issueNumber, Model model)
    {
        IssueTracker tracker = requireTracker(trackerId);
        Issue issue = requireIssue(trackerId, issueNumber);

        baseModel(model, tracker);
        formModel(model, tracker, issue);

        return "issues/issues_edit";
    }

    @PostMapping("/{trackerId}/issue/save")
    public String saveIssue(@PathVariable Long trackerId,
                             @RequestParam(required = false) Long issueNumber,
                             @RequestParam String title,
                             @RequestParam(defaultValue = "") String description,
                             @RequestParam(defaultValue = "MEDIUM") IssuePriority priority,
                             @RequestParam(defaultValue = "OPEN") IssueStatus status,
                             @RequestParam(defaultValue = "") String assignee,
                             @RequestParam(required = false, name = "labelIds") List<Long> labelIds,
                             @RequestParam(defaultValue = "") String startDate,
                             @RequestParam(defaultValue = "") String dueDate,
                             @RequestParam(defaultValue = "") String estimateDays,
                             @RequestParam(defaultValue = "false") boolean milestone,
                             RedirectAttributes redirectAttributes)
    {
        IssueTracker tracker = requireTracker(trackerId);

        if (title == null || title.trim().isEmpty()) {
            redirectAttributes.addFlashAttribute("resultError", true);
            redirectAttributes.addFlashAttribute("resultMessage", "An issue needs a title.");
            return issueNumber != null
                    ? "redirect:/issues/" + trackerId + "/issue/" + issueNumber + "/edit"
                    : "redirect:/issues/" + trackerId + "/issue/new";
        }

        boolean isNew = issueNumber == null;
        Issue issue;

        if (isNew) {
            issue = new Issue();
            issue.setIssueTracker(tracker);
            issue.setCreatedAt(new Date());
            issue.setCreatedByUser(currentUser());
        } else {
            issue = requireIssue(trackerId, issueNumber);
        }

        issue.setTitle(title.trim());
        issue.setDescription(description);
        issue.setPriority(priority);
        issue.setStatus(status);
        issue.setLabels(issueService.resolveLabelsByIds(trackerId, labelIds));
        String currentAssignee = issue.getAssigneeUser() != null ? "user:" + issue.getAssigneeUser().getId()
                : issue.getAssigneeAgent() != null ? "agent:" + issue.getAssigneeAgent().getId() : "";

        // Unchanged assignee is always fine; a new one must be eligible for this project (#15).
        if (!assignee.equals(currentAssignee) && !issueAssigneeService.isAllowed(tracker.getProject(), assignee, userScope.currentUser())) {
            redirectAttributes.addFlashAttribute("resultError", true);
            redirectAttributes.addFlashAttribute("resultMessage", "This assignee is not available in this project.");
            return isNew ? "redirect:/issues/" + trackerId + "/issue/new" : "redirect:/issues/" + trackerId + "/issue/" + issueNumber + "/edit";
        }

        applyAssignee(issue, assignee);

        // The form always sends all schedule fields, so empty means "cleared".
        String scheduleError = issuePlanningService.applySchedule(issue, startDate, dueDate, estimateDays, milestone);

        if (scheduleError != null) {
            redirectAttributes.addFlashAttribute("resultError", true);
            redirectAttributes.addFlashAttribute("resultMessage", scheduleError);
            return isNew ? "redirect:/issues/" + trackerId + "/issue/new" : "redirect:/issues/" + trackerId + "/issue/" + issueNumber + "/edit";
        }

        if (isNew) {
            issueService.saveNewIssue(issue);
        } else {
            issueService.touchAndSave(issue);
        }

        return "redirect:/issues/" + trackerId + "/issue/" + issue.getNumber();
    }

    /** Quick status transitions from the detail view (Close / Reopen / Start progress) without the full edit form. */
    @PostMapping("/{trackerId}/issue/{issueNumber}/status")
    public String changeStatus(@PathVariable Long trackerId, @PathVariable Long issueNumber, @RequestParam IssueStatus status,
                               @RequestParam(required = false) String back, RedirectAttributes redirectAttributes)
    {
        Issue issue = requireIssue(trackerId, issueNumber);
        issue.setStatus(status);
        issueService.touchAndSave(issue);

        if ("list".equals(back)) { // the list's "done" button: stay in the list and say what happened
            redirectAttributes.addFlashAttribute("resultMessage", serverTexts.tr("Done:") + " " + issue.getTitle());
            return "redirect:/issues/" + trackerId + "/";
        }

        return "redirect:/issues/" + trackerId + "/issue/" + issueNumber;
    }

    @PostMapping("/{trackerId}/issue/{issueNumber}/delete")
    public String deleteIssue(@PathVariable Long trackerId, @PathVariable Long issueNumber, RedirectAttributes redirectAttributes)
    {
        issueDAO.deleteIssue(requireIssue(trackerId, issueNumber));

        redirectAttributes.addFlashAttribute("resultMessage", "Issue deleted.");
        return "redirect:/issues/" + trackerId + "/";
    }

    @PostMapping("/{trackerId}/issue/{issueNumber}/comment")
    public String addComment(@PathVariable Long trackerId, @PathVariable Long issueNumber,
                              @RequestParam(defaultValue = "") String content, RedirectAttributes redirectAttributes)
    {
        Issue issue = requireIssue(trackerId, issueNumber);

        if (!content.trim().isEmpty()) {
            IssueComment comment = new IssueComment();
            comment.setIssue(issue);
            comment.setContent(content);
            comment.setCreatedByUser(currentUser());
            comment.setCreatedAt(new Date());
            issueCommentDAO.saveIssueComment(comment);

            issueService.touchAndSave(issue);
        }

        return "redirect:/issues/" + trackerId + "/issue/" + issueNumber;
    }

    @PostMapping("/{trackerId}/issue/{issueNumber}/comment/{commentId}/delete")
    public String deleteComment(@PathVariable Long trackerId, @PathVariable Long issueNumber, @PathVariable Long commentId)
    {
        Issue issue = requireIssue(trackerId, issueNumber);
        IssueComment comment = issueCommentDAO.getIssueCommentForId(commentId);

        if (comment != null && comment.getIssue().getId().equals(issue.getId())) {
            issueCommentDAO.deleteIssueComment(comment);
        }

        return "redirect:/issues/" + trackerId + "/issue/" + issueNumber;
    }

    @GetMapping("/{trackerId}/labels")
    public String labels(@PathVariable Long trackerId, Model model)
    {
        IssueTracker tracker = requireTracker(trackerId);

        baseModel(model, tracker);

        return "issues/issues_labels";
    }

    @PostMapping("/{trackerId}/labels/create")
    public String createLabel(@PathVariable Long trackerId, @RequestParam String name,
                               @RequestParam(defaultValue = IssueService.DEFAULT_LABEL_COLOR) String color,
                               RedirectAttributes redirectAttributes)
    {
        userScope.requireManage(requireTracker(trackerId).getProject()); // labels are tracker configuration
        IssueTracker tracker = requireTracker(trackerId);

        if (name == null || name.trim().isEmpty()) {
            redirectAttributes.addFlashAttribute("resultError", true);
            redirectAttributes.addFlashAttribute("resultMessage", "A label needs a name.");
        } else if (issueLabelDAO.getLabelForTrackerAndName(trackerId, name.trim()) != null) {
            redirectAttributes.addFlashAttribute("resultError", true);
            redirectAttributes.addFlashAttribute("resultMessage", "A label with that name already exists.");
        } else {
            IssueLabel label = new IssueLabel();
            label.setIssueTracker(tracker);
            label.setName(name.trim());
            label.setColor(color);
            label.setCreatedAt(new Date());
            issueLabelDAO.saveOrUpdateIssueLabel(label);
        }

        return "redirect:/issues/" + trackerId + "/labels";
    }

    @PostMapping("/{trackerId}/labels/{labelId}/update")
    public String updateLabel(@PathVariable Long trackerId, @PathVariable Long labelId,
                               @RequestParam String name, @RequestParam String color, RedirectAttributes redirectAttributes)
    {
        userScope.requireManage(requireTracker(trackerId).getProject()); // labels are tracker configuration
        IssueLabel label = requireLabel(trackerId, labelId);

        if (name != null && !name.trim().isEmpty()) {
            label.setName(name.trim());
            label.setColor(color);
            issueLabelDAO.saveOrUpdateIssueLabel(label);
        }

        return "redirect:/issues/" + trackerId + "/labels";
    }

    @PostMapping("/{trackerId}/labels/{labelId}/delete")
    public String deleteLabel(@PathVariable Long trackerId, @PathVariable Long labelId)
    {
        userScope.requireManage(requireTracker(trackerId).getProject()); // labels are tracker configuration
        issueLabelDAO.deleteIssueLabel(requireLabel(trackerId, labelId));

        return "redirect:/issues/" + trackerId + "/labels";
    }

    /** Inline editor images - same standalone-asset semantics as WikiController.uploadAsset. */
    @PostMapping("/asset/upload")
    @ResponseBody
    public Map<String, Object> uploadAsset(@RequestParam("file") MultipartFile file) throws IOException
    {
        userScope.requireWrite(projectContextService.current());
        IssueAsset asset = buildAsset(file, null);
        issueAssetDAO.saveIssueAsset(asset);

        Map<String, Object> response = new HashMap<>();
        response.put("url", "/issues/assets/" + asset.getId());
        return response;
    }

    @PostMapping("/{trackerId}/issue/{issueNumber}/attachment/upload")
    public String uploadAttachment(@PathVariable Long trackerId, @PathVariable Long issueNumber,
                                    @RequestParam("files") MultipartFile[] files) throws IOException
    {
        Issue issue = requireIssue(trackerId, issueNumber);

        for (MultipartFile file : files) {
            if (file.isEmpty()) {
                continue;
            }

            issueAssetDAO.saveIssueAsset(buildAsset(file, issue));
        }

        return "redirect:/issues/" + trackerId + "/issue/" + issueNumber;
    }

    @PostMapping("/{trackerId}/issue/{issueNumber}/attachment/{assetId}/delete")
    public String deleteAttachment(@PathVariable Long trackerId, @PathVariable Long issueNumber, @PathVariable Long assetId)
    {
        Issue issue = requireIssue(trackerId, issueNumber);
        IssueAsset asset = issueAssetDAO.getIssueAssetForId(assetId);

        if (asset != null && asset.getIssue() != null && asset.getIssue().getId().equals(issue.getId())) {
            issueAssetDAO.deleteIssueAsset(asset);
        }

        return "redirect:/issues/" + trackerId + "/issue/" + issueNumber;
    }

    @GetMapping("/assets/{id}")
    public ResponseEntity<Resource> asset(@PathVariable Long id)
    {
        IssueAsset asset = issueAssetDAO.getIssueAssetForId(id);

        if (asset == null || asset.getContent() == null) {
            return ResponseEntity.notFound().build();
        }

        if (asset.getIssue() != null) { // inline images carry no issue and so no project
            userScope.requireRead(asset.getIssue().getIssueTracker().getProject());
        }

        MediaType mediaType = asset.getContentType() != null
                ? MediaType.parseMediaType(asset.getContentType())
                : MediaType.APPLICATION_OCTET_STREAM;

        return ResponseEntity.ok()
                .contentType(mediaType)
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + asset.getFileName() + "\"")
                .body(new ByteArrayResource(asset.getContent()));
    }

    /**
     * "Open" deliberately includes IN_PROGRESS (GitHub semantics: not-closed) - IN_PROGRESS is a
     * refinement of open, not a third bucket, so the list tabs stay the familiar Open/Closed/All.
     */
    private List<IssueStatus> statusesForFilter(String filter)
    {
        switch (filter) {
            case "closed": return Collections.singletonList(IssueStatus.CLOSED);
            case "all": return null;
            default: return Arrays.asList(IssueStatus.OPEN, IssueStatus.IN_PROGRESS);
        }
    }

    /**
     * The assignee select submits "user:{id}", "agent:{id}" or "" (unassigned) - one dropdown for
     * both kinds, parsed here into the either/or pair of nullable FKs.
     */
    private void applyAssignee(Issue issue, String assignee)
    {
        issue.setAssigneeUser(null);
        issue.setAssigneeAgent(null);

        if (assignee.startsWith("user:")) {
            issue.setAssigneeUser(userDAO.getUser(Long.valueOf(assignee.substring("user:".length()))));
        } else if (assignee.startsWith("agent:")) {
            issue.setAssigneeAgent(agentDAO.getAgentForId(Long.valueOf(assignee.substring("agent:".length()))));
        }
    }

    private void baseModel(Model model, IssueTracker tracker)
    {
        projectContextService.follow(tracker.getProject()); // deep links win: opening a tracker switches the context to its project
        model.addAttribute("allTrackers", trackersOfCurrentProject());
        model.addAttribute("currentTracker", tracker);
        model.addAttribute("trackerLabels", issueLabelDAO.getLabelsForTracker(tracker.getId()));
        model.addAttribute("openCount", issueDAO.countIssuesForTracker(tracker.getId(), Arrays.asList(IssueStatus.OPEN, IssueStatus.IN_PROGRESS)));
        model.addAttribute("closedCount", issueDAO.countIssuesForTracker(tracker.getId(), Collections.singletonList(IssueStatus.CLOSED)));
    }

    private void formModel(Model model, IssueTracker tracker, Issue issue)
    {
        Set<Long> selectedLabelIds = new HashSet<>();

        if (issue != null && issue.getLabels() != null) {
            for (IssueLabel label : issue.getLabels()) {
                selectedLabelIds.add(label.getId());
            }
        }

        model.addAttribute("isNew", issue == null);
        model.addAttribute("issue", issue);
        model.addAttribute("selectedLabelIds", selectedLabelIds);
        // Only people/agents of this project, sorted by name (KSFX issues #15, #16). The CURRENT
        // assignee stays in the list even if no longer eligible, so editing never drops it.
        User viewer = userScope.currentUser();
        List<User> users = new java.util.ArrayList<>(issueAssigneeService.userCandidates(tracker.getProject()));
        List<Agent> agents = new java.util.ArrayList<>(issueAssigneeService.agentCandidates(tracker.getProject(), viewer));

        if (issue != null && issue.getAssigneeUser() != null && users.stream().noneMatch(u -> u.getId().equals(issue.getAssigneeUser().getId()))) {
            users.add(0, issue.getAssigneeUser());
        }

        if (issue != null && issue.getAssigneeAgent() != null && agents.stream().noneMatch(a -> a.getId().equals(issue.getAssigneeAgent().getId()))) {
            agents.add(0, issue.getAssigneeAgent());
        }

        model.addAttribute("allUsers", users);
        model.addAttribute("allAgents", agents);
        model.addAttribute("allStatuses", IssueStatus.values());
        model.addAttribute("allPriorities", IssuePriority.values());
    }

    private IssueTracker requireTracker(Long trackerId)
    {
        IssueTracker tracker = issueTrackerDAO.getIssueTrackerForId(trackerId);

        if (tracker == null) {
            throw new IllegalArgumentException("Tracker not found");
        }

        userScope.requireAccess(tracker.getProject()); // read for GET, write for POST (step 2)

        return tracker;
    }

    private Issue requireIssue(Long trackerId, Long issueNumber)
    {
        Issue issue = issueDAO.getIssueForTrackerAndNumber(trackerId, issueNumber);

        if (issue == null) {
            throw new IllegalArgumentException("Issue not found");
        }

        userScope.requireAccess(issue.getIssueTracker().getProject());

        return issue;
    }

    private IssueLabel requireLabel(Long trackerId, Long labelId)
    {
        IssueLabel label = issueLabelDAO.getIssueLabelForId(labelId);

        if (label == null || !label.getIssueTracker().getId().equals(trackerId)) {
            throw new IllegalArgumentException("Label not found");
        }

        userScope.requireAccess(label.getIssueTracker().getProject());

        return label;
    }

    private IssueAsset buildAsset(MultipartFile file, Issue issue) throws IOException
    {
        IssueAsset asset = new IssueAsset();
        asset.setIssue(issue);
        asset.setFileName(file.getOriginalFilename());
        asset.setContentType(file.getContentType());
        asset.setContent(file.getBytes());
        asset.setFileSize(file.getSize());
        asset.setCreatedAt(new Date());
        asset.setUploadedByUser(currentUser());
        return asset;
    }

    private User currentUser()
    {
        Object principal = SecurityContextHolder.getContext().getAuthentication() != null
                ? SecurityContextHolder.getContext().getAuthentication().getPrincipal()
                : null;

        return principal instanceof User ? (User) principal : null;
    }
}
