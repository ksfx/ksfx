package ch.ksfx.model;

import ch.ksfx.model.user.User;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.util.Date;

/**
 * A user's membership in a project at a level (READER / WRITER / OWNER). One row per user and
 * project. Instance administration is NOT a membership but the ADMIN role on the user (see
 * UserScope). Managed only by instance administrators (concept, Q2).
 */
@Entity
@Table(name = "project_membership")
public class ProjectMembership
{
    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private Long id;
    @ManyToOne
    @JoinColumn(name = "user_id")
    private User user;
    @ManyToOne
    @JoinColumn(name = "project_id")
    private Project project;
    @Enumerated(EnumType.STRING)
    @Column(name = "level")
    private ProjectMembershipLevel level = ProjectMembershipLevel.WRITER;
    private Date createdAt;

    public Long getId()
    {
        return id;
    }

    public void setId(Long id)
    {
        this.id = id;
    }

    public User getUser()
    {
        return user;
    }

    public void setUser(User user)
    {
        this.user = user;
    }

    public Project getProject()
    {
        return project;
    }

    public void setProject(Project project)
    {
        this.project = project;
    }

    public ProjectMembershipLevel getLevel()
    {
        return level;
    }

    public void setLevel(ProjectMembershipLevel level)
    {
        this.level = level;
    }

    public Date getCreatedAt()
    {
        return createdAt;
    }

    public void setCreatedAt(Date createdAt)
    {
        this.createdAt = createdAt;
    }
}
