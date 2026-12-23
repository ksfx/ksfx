package ch.ksfx.model.process;

import ch.ksfx.model.Agent;
import ch.ksfx.model.Project;
import ch.ksfx.model.issues.Issue;
import ch.ksfx.model.issues.IssueTracker;
import ch.ksfx.model.user.User;
import jakarta.persistence.*;
import java.util.Date;
import java.util.List;

/** A step of a case, copied from the template at start. predecessors = comma separated positions of the steps it waits for (the case's own step graph). */
@Entity
@Table(name = "process_case_step")
public class ProcessCaseStep
{
    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private Long id;
    @ManyToOne
    @JoinColumn(name = "case_id")
    private ProcessCase processCase;
    @Column(name = "position")
    private int position;
    private String name;
    @Enumerated(EnumType.STRING)
    private ProcessStepType stepType;
    @ManyToOne
    @JoinColumn(name = "role_id")
    private ProcessRole role;
    private String roleName;
    private String predecessors;
    private String approvalsRequired;
    private boolean fourEyes;
    private Integer rejectToPosition;
    private boolean agentsMayApprove;
    @Lob
    private String instructions;
    @ManyToOne
    @JoinColumn(name = "issue_id")
    private Issue issue;
    @Enumerated(EnumType.STRING)
    private ProcessStepStatus status;
    @Column(name = "round")
    private int round;
    private Date activatedAt;
    private Date completedAt;
    @ManyToOne
    @JoinColumn(name = "completed_by_user_id")
    private User completedByUser;
    @ManyToOne
    @JoinColumn(name = "completed_by_agent_id")
    private Agent completedByAgent;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public ProcessCase getProcessCase() { return processCase; }
    public void setProcessCase(ProcessCase processCase) { this.processCase = processCase; }
    public int getPosition() { return position; }
    public void setPosition(int position) { this.position = position; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public ProcessStepType getStepType() { return stepType; }
    public void setStepType(ProcessStepType stepType) { this.stepType = stepType; }
    public ProcessRole getRole() { return role; }
    public void setRole(ProcessRole role) { this.role = role; }
    public String getRoleName() { return roleName; }
    public void setRoleName(String roleName) { this.roleName = roleName; }
    public String getPredecessors() { return predecessors; }
    public void setPredecessors(String predecessors) { this.predecessors = predecessors; }
    public String getApprovalsRequired() { return approvalsRequired; }
    public void setApprovalsRequired(String approvalsRequired) { this.approvalsRequired = approvalsRequired; }
    public boolean getFourEyes() { return fourEyes; }
    public void setFourEyes(boolean fourEyes) { this.fourEyes = fourEyes; }
    public boolean getAgentsMayApprove() { return agentsMayApprove; }
    public void setAgentsMayApprove(boolean agentsMayApprove) { this.agentsMayApprove = agentsMayApprove; }
    public Integer getRejectToPosition() { return rejectToPosition; }
    public void setRejectToPosition(Integer rejectToPosition) { this.rejectToPosition = rejectToPosition; }
    public String getInstructions() { return instructions; }
    public void setInstructions(String instructions) { this.instructions = instructions; }
    public Issue getIssue() { return issue; }
    public void setIssue(Issue issue) { this.issue = issue; }
    public ProcessStepStatus getStatus() { return status; }
    public void setStatus(ProcessStepStatus status) { this.status = status; }
    public int getRound() { return round; }
    public void setRound(int round) { this.round = round; }
    public Date getActivatedAt() { return activatedAt; }
    public void setActivatedAt(Date activatedAt) { this.activatedAt = activatedAt; }
    public Date getCompletedAt() { return completedAt; }
    public void setCompletedAt(Date completedAt) { this.completedAt = completedAt; }
    public User getCompletedByUser() { return completedByUser; }
    public void setCompletedByUser(User completedByUser) { this.completedByUser = completedByUser; }
    public Agent getCompletedByAgent() { return completedByAgent; }
    public void setCompletedByAgent(Agent completedByAgent) { this.completedByAgent = completedByAgent; }
}
