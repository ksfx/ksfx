package ch.ksfx.model;

import jakarta.persistence.*;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.Date;

/**
 * A named agent, backed by a headless Claude Code CLI session. {@link #workspacePath} is the
 * per-agent directory the CLI process runs in; {@link #claudeSessionId} is the CLI's own session
 * id, captured after the first turn and passed via --resume on subsequent turns.
 */
@Entity
@Table(name = "agent")
public class Agent
{
    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private Long id;
    @ManyToOne
    @JoinColumn(name = "project_id")
    private Project project;
    @ManyToOne
    @JoinColumn(name = "agentic_access_id")
    private AgenticAccess agenticAccess;
    @ManyToOne
    @JoinColumn(name = "agent_unit_id")
    private AgentUnit agentUnit;

    @NotNull
    @Size(min = 2, max = 200)
    @NotEmpty
    private String name;
    private String description;
    @Lob
    private String systemPrompt;
    private String claudeSessionId;
    private String workspacePath;
    private String permissionMode;
    private String model;
    private String apiToken;
    private boolean enabled = true;
    private Date createdAt;

    public Long getId()
    {
        return id;
    }

    public void setId(Long id)
    {
        this.id = id;
    }

    public Project getProject()
    {
        return project;
    }

    public void setProject(Project project)
    {
        this.project = project;
    }

    /**
     * The access (account) this agent runs on; null = the project's default access. An access of
     * another project (left over after the agent moved) is ignored the same way - see
     * AgenticAccessService.effectiveAccessFor.
     */
    public AgenticAccess getAgenticAccess()
    {
        return agenticAccess;
    }

    public void setAgenticAccess(AgenticAccess agenticAccess)
    {
        this.agenticAccess = agenticAccess;
    }

    /**
     * The unit this agent is shown in (sidebar group); null = none, listed on top. A unit of
     * another project (left over after a move) counts as none - see AgentUnitService.
     */
    public AgentUnit getAgentUnit()
    {
        return agentUnit;
    }

    public void setAgentUnit(AgentUnit agentUnit)
    {
        this.agentUnit = agentUnit;
    }

    public String getName()
    {
        return name;
    }

    public void setName(String name)
    {
        this.name = name;
    }

    public String getDescription()
    {
        return description;
    }

    public void setDescription(String description)
    {
        this.description = description;
    }

    public String getSystemPrompt()
    {
        return systemPrompt;
    }

    public void setSystemPrompt(String systemPrompt)
    {
        this.systemPrompt = systemPrompt;
    }

    public String getClaudeSessionId()
    {
        return claudeSessionId;
    }

    public void setClaudeSessionId(String claudeSessionId)
    {
        this.claudeSessionId = claudeSessionId;
    }

    public String getWorkspacePath()
    {
        return workspacePath;
    }

    public void setWorkspacePath(String workspacePath)
    {
        this.workspacePath = workspacePath;
    }

    /**
     * Overrides {@link ProjectAgenticSettings#getDefaultPermissionMode()} for this agent when set; blank/null
     * means "use the global default".
     */
    public String getPermissionMode()
    {
        return permissionMode;
    }

    public void setPermissionMode(String permissionMode)
    {
        this.permissionMode = permissionMode;
    }

    /**
     * Overrides {@link ProjectAgenticSettings#getDefaultModel()} for this agent when set; blank/null means
     * "use the global default" (which itself may be blank, meaning "use the CLI's own default").
     */
    public String getModel()
    {
        return model;
    }

    public void setModel(String model)
    {
        this.model = model;
    }

    /**
     * Bearer token for this agent's own /agentic/api/** calls (self-service scheduling). Generated
     * once at creation (or lazily backfilled for older rows); no rotation in v1.
     */
    public String getApiToken()
    {
        return apiToken;
    }

    public void setApiToken(String apiToken)
    {
        this.apiToken = apiToken;
    }

    public boolean getEnabled()
    {
        return enabled;
    }

    public void setEnabled(boolean enabled)
    {
        this.enabled = enabled;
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
