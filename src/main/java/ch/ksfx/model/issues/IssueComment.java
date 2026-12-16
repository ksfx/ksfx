package ch.ksfx.model.issues;

import ch.ksfx.model.Agent;
import ch.ksfx.model.user.User;

import jakarta.persistence.*;
import java.util.Date;

/**
 * One comment on an {@link Issue} - markdown content, human or agent author (same either/or
 * attribution pattern as the issue itself), no versioning: append and delete only.
 */
@Entity
@Table(name = "issue_comment")
public class IssueComment
{
    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private Long id;
    @ManyToOne
    @JoinColumn(name = "issue_id")
    private Issue issue;
    @Lob
    private String content;
    @ManyToOne
    @JoinColumn(name = "created_by_user_id")
    private User createdByUser;
    @ManyToOne
    @JoinColumn(name = "created_by_agent_id")
    private Agent createdByAgent;
    private Date createdAt;

    public Long getId()
    {
        return id;
    }

    public void setId(Long id)
    {
        this.id = id;
    }

    public Issue getIssue()
    {
        return issue;
    }

    public void setIssue(Issue issue)
    {
        this.issue = issue;
    }

    public String getContent()
    {
        return content;
    }

    public void setContent(String content)
    {
        this.content = content;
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
}
