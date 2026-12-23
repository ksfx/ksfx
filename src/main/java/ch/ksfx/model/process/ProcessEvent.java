package ch.ksfx.model.process;

import ch.ksfx.model.Agent;
import ch.ksfx.model.Project;
import ch.ksfx.model.issues.Issue;
import ch.ksfx.model.issues.IssueTracker;
import ch.ksfx.model.user.User;
import jakarta.persistence.*;
import java.util.Date;
import java.util.List;

/** Append-only protocol line of a case - nothing in KSFX updates or deletes these (only deleting the case does). */
@Entity
@Table(name = "process_event")
public class ProcessEvent
{
    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private Long id;
    @ManyToOne
    @JoinColumn(name = "case_id")
    private ProcessCase processCase;
    private Long caseStepId;
    private String actorName;
    private boolean actorIsAgent;
    private String eventType;
    private String message;
    private Date createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public ProcessCase getProcessCase() { return processCase; }
    public void setProcessCase(ProcessCase processCase) { this.processCase = processCase; }
    public Long getCaseStepId() { return caseStepId; }
    public void setCaseStepId(Long caseStepId) { this.caseStepId = caseStepId; }
    public String getActorName() { return actorName; }
    public void setActorName(String actorName) { this.actorName = actorName; }
    public boolean getActorIsAgent() { return actorIsAgent; }
    public void setActorIsAgent(boolean actorIsAgent) { this.actorIsAgent = actorIsAgent; }
    public String getEventType() { return eventType; }
    public void setEventType(String eventType) { this.eventType = eventType; }
    public String getMessage() { return message; }
    public void setMessage(String message) { this.message = message; }
    public Date getCreatedAt() { return createdAt; }
    public void setCreatedAt(Date createdAt) { this.createdAt = createdAt; }
}
