package ch.ksfx.model;

import jakarta.persistence.*;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.Date;

/**
 * Groups {@link Agent}s that share a workspace root folder (and optionally shared resources
 * within it). An Agent's assignment to an Project is optional.
 */
@Entity
@Table(name = "project")
public class Project
{
    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private Long id;
    @Column(name = "is_default")
    private boolean defaultProject = false;
    @Column(name = "is_admin")
    private boolean adminProject = false;
    @Lob
    @Column(name = "dashboard_content")
    private String dashboardContent;

    @NotNull
    @Size(min = 2, max = 200)
    @NotEmpty
    private String name;
    private String description;
    private Date createdAt;

    // Middle tier of the system-prompt hierarchy (hardcoded platform boilerplate -> this ->
    // Agent.systemPrompt), see AgentTurnService.buildAutoAppendedSystemPrompt. Optional,
    // like Agent.systemPrompt - a project with none set contributes nothing, same as today.
    @Lob
    private String systemPrompt;

    // Docker isolation is opt-in and off by default - see AgenticDockerService. When disabled (the
    // default), none of the other docker* fields are ever populated or read, and AgentTurnService
    // spawns the claude CLI directly on the host exactly as for a project with isolation never touched.
    private boolean dockerIsolationEnabled = false;
    private String dockerContainerName;
    private DockerContainerStatus dockerContainerStatus = DockerContainerStatus.NOT_CREATED;
    private Date dockerContainerLastCheckedAt;

    // Set when a logo is uploaded, NULL without one (image in ProjectLogo / project_logo).
    private Date logoUpdatedAt;

    // The account this workspace is billed to (ksfxuser.id) - see AiBillingService. Several
    // workspaces of one account share its AI budget. Only the platform administrator sets it.
    private Long billingUserId;

    public Long getBillingUserId()
    {
        return billingUserId;
    }

    public void setBillingUserId(Long billingUserId)
    {
        this.billingUserId = billingUserId;
    }

    public Long getId()
    {
        return id;
    }

    public void setId(Long id)
    {
        this.id = id;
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

    public Date getCreatedAt()
    {
        return createdAt;
    }

    public void setCreatedAt(Date createdAt)
    {
        this.createdAt = createdAt;
    }

    public boolean getDockerIsolationEnabled()
    {
        return dockerIsolationEnabled;
    }

    public void setDockerIsolationEnabled(boolean dockerIsolationEnabled)
    {
        this.dockerIsolationEnabled = dockerIsolationEnabled;
    }

    public String getDockerContainerName()
    {
        return dockerContainerName;
    }

    public void setDockerContainerName(String dockerContainerName)
    {
        this.dockerContainerName = dockerContainerName;
    }

    public DockerContainerStatus getDockerContainerStatus()
    {
        return dockerContainerStatus;
    }

    public void setDockerContainerStatus(DockerContainerStatus dockerContainerStatus)
    {
        this.dockerContainerStatus = dockerContainerStatus;
    }

    public Date getDockerContainerLastCheckedAt()
    {
        return dockerContainerLastCheckedAt;
    }

    public void setDockerContainerLastCheckedAt(Date dockerContainerLastCheckedAt)
    {
        this.dockerContainerLastCheckedAt = dockerContainerLastCheckedAt;
    }

    /**
     * The project the migration created and attached all pre-existing, project-less content to;
     * the fallback for everything created without an explicit project and the one project that can
     * never be deleted (see ProjectController#delete). Exactly one row has this set.
     */
    public boolean getDefaultProject()
    {
        return defaultProject;
    }

    public void setDefaultProject(boolean defaultProject)
    {
        this.defaultProject = defaultProject;
    }

    /**
     * Agents of an admin project may read and write every project's wikis and trackers and may
     * message every agent; agents of ordinary projects are confined to their own project (see
     * AgentScope). Decided 2026-10-10 (concept, Q6).
     */
    public boolean getAdminProject()
    {
        return adminProject;
    }

    public void setAdminProject(boolean adminProject)
    {
        this.adminProject = adminProject;
    }

    /** The project's dashboard (HTML), shown at /dashboard/ while this is the current project; edited via Admin > Dashboard Manager. Was one global Generic Data Store entry before phase 3. */
    public String getDashboardContent()
    {
        return dashboardContent;
    }

    public void setDashboardContent(String dashboardContent)
    {
        this.dashboardContent = dashboardContent;
    }

    public Date getLogoUpdatedAt()
    {
        return logoUpdatedAt;
    }

    public void setLogoUpdatedAt(Date logoUpdatedAt)
    {
        this.logoUpdatedAt = logoUpdatedAt;
    }

    public boolean getHasLogo()
    {
        return logoUpdatedAt != null;
    }

    /** Versioned URL of the logo (cacheable for good - a new upload changes the version). */
    public String getLogoUrl()
    {
        return logoUpdatedAt == null ? null : "/agentic/projects/" + id + "/logo?v=" + logoUpdatedAt.getTime();
    }
}
