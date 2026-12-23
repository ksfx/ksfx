package ch.ksfx.model.issues;

import jakarta.persistence.*;
import java.util.Date;

/** {@link #successor} starts after {@link #predecessor} ends - the planner's only dependency type. */
@Entity
@Table(name = "issue_dependency")
public class IssueDependency
{
    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private Long id;
    @ManyToOne
    @JoinColumn(name = "predecessor_id")
    private Issue predecessor;
    @ManyToOne
    @JoinColumn(name = "successor_id")
    private Issue successor;
    private Date createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Issue getPredecessor() { return predecessor; }
    public void setPredecessor(Issue predecessor) { this.predecessor = predecessor; }
    public Issue getSuccessor() { return successor; }
    public void setSuccessor(Issue successor) { this.successor = successor; }
    public Date getCreatedAt() { return createdAt; }
    public void setCreatedAt(Date createdAt) { this.createdAt = createdAt; }
}
