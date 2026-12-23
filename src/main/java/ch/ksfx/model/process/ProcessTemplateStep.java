package ch.ksfx.model.process;

import ch.ksfx.model.Agent;
import ch.ksfx.model.Project;
import ch.ksfx.model.issues.Issue;
import ch.ksfx.model.issues.IssueTracker;
import ch.ksfx.model.user.User;
import jakarta.persistence.*;
import java.util.Date;
import java.util.List;

/** One step of a template. parallel = runs alongside the previous step (same stage); rejectToPosition = where a rejected approval sends the case back to. */
@Entity
@Table(name = "process_template_step")
public class ProcessTemplateStep
{
    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private Long id;
    @ManyToOne
    @JoinColumn(name = "template_id")
    private ProcessTemplate template;
    @Column(name = "position")
    private int position;
    private String name;
    @Enumerated(EnumType.STRING)
    private ProcessStepType stepType;
    @ManyToOne
    @JoinColumn(name = "role_id")
    private ProcessRole role;
    private int durationDays;
    private boolean parallel;
    private String approvalsRequired;
    private boolean fourEyes;
    private Integer rejectToPosition;
    private boolean agentsMayApprove;
    @Lob
    private String instructions;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public ProcessTemplate getTemplate() { return template; }
    public void setTemplate(ProcessTemplate template) { this.template = template; }
    public int getPosition() { return position; }
    public void setPosition(int position) { this.position = position; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public ProcessStepType getStepType() { return stepType; }
    public void setStepType(ProcessStepType stepType) { this.stepType = stepType; }
    public ProcessRole getRole() { return role; }
    public void setRole(ProcessRole role) { this.role = role; }
    public int getDurationDays() { return durationDays; }
    public void setDurationDays(int durationDays) { this.durationDays = durationDays; }
    public boolean getParallel() { return parallel; }
    public void setParallel(boolean parallel) { this.parallel = parallel; }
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
}
