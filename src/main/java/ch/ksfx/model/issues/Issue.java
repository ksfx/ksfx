package ch.ksfx.model.issues;

import ch.ksfx.model.Agent;
import ch.ksfx.model.user.User;

import jakarta.persistence.*;
import java.time.LocalDate;
import java.util.Date;
import java.util.List;

/**
 * One issue in an {@link IssueTracker} - GitHub-style, but deliberately without any versioning
 * (unlike WikiPage/WikiPageVersion): {@link #description} is edited in place, per the explicit
 * design decision when this was built.
 *
 * {@link #number} is the user-visible "#N", counting per TRACKER (GitHub semantics) - the first
 * cut displayed the global DB id instead, which was filed and fixed as KSFX issue #2 ("IDs in the
 * KSFX-Trackers are per Instance not per Project"). Assigned once at creation
 * (IssueService.saveNewIssue: max+1 within the tracker, with the (tracker, number) unique key as
 * the backstop against concurrent creates) and never changed; all web routes and the agent API
 * address issues by tracker + number, {@link #id} stays purely internal.
 *
 * Creator and assignee can each be a human OR an agent - same either/or pair-of-nullable-FKs
 * pattern as WikiPageVersion's editedByUser/editedByAgent: at most one of each pair is set, and
 * for API-created issues the creator comes strictly from the authenticated bearer token, never
 * the request body.
 */
@Entity
@Table(name = "issue")
public class Issue
{
    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private Long id;
    @ManyToOne
    @JoinColumn(name = "issue_tracker_id")
    private IssueTracker issueTracker;
    private Long number;
    private String title;
    @Lob
    private String description;
    @Enumerated(EnumType.STRING)
    private IssueStatus status = IssueStatus.OPEN;
    @Enumerated(EnumType.STRING)
    private IssuePriority priority = IssuePriority.MEDIUM;

    // Deliberately NOT initialized to an ArrayList: Ebean's enhanced load path casts the field to
    // its own BeanCollection when fetching the many-to-many, and a plain pre-initialized ArrayList
    // makes every fetch("labels") query blow up with a ClassCastException. Callers must null-guard
    // (Thymeleaf's th:each already treats null as empty).
    @ManyToMany
    @JoinTable(name = "issue_issue_label",
            joinColumns = @JoinColumn(name = "issue_id"),
            inverseJoinColumns = @JoinColumn(name = "issue_label_id"))
    private List<IssueLabel> labels;
    @ManyToOne
    @JoinColumn(name = "assignee_user_id")
    private User assigneeUser;
    @ManyToOne
    @JoinColumn(name = "assignee_agent_id")
    private Agent assigneeAgent;
    @ManyToOne
    @JoinColumn(name = "created_by_user_id")
    private User createdByUser;
    @ManyToOne
    @JoinColumn(name = "created_by_agent_id")
    private Agent createdByAgent;
    private Date createdAt;
    private Date updatedAt;

    // Planner (KSFX issue #23): day precision; a milestone has only dueDate. See IssuePlanningService.
    private LocalDate startDate;
    private LocalDate dueDate;
    private Integer estimateDays;
    private boolean milestone;

    public Long getId()
    {
        return id;
    }

    public void setId(Long id)
    {
        this.id = id;
    }

    public IssueTracker getIssueTracker()
    {
        return issueTracker;
    }

    public void setIssueTracker(IssueTracker issueTracker)
    {
        this.issueTracker = issueTracker;
    }

    public Long getNumber()
    {
        return number;
    }

    public void setNumber(Long number)
    {
        this.number = number;
    }

    public String getTitle()
    {
        return title;
    }

    public void setTitle(String title)
    {
        this.title = title;
    }

    public String getDescription()
    {
        return description;
    }

    public void setDescription(String description)
    {
        this.description = description;
    }

    public IssueStatus getStatus()
    {
        return status;
    }

    public void setStatus(IssueStatus status)
    {
        this.status = status;
    }

    public IssuePriority getPriority()
    {
        return priority;
    }

    public void setPriority(IssuePriority priority)
    {
        this.priority = priority;
    }

    public List<IssueLabel> getLabels()
    {
        return labels;
    }

    public void setLabels(List<IssueLabel> labels)
    {
        this.labels = labels;
    }

    public User getAssigneeUser()
    {
        return assigneeUser;
    }

    public void setAssigneeUser(User assigneeUser)
    {
        this.assigneeUser = assigneeUser;
    }

    public Agent getAssigneeAgent()
    {
        return assigneeAgent;
    }

    public void setAssigneeAgent(Agent assigneeAgent)
    {
        this.assigneeAgent = assigneeAgent;
    }

    public User getCreatedByUser()
    {
        return createdByUser;
    }

    public void setCreatedByUser(User createdByUser)
    {
        this.createdByUser = createdByUser;
    }

    public Agent getCreatedByAgent()
    {
        return createdByAgent;
    }

    public void setCreatedByAgent(Agent createdByAgent)
    {
        this.createdByAgent = createdByAgent;
    }

    public Date getCreatedAt()
    {
        return createdAt;
    }

    public void setCreatedAt(Date createdAt)
    {
        this.createdAt = createdAt;
    }

    public Date getUpdatedAt()
    {
        return updatedAt;
    }

    public void setUpdatedAt(Date updatedAt)
    {
        this.updatedAt = updatedAt;
    }

    public LocalDate getStartDate() { return startDate; }
    public void setStartDate(LocalDate startDate) { this.startDate = startDate; }
    public LocalDate getDueDate() { return dueDate; }
    public void setDueDate(LocalDate dueDate) { this.dueDate = dueDate; }
    public Integer getEstimateDays() { return estimateDays; }
    public void setEstimateDays(Integer estimateDays) { this.estimateDays = estimateDays; }
    public boolean getMilestone() { return milestone; }
    public void setMilestone(boolean milestone) { this.milestone = milestone; }

    /** Has a date the planner can place it on. */
    public boolean isScheduled()
    {
        return dueDate != null || startDate != null;
    }

    /** Open (not closed) and past its due date. */
    public boolean isOverdue()
    {
        return dueDate != null && status != IssueStatus.CLOSED && dueDate.isBefore(LocalDate.now());
    }
}
