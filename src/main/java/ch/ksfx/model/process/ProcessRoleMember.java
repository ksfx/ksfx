package ch.ksfx.model.process;

import ch.ksfx.model.Agent;
import ch.ksfx.model.Project;
import ch.ksfx.model.issues.Issue;
import ch.ksfx.model.issues.IssueTracker;
import ch.ksfx.model.user.User;
import jakarta.persistence.*;
import java.util.Date;
import java.util.List;

/** A human or agent holding a role. The order (position) is the order of responsibility: a task goes to the first available member, so whoever comes later stands in for those before. */
@Entity
@Table(name = "process_role_member")
public class ProcessRoleMember
{
    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private Long id;
    @ManyToOne
    @JoinColumn(name = "role_id")
    private ProcessRole role;
    @ManyToOne
    @JoinColumn(name = "user_id")
    private User user;
    @ManyToOne
    @JoinColumn(name = "agent_id")
    private Agent agent;
    private boolean absent;
    @Column(name = "position")
    private int position;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public ProcessRole getRole() { return role; }
    public void setRole(ProcessRole role) { this.role = role; }
    public User getUser() { return user; }
    public void setUser(User user) { this.user = user; }
    public Agent getAgent() { return agent; }
    public void setAgent(Agent agent) { this.agent = agent; }
    public boolean getAbsent() { return absent; }
    public void setAbsent(boolean absent) { this.absent = absent; }
    public int getPosition() { return position; }
    public void setPosition(int position) { this.position = position; }
}
