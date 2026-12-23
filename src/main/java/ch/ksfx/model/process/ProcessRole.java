package ch.ksfx.model.process;

import ch.ksfx.model.Agent;
import ch.ksfx.model.Project;
import ch.ksfx.model.issues.Issue;
import ch.ksfx.model.issues.IssueTracker;
import ch.ksfx.model.user.User;
import jakarta.persistence.*;
import java.util.Date;
import java.util.List;

/** A responsibility inside a project ("Accounting", "Legal review") - steps are assigned to roles, the holder is resolved when a step becomes active. */
@Entity
@Table(name = "process_role")
public class ProcessRole
{
    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private Long id;
    @ManyToOne
    @JoinColumn(name = "project_id")
    private Project project;
    private String name;
    private String description;
    private Date createdAt;
    @OneToMany(mappedBy = "role", cascade = CascadeType.ALL)
    @OrderBy("position, id")
    private List<ProcessRoleMember> members;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Project getProject() { return project; }
    public void setProject(Project project) { this.project = project; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public Date getCreatedAt() { return createdAt; }
    public void setCreatedAt(Date createdAt) { this.createdAt = createdAt; }
    public List<ProcessRoleMember> getMembers() { return members; }
    public void setMembers(List<ProcessRoleMember> members) { this.members = members; }
}
