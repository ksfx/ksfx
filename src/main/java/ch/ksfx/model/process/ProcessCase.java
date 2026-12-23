package ch.ksfx.model.process;

import ch.ksfx.model.Agent;
import ch.ksfx.model.Project;
import ch.ksfx.model.issues.Issue;
import ch.ksfx.model.issues.IssueTracker;
import ch.ksfx.model.user.User;
import jakarta.persistence.*;
import java.util.Date;
import java.util.List;

/** A running (or finished) instance of a template - see ProcessEngine. */
@Entity
@Table(name = "process_case")
public class ProcessCase
{
    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private Long id;
    @ManyToOne
    @JoinColumn(name = "project_id")
    private Project project;
    @ManyToOne
    @JoinColumn(name = "template_id")
    private ProcessTemplate template;
    private String templateName;
    @ManyToOne
    @JoinColumn(name = "tracker_id")
    private IssueTracker tracker;
    private String title;
    @Enumerated(EnumType.STRING)
    private ProcessCaseStatus status;
    @Lob
    private String fieldValues;
    @ManyToOne
    @JoinColumn(name = "started_by_user_id")
    private User startedByUser;
    @ManyToOne
    @JoinColumn(name = "started_by_agent_id")
    private Agent startedByAgent;
    private Date startedAt;
    private Date completedAt;
    @OneToMany(mappedBy = "processCase", cascade = CascadeType.ALL)
    @OrderBy("position")
    private List<ProcessCaseStep> steps;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Project getProject() { return project; }
    public void setProject(Project project) { this.project = project; }
    public ProcessTemplate getTemplate() { return template; }
    public void setTemplate(ProcessTemplate template) { this.template = template; }
    public String getTemplateName() { return templateName; }
    public void setTemplateName(String templateName) { this.templateName = templateName; }
    public IssueTracker getTracker() { return tracker; }
    public void setTracker(IssueTracker tracker) { this.tracker = tracker; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public ProcessCaseStatus getStatus() { return status; }
    public void setStatus(ProcessCaseStatus status) { this.status = status; }
    public String getFieldValues() { return fieldValues; }
    public void setFieldValues(String fieldValues) { this.fieldValues = fieldValues; }
    public User getStartedByUser() { return startedByUser; }
    public void setStartedByUser(User startedByUser) { this.startedByUser = startedByUser; }
    public Agent getStartedByAgent() { return startedByAgent; }
    public void setStartedByAgent(Agent startedByAgent) { this.startedByAgent = startedByAgent; }
    public Date getStartedAt() { return startedAt; }
    public void setStartedAt(Date startedAt) { this.startedAt = startedAt; }
    public Date getCompletedAt() { return completedAt; }
    public void setCompletedAt(Date completedAt) { this.completedAt = completedAt; }
    public List<ProcessCaseStep> getSteps() { return steps; }
    public void setSteps(List<ProcessCaseStep> steps) { this.steps = steps; }
}
