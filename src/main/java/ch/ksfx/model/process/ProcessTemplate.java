package ch.ksfx.model.process;

import ch.ksfx.model.Agent;
import ch.ksfx.model.Project;
import ch.ksfx.model.issues.Issue;
import ch.ksfx.model.issues.IssueTracker;
import ch.ksfx.model.user.User;
import jakarta.persistence.*;
import java.util.Date;
import java.util.List;

/** A reusable process: ordered steps (consecutive steps flagged parallel form one stage), the tracker its step issues go to and the fields a case asks for (JSON list of ProcessField). */
@Entity
@Table(name = "process_template")
public class ProcessTemplate
{
    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private Long id;
    @ManyToOne
    @JoinColumn(name = "project_id")
    private Project project;
    private String name;
    private String description;
    @ManyToOne
    @JoinColumn(name = "tracker_id")
    private IssueTracker tracker;
    @Lob
    private String fields;
    private String createdBy;
    private Date createdAt;
    private Date updatedAt;
    @OneToMany(mappedBy = "template", cascade = CascadeType.ALL)
    @OrderBy("position")
    private List<ProcessTemplateStep> steps;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Project getProject() { return project; }
    public void setProject(Project project) { this.project = project; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public IssueTracker getTracker() { return tracker; }
    public void setTracker(IssueTracker tracker) { this.tracker = tracker; }
    public String getFields() { return fields; }
    public void setFields(String fields) { this.fields = fields; }
    public String getCreatedBy() { return createdBy; }
    public void setCreatedBy(String createdBy) { this.createdBy = createdBy; }
    public Date getCreatedAt() { return createdAt; }
    public void setCreatedAt(Date createdAt) { this.createdAt = createdAt; }
    public Date getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Date updatedAt) { this.updatedAt = updatedAt; }
    public List<ProcessTemplateStep> getSteps() { return steps; }
    public void setSteps(List<ProcessTemplateStep> steps) { this.steps = steps; }
}
