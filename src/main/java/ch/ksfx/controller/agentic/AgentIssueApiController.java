package ch.ksfx.controller.agentic;

import org.springframework.web.bind.annotation.RequestParam;
import ch.ksfx.model.issues.IssueTracker;
import ch.ksfx.model.Project;
import ch.ksfx.services.issues.IssueAssigneeService;
import ch.ksfx.services.project.AgentScope;
import ch.ksfx.dao.AgentDAO;
import ch.ksfx.dao.IssueAssetDAO;
import ch.ksfx.dao.IssueCommentDAO;
import ch.ksfx.dao.IssueDAO;
import ch.ksfx.dao.IssueTrackerDAO;
import ch.ksfx.dao.user.UserDAO;
import ch.ksfx.model.Agent;
import ch.ksfx.model.issues.*;
import ch.ksfx.model.user.User;
import ch.ksfx.services.issues.IssueService;
import ch.ksfx.services.issues.IssuePlanningService;
import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Lets an agent do everything the Issues web UI can - list/read/create/update issues, comment,
 * upload assets - using its own bearer token (see Agent.apiToken): same inline-bearer pattern as
 * AgentWikiApiController and friends, and the same decisive property: the authenticated token alone
 * decides attribution (createdByAgent on issues/comments/uploads), never the request body.
 *
 * Conveniences mirroring the wiki API: labels are addressed by NAME (auto-created with a neutral
 * color if unknown - see IssueService), and assignees by "user:{id}"/"agent:{id}" strings with a
 * discovery endpoint ({@link #assignees}) listing both kinds, so an agent can assign work to a
 * human or a fellow agent without knowing KSFX-internal ids in advance.
 */
@RestController
@RequestMapping("/agentic/api/issues")
public class AgentIssueApiController
{
    @org.springframework.beans.factory.annotation.Autowired
    private IssueAssigneeService issueAssigneeService;

    private final AgentDAO agentDAO;
    private final IssueTrackerDAO issueTrackerDAO;
    private final IssueDAO issueDAO;
    private final IssueCommentDAO issueCommentDAO;
    private final IssueAssetDAO issueAssetDAO;
    private final IssueService issueService;
    private final UserDAO userDAO;

    @org.springframework.beans.factory.annotation.Autowired
    private IssuePlanningService issuePlanningService;

    public AgentIssueApiController(AgentDAO agentDAO, IssueTrackerDAO issueTrackerDAO, IssueDAO issueDAO,
                                    IssueCommentDAO issueCommentDAO, IssueAssetDAO issueAssetDAO,
                                    IssueService issueService, UserDAO userDAO)
    {
        this.agentDAO = agentDAO;
        this.issueTrackerDAO = issueTrackerDAO;
        this.issueDAO = issueDAO;
        this.issueCommentDAO = issueCommentDAO;
        this.issueAssetDAO = issueAssetDAO;
        this.issueService = issueService;
        this.userDAO = userDAO;
    }

    @GetMapping("/trackers")
    public ResponseEntity<?> trackers(HttpServletRequest request)
    {
        Agent agent = authenticate(request);

        if (agent == null) {
            return unauthorized();
        }

        List<TrackerDto> trackers = new ArrayList<>();

        for (IssueTracker tracker : issueTrackerDAO.getAllIssueTrackers()) {
            if (!AgentScope.canAccess(agent, tracker.getProject())) {
                continue;
            }

            TrackerDto dto = new TrackerDto();
            dto.id = tracker.getId();
            dto.name = tracker.getName();
            trackers.add(dto);
        }

        return ResponseEntity.ok(trackers);
    }

    /** Who can be assigned - both humans and agents, in the same "user:{id}"/"agent:{id}" form the write endpoints accept. */
    @GetMapping("/assignees")
    public ResponseEntity<?> assignees(HttpServletRequest request, @RequestParam(required = false) Long trackerId)
    {
        Agent caller = authenticate(request);

        if (caller == null) {
            return unauthorized();
        }

        // ?trackerId= - candidates for that tracker's project (the precise answer). Without it: the
        // caller's own project. Same rule as the issue form (IssueAssigneeService, issues #15/#16):
        // project members and agents that can work on the project, sorted by name.
        Project project = caller.getProject();

        if (trackerId != null) {
            IssueTracker tracker = issueTrackerDAO.getIssueTrackerForId(trackerId);

            if (tracker == null || !AgentScope.canAccess(caller, tracker.getProject())) {
                return ResponseEntity.status(HttpStatus.NOT_FOUND).body(errorBody("No tracker with that id."));
            }

            project = tracker.getProject();
        }

        List<AssigneeDto> assignees = new ArrayList<>();

        if (project == null) {
            return ResponseEntity.ok(assignees);
        }

        for (User user : issueAssigneeService.userCandidates(project)) {
            AssigneeDto dto = new AssigneeDto();
            dto.assignee = "user:" + user.getId();
            dto.name = user.getUsername();
            dto.type = "user";
            assignees.add(dto);
        }

        for (Agent agent : issueAssigneeService.agentCandidates(project, null)) {
            AssigneeDto dto = new AssigneeDto();
            dto.assignee = "agent:" + agent.getId();
            dto.name = agent.getName();
            dto.type = "agent";
            assignees.add(dto);
        }

        return ResponseEntity.ok(assignees);
    }

    /** {@code status} filter: open (default, = OPEN + IN_PROGRESS), closed, all. */
    @GetMapping("/{trackerId}/issues")
    public ResponseEntity<?> list(HttpServletRequest request, @PathVariable Long trackerId,
                                   @RequestParam(defaultValue = "open") String status)
    {
        Agent agent = authenticate(request);

        if (agent == null) {
            return unauthorized();
        }

        if (!accessible(agent, trackerId)) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(errorBody("No tracker with that id."));
        }

        if (issueTrackerDAO.getIssueTrackerForId(trackerId) == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(errorBody("No tracker with that id."));
        }

        List<IssueStatus> statuses;

        switch (status) {
            case "closed": statuses = Collections.singletonList(IssueStatus.CLOSED); break;
            case "all": statuses = null; break;
            default: statuses = Arrays.asList(IssueStatus.OPEN, IssueStatus.IN_PROGRESS);
        }

        List<IssueDto> issues = new ArrayList<>();

        for (Issue issue : issueDAO.getIssuesForTracker(trackerId, statuses)) {
            issues.add(toDto(issue, false));
        }

        return ResponseEntity.ok(issues);
    }

    @GetMapping("/{trackerId}/issue/{issueNumber}")
    public ResponseEntity<?> read(HttpServletRequest request, @PathVariable Long trackerId, @PathVariable Long issueNumber)
    {
        Agent agent = authenticate(request);

        if (agent == null) {
            return unauthorized();
        }

        if (!accessible(agent, trackerId)) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(errorBody("No tracker with that id."));
        }

        Issue issue = findIssue(trackerId, issueNumber);

        if (issue == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(errorBody("No issue with that number in this tracker."));
        }

        IssueDto dto = toDto(issue, true);
        dto.comments = new ArrayList<>();

        for (IssueComment comment : issueCommentDAO.getCommentsForIssue(issue.getId())) {
            CommentDto commentDto = new CommentDto();
            commentDto.commentId = comment.getId();
            commentDto.author = authorOf(comment.getCreatedByUser(), comment.getCreatedByAgent());
            commentDto.content = comment.getContent();
            commentDto.createdAt = comment.getCreatedAt();
            dto.comments.add(commentDto);
        }

        dto.attachments = new ArrayList<>();

        for (IssueAsset asset : issueAssetDAO.getAssetsForIssue(issue.getId())) {
            AttachmentDto attachmentDto = new AttachmentDto();
            attachmentDto.assetId = asset.getId();
            attachmentDto.fileName = asset.getFileName();
            attachmentDto.url = "/issues/assets/" + asset.getId();
            attachmentDto.apiUrl = "/agentic/api/issues/asset/" + asset.getId();
            dto.attachments.add(attachmentDto);
        }

        return ResponseEntity.ok(dto);
    }

    /** Create. Only {@code title} is required - everything else falls back to defaults (OPEN/MEDIUM, unassigned, no labels). */
    @PostMapping("/{trackerId}/issue")
    public ResponseEntity<?> create(HttpServletRequest request, @PathVariable Long trackerId, @RequestBody IssueDto body)
    {
        Agent agent = authenticate(request);

        if (agent == null) {
            return unauthorized();
        }

        if (!accessible(agent, trackerId)) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(errorBody("No tracker with that id."));
        }

        IssueTracker tracker = issueTrackerDAO.getIssueTrackerForId(trackerId);

        if (tracker == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(errorBody("No tracker with that id."));
        }

        if (isBlank(body.title)) {
            return ResponseEntity.badRequest().body(errorBody("title is required"));
        }

        Issue issue = new Issue();
        issue.setIssueTracker(tracker);
        issue.setCreatedAt(new Date());
        issue.setCreatedByAgent(agent);

        List<Issue> predecessors = new ArrayList<>();
        String error = resolvePredecessors(body, tracker, predecessors);

        if (error == null) {
            error = applyFields(issue, tracker, body, true);
        }

        if (error != null) {
            return ResponseEntity.badRequest().body(errorBody(error));
        }

        issueService.saveNewIssue(issue);
        String dependencyError = body.dependsOn == null ? null : issuePlanningService.replaceDependencies(issue, predecessors);

        if (dependencyError != null) {
            // the issue exists now - say so, so the agent does not create it twice
            return ResponseEntity.badRequest().body(errorBody("Issue #" + issue.getNumber() + " was created, but its dependencies were not set: " + dependencyError));
        }

        return ResponseEntity.ok(toDto(issue, false));
    }

    /**
     * Partial update - only fields present in the body change ({@code null} = leave as is), so an
     * agent can flip just the status without re-sending everything. Exception: {@code assignee}
     * uses "" (empty string) for "unassign", since null already means "don't touch".
     */
    @PostMapping("/{trackerId}/issue/{issueNumber}")
    public ResponseEntity<?> update(HttpServletRequest request, @PathVariable Long trackerId, @PathVariable Long issueNumber,
                                     @RequestBody IssueDto body)
    {
        Agent agent = authenticate(request);

        if (agent == null) {
            return unauthorized();
        }

        if (!accessible(agent, trackerId)) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(errorBody("No tracker with that id."));
        }

        Issue issue = findIssue(trackerId, issueNumber);

        if (issue == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(errorBody("No issue with that number in this tracker."));
        }

        List<Issue> predecessors = new ArrayList<>();
        String error = resolvePredecessors(body, issue.getIssueTracker(), predecessors);

        if (error == null) {
            error = applyFields(issue, issue.getIssueTracker(), body, false);
        }

        if (error == null && body.dependsOn != null) {
            error = issuePlanningService.replaceDependencies(issue, predecessors); // all or nothing, before the issue is saved
        }

        if (error != null) {
            return ResponseEntity.badRequest().body(errorBody(error));
        }

        issueService.touchAndSave(issue);

        return ResponseEntity.ok(toDto(issue, false));
    }

    @PostMapping("/{trackerId}/issue/{issueNumber}/comment")
    public ResponseEntity<?> comment(HttpServletRequest request, @PathVariable Long trackerId, @PathVariable Long issueNumber,
                                      @RequestBody CommentDto body)
    {
        Agent agent = authenticate(request);

        if (agent == null) {
            return unauthorized();
        }

        if (!accessible(agent, trackerId)) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(errorBody("No tracker with that id."));
        }

        Issue issue = findIssue(trackerId, issueNumber);

        if (issue == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(errorBody("No issue with that number in this tracker."));
        }

        if (isBlank(body.content)) {
            return ResponseEntity.badRequest().body(errorBody("content is required"));
        }

        IssueComment comment = new IssueComment();
        comment.setIssue(issue);
        comment.setContent(body.content);
        comment.setCreatedByAgent(agent);
        comment.setCreatedAt(new Date());
        issueCommentDAO.saveIssueComment(comment);

        issueService.touchAndSave(issue);

        CommentDto response = new CommentDto();
        response.commentId = comment.getId();
        response.author = agent.getName();
        response.content = comment.getContent();
        response.createdAt = comment.getCreatedAt();

        return ResponseEntity.ok(response);
    }

    /**
     * Same standalone-vs-attached split as the wiki asset endpoint: without target fields the
     * upload is a standalone/inline asset (embed URL); with {@code trackerId} + {@code issueNumber}
     * (both, since numbers only mean something within a tracker) it becomes that issue's
     * attachment. Numbers, not internal ids - agents never see internal issue ids anywhere else.
     */
    @PostMapping("/asset")
    public ResponseEntity<?> uploadAsset(HttpServletRequest request, @RequestParam("file") MultipartFile file,
                                          @RequestParam(required = false) Long trackerId,
                                          @RequestParam(required = false) Long issueNumber) throws IOException
    {
        Agent agent = authenticate(request);

        if (agent == null) {
            return unauthorized();
        }

        if (file.isEmpty()) {
            return ResponseEntity.badRequest().body(errorBody("file is required"));
        }

        if (trackerId != null && !accessible(agent, trackerId)) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(errorBody("No tracker with that id."));
        }

        if ((trackerId == null) != (issueNumber == null)) {
            return ResponseEntity.badRequest().body(errorBody("To attach to an issue, send BOTH trackerId and issueNumber."));
        }

        Issue issue = null;

        if (issueNumber != null) {
            issue = findIssue(trackerId, issueNumber);

            if (issue == null) {
                return ResponseEntity.status(HttpStatus.NOT_FOUND).body(errorBody("No issue with that number in that tracker."));
            }
        }

        IssueAsset asset = new IssueAsset();
        asset.setIssue(issue);
        asset.setFileName(file.getOriginalFilename());
        asset.setContentType(file.getContentType());
        asset.setContent(file.getBytes());
        asset.setFileSize(file.getSize());
        asset.setCreatedAt(new Date());
        asset.setUploadedByAgent(agent);
        issueAssetDAO.saveIssueAsset(asset);

        Map<String, Object> response = new HashMap<>();
        response.put("assetId", asset.getId());
        response.put("url", "/issues/assets/" + asset.getId());
        response.put("apiUrl", "/agentic/api/issues/asset/" + asset.getId());

        return ResponseEntity.ok(response);
    }

    /**
     * Download counterpart to {@link #uploadAsset} - until now agents could attach files but never
     * read one back: the {@code url} field points at the session-authenticated web route
     * (/issues/assets/{id}), which a bearer token can't pass. Same bytes/content type/filename as
     * the web route, just behind agent auth. No per-issue path segment on purpose: assets ids are
     * global (inline uploads aren't tied to an issue at all), matching how upload addresses them.
     */
    @GetMapping("/asset/{assetId}")
    public ResponseEntity<?> downloadAsset(HttpServletRequest request, @PathVariable Long assetId)
    {
        Agent agent = authenticate(request);

        if (agent == null) {
            return unauthorized();
        }

        IssueAsset asset = issueAssetDAO.getIssueAssetForId(assetId);

        if (asset != null && asset.getIssue() != null && !AgentScope.canAccess(agent, asset.getIssue().getIssueTracker().getProject())) {
            asset = null;
        }

        if (asset == null || asset.getContent() == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(errorBody("No asset with id " + assetId));
        }

        MediaType mediaType = asset.getContentType() != null
                ? MediaType.parseMediaType(asset.getContentType())
                : MediaType.APPLICATION_OCTET_STREAM;

        return ResponseEntity.ok()
                .contentType(mediaType)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + asset.getFileName() + "\"")
                .body(new ByteArrayResource(asset.getContent()));
    }

    /**
     * Applies the DTO's non-null fields onto the issue. {@code isCreate} controls whether absent
     * enum fields fall back to defaults (create) or stay untouched (update). Returns an error
     * message, or null on success.
     */
    private String applyFields(Issue issue, IssueTracker tracker, IssueDto body, boolean isCreate)
    {
        if (body.title != null) {
            if (body.title.trim().isEmpty()) {
                return "title must not be blank";
            }

            issue.setTitle(body.title.trim());
        }

        if (body.description != null) {
            issue.setDescription(body.description);
        }

        try {
            if (body.status != null) {
                issue.setStatus(IssueStatus.valueOf(body.status.toUpperCase()));
            } else if (isCreate) {
                issue.setStatus(IssueStatus.OPEN);
            }

            if (body.priority != null) {
                issue.setPriority(IssuePriority.valueOf(body.priority.toUpperCase()));
            } else if (isCreate) {
                issue.setPriority(IssuePriority.MEDIUM);
            }
        } catch (IllegalArgumentException e) {
            return "Invalid status or priority - status: OPEN/IN_PROGRESS/CLOSED, priority: LOW/MEDIUM/HIGH/CRITICAL";
        }

        if (body.labels != null) {
            issue.setLabels(issueService.resolveOrCreateLabelsByNames(tracker, body.labels));
        }

        String scheduleError = issuePlanningService.applySchedule(issue, body.startDate, body.dueDate, body.estimateDays == null ? null : String.valueOf(body.estimateDays), body.milestone);

        if (scheduleError != null) {
            return scheduleError;
        }


        if (body.assignee != null) {
            String currentAssignee = issue.getAssigneeUser() != null ? "user:" + issue.getAssigneeUser().getId()
                    : issue.getAssigneeAgent() != null ? "agent:" + issue.getAssigneeAgent().getId() : "";

            if (!body.assignee.equals(currentAssignee) && !issueAssigneeService.isAllowed(tracker.getProject(), body.assignee, null)) {
                return "Assignee not available in this project - see GET /agentic/api/issues/assignees?trackerId=" + tracker.getId();
            }

            if (body.assignee.isEmpty()) {
                issue.setAssigneeUser(null);
                issue.setAssigneeAgent(null);
            } else if (body.assignee.startsWith("user:")) {
                User user = userDAO.getUser(Long.valueOf(body.assignee.substring("user:".length())));

                if (user == null) {
                    return "Unknown user in assignee";
                }

                issue.setAssigneeUser(user);
                issue.setAssigneeAgent(null);
            } else if (body.assignee.startsWith("agent:")) {
                Agent assigneeAgent = agentDAO.getAgentForId(Long.valueOf(body.assignee.substring("agent:".length())));

                if (assigneeAgent == null) {
                    return "Unknown agent in assignee";
                }

                issue.setAssigneeAgent(assigneeAgent);
                issue.setAssigneeUser(null);
            } else {
                return "assignee must be \"user:{id}\", \"agent:{id}\" or \"\" - see GET /agentic/api/issues/assignees";
            }
        }

        return null;
    }

    /** Resolves body.dependsOn into {@code out}; returns an error message or null. */
    private String resolvePredecessors(IssueDto body, IssueTracker tracker, List<Issue> out)
    {
        if (body.dependsOn == null) {
            return null;
        }

        for (String reference : body.dependsOn) {
            Issue predecessor = issuePlanningService.resolveReference(reference, tracker);

            if (predecessor == null) {
                return "Unknown issue in dependsOn: \"" + reference + "\" - use \"12\" (same tracker) or \"trackerId:12\" (same project)";
            }

            out.add(predecessor);
        }

        return null;
    }

    private Issue findIssue(Long trackerId, Long issueNumber)
    {
        return issueDAO.getIssueForTrackerAndNumber(trackerId, issueNumber);
    }

    private IssueDto toDto(Issue issue, boolean withDescription)
    {
        IssueDto dto = new IssueDto();
        dto.number = issue.getNumber();
        dto.title = issue.getTitle();
        dto.status = issue.getStatus().name();
        dto.priority = issue.getPriority().name();
        dto.createdAt = issue.getCreatedAt();
        dto.updatedAt = issue.getUpdatedAt();
        dto.createdBy = authorOf(issue.getCreatedByUser(), issue.getCreatedByAgent());

        if (withDescription) {
            dto.description = issue.getDescription();
        }

        dto.labels = new ArrayList<>();

        if (issue.getLabels() != null) {
            for (IssueLabel label : issue.getLabels()) {
                dto.labels.add(label.getName());
            }
        }

        dto.startDate = issue.getStartDate() != null ? issue.getStartDate().toString() : null;
        dto.dueDate = issue.getDueDate() != null ? issue.getDueDate().toString() : null;
        dto.estimateDays = issue.getEstimateDays();
        dto.milestone = issue.getMilestone() ? Boolean.TRUE : null;
        dto.overdue = issue.isOverdue() ? Boolean.TRUE : null;

        if (issue.getId() != null) {
            List<String> dependsOn = new ArrayList<>();

            for (ch.ksfx.model.issues.IssueDependency dependency : issuePlanningService.predecessorsOf(issue)) {
                dependsOn.add(IssuePlanningService.referenceOf(dependency.getPredecessor(), issue.getIssueTracker()));
            }

            dto.dependsOn = dependsOn.isEmpty() ? null : dependsOn;
        }

        if (issue.getAssigneeUser() != null) {
            dto.assignee = "user:" + issue.getAssigneeUser().getId();
            dto.assigneeName = issue.getAssigneeUser().getUsername();
        } else if (issue.getAssigneeAgent() != null) {
            dto.assignee = "agent:" + issue.getAssigneeAgent().getId();
            dto.assigneeName = issue.getAssigneeAgent().getName();
        }

        return dto;
    }

    private String authorOf(User user, Agent agent)
    {
        if (agent != null) {
            return "agent:" + agent.getName();
        }

        return user != null ? user.getUsername() : null;
    }

    /** The project rule (AgentScope) applied to a tracker id - a tracker outside the agent's scope reads as "no such tracker". */
    private boolean accessible(Agent agent, Long trackerId)
    {
        IssueTracker tracker = issueTrackerDAO.getIssueTrackerForId(trackerId);

        return tracker != null && AgentScope.canAccess(agent, tracker.getProject());
    }

    private Agent authenticate(HttpServletRequest request)
    {
        String header = request.getHeader("Authorization");

        if (header == null || !header.startsWith("Bearer ")) {
            return null;
        }

        String token = header.substring("Bearer ".length()).trim();

        if (token.isEmpty()) {
            return null;
        }

        Agent agent = agentDAO.getAgentForApiToken(token);

        if (agent != null && agent.getEnabled()) {
            request.setAttribute(ch.ksfx.services.process.ProcessEngine.AGENT_ACTOR_ATTRIBUTE, agent.getId()); // who closed a process step
            return agent;
        }

        return null;
    }

    private boolean isBlank(String value)
    {
        return value == null || value.trim().isEmpty();
    }

    private ResponseEntity<?> unauthorized()
    {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(errorBody("Unauthorized"));
    }

    private Map<String, String> errorBody(String message)
    {
        return Collections.singletonMap("error", message);
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class TrackerDto
    {
        public Long id;
        public String name;
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class AssigneeDto
    {
        public String assignee;
        public String name;
        public String type;
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class IssueDto
    {
        public Long number;
        public String title;
        public String description;
        public String status;
        public String priority;
        public List<String> labels;
        public String assignee;
        public String assigneeName;
        public String createdBy;
        public Date createdAt;
        public Date updatedAt;
        // Planner: dates as YYYY-MM-DD ("" clears on update), estimateDays a number of days ("" clears); dependsOn = issue references "12" (same tracker) or "5:12" (tracker 5), replaces all.
        public String startDate;
        public String dueDate;
        public Object estimateDays;
        public Boolean milestone;
        public List<String> dependsOn;
        public Boolean overdue;
        public List<CommentDto> comments;
        public List<AttachmentDto> attachments;
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class CommentDto
    {
        public Long commentId;
        public String author;
        public String content;
        public Date createdAt;
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class AttachmentDto
    {
        public Long assetId;
        public String fileName;
        public String url;
        public String apiUrl;
    }
}
