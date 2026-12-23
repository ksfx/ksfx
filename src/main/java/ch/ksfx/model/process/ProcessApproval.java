package ch.ksfx.model.process;

import ch.ksfx.model.Agent;
import ch.ksfx.model.Project;
import ch.ksfx.model.issues.Issue;
import ch.ksfx.model.issues.IssueTracker;
import ch.ksfx.model.user.User;
import jakarta.persistence.*;
import java.util.Date;
import java.util.List;

/** One decision on an approval step, per round (a rejected and repeated step starts a new round). */
@Entity
@Table(name = "process_approval")
public class ProcessApproval
{
    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private Long id;
    @ManyToOne
    @JoinColumn(name = "case_step_id")
    private ProcessCaseStep caseStep;
    @Column(name = "round")
    private int round;
    @ManyToOne
    @JoinColumn(name = "user_id")
    private User user;
    @ManyToOne
    @JoinColumn(name = "agent_id")
    private Agent agent;
    private String userName;
    private String decision;
    private String comment;
    private Date createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public ProcessCaseStep getCaseStep() { return caseStep; }
    public void setCaseStep(ProcessCaseStep caseStep) { this.caseStep = caseStep; }
    public int getRound() { return round; }
    public void setRound(int round) { this.round = round; }
    public User getUser() { return user; }
    public void setUser(User user) { this.user = user; }
    public Agent getAgent() { return agent; }
    public void setAgent(Agent agent) { this.agent = agent; }
    public String getUserName() { return userName; }
    public void setUserName(String userName) { this.userName = userName; }
    public String getDecision() { return decision; }
    public void setDecision(String decision) { this.decision = decision; }
    public String getComment() { return comment; }
    public void setComment(String comment) { this.comment = comment; }
    public Date getCreatedAt() { return createdAt; }
    public void setCreatedAt(Date createdAt) { this.createdAt = createdAt; }
}
