package ch.ksfx.model;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.EnumType;
import javax.persistence.Enumerated;
import javax.persistence.GeneratedValue;
import javax.persistence.GenerationType;
import javax.persistence.Id;
import javax.persistence.JoinColumn;
import javax.persistence.JoinTable;
import javax.persistence.ManyToMany;
import javax.persistence.ManyToOne;
import javax.persistence.Table;
import javax.persistence.Transient;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.stream.Collectors;

/**
 * A secret of a project (token, password, key) - kept here instead of in chats and workspaces.
 * The name is also the environment variable an agent with access gets it as (ProjectSecretService).
 * Humans: OWNER and WRITER see and edit, READER sees (values too). Agents: see and use the ones
 * they have access to, create their own, change/delete only those. Value in plain text on purpose.
 */
@Entity
@Table(name = "project_secret")
public class ProjectSecret
{
    public enum AgentAccess { ALL, SELECTED, NONE }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne
    @JoinColumn(name = "project_id")
    private Project project;

    @Column(name = "name")
    private String name;

    @Column(name = "secret_value")
    private String value;

    @Column(name = "description")
    private String description;

    @Column(name = "service")
    private String service;

    @Column(name = "expires_at")
    private Date expiresAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "agent_access")
    private AgentAccess agentAccess = AgentAccess.ALL;

    /** The agents of a SELECTED secret. */
    @ManyToMany
    @JoinTable(name = "project_secret_agent",
            joinColumns = @JoinColumn(name = "project_secret_id"),
            inverseJoinColumns = @JoinColumn(name = "agent_id"))
    private List<Agent> agents = new ArrayList<>();

    /** Set when an agent created it - that agent may change and delete it. */
    @ManyToOne
    @JoinColumn(name = "created_by_agent_id")
    private Agent createdByAgent;

    @Column(name = "created_by")
    private String createdBy;

    @Column(name = "created_at")
    private Date createdAt;

    @Column(name = "updated_by")
    private String updatedBy;

    @Column(name = "updated_at")
    private Date updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Project getProject() { return project; }
    public void setProject(Project project) { this.project = project; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getValue() { return value; }
    public void setValue(String value) { this.value = value; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getService() { return service; }
    public void setService(String service) { this.service = service; }
    public Date getExpiresAt() { return expiresAt; }
    public void setExpiresAt(Date expiresAt) { this.expiresAt = expiresAt; }
    public AgentAccess getAgentAccess() { return agentAccess; }
    public void setAgentAccess(AgentAccess agentAccess) { this.agentAccess = agentAccess; }
    public List<Agent> getAgents() { return agents; }
    public void setAgents(List<Agent> agents) { this.agents = agents; }
    public Agent getCreatedByAgent() { return createdByAgent; }
    public void setCreatedByAgent(Agent createdByAgent) { this.createdByAgent = createdByAgent; }
    public String getCreatedBy() { return createdBy; }
    public void setCreatedBy(String createdBy) { this.createdBy = createdBy; }
    public Date getCreatedAt() { return createdAt; }
    public void setCreatedAt(Date createdAt) { this.createdAt = createdAt; }
    public String getUpdatedBy() { return updatedBy; }
    public void setUpdatedBy(String updatedBy) { this.updatedBy = updatedBy; }
    public Date getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Date updatedAt) { this.updatedAt = updatedAt; }

    /** Whether this agent gets the secret. */
    @Transient
    public boolean isAvailableTo(Agent agent)
    {
        if (agent == null || project == null || agent.getProject() == null || !project.getId().equals(agent.getProject().getId())) {
            return false;
        }

        switch (agentAccess) {
            case ALL:
                return true;
            case SELECTED:
                return agents.stream().anyMatch(a -> a.getId().equals(agent.getId()));
            default:
                return false;
        }
    }

    /** "all agents", "KD, Marky", "no agent" - for the lists. */
    @Transient
    public String getAgentAccessLabel()
    {
        switch (agentAccess) {
            case ALL:
                return "all agents";
            case SELECTED:
                return agents.isEmpty() ? "no agent selected" : agents.stream().map(Agent::getName).sorted().collect(Collectors.joining(", "));
            default:
                return "no agent";
        }
    }

    @Transient
    public boolean isExpired()
    {
        return expiresAt != null && expiresAt.before(new Date());
    }
}
