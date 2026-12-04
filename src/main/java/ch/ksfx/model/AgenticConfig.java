package ch.ksfx.model;

import javax.persistence.*;
import java.util.Date;

/**
 * Per-instance configuration for the "Agentic" feature - since the per-project split (concept
 * "Agentic settings per project") instance INFRASTRUCTURE only: workspace root, CLI path and the
 * global kill switch. Policy lives in {@link ProjectAgenticSettings}, accounts in {@link AgenticAccess}, both per project. The
 * moved DB columns still exist until the deferred drop changeset ships (rollback safety for the
 * previous jar) but are no longer mapped here. Exactly one row per instance.
 */
@Entity
@Table(name = "agentic_config")
public class AgenticConfig
{
    private Long id;
    private String claudeCliPath = "claude";
    private String codexCliPath;
    private String geminiCliPath;
    private String workspaceRoot;
    private boolean enabled = false;
    private String portLinkTemplate;
    private boolean voiceEnabled = false;
    private AgenticAuthMode voiceAuthMode = AgenticAuthMode.API_KEY;
    private String voiceApiKey;
    private String voiceModel;


    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    public Long getId()
    {
        return id;
    }

    public void setId(Long id)
    {
        this.id = id;
    }





    public String getClaudeCliPath()
    {
        return claudeCliPath;
    }

    public void setClaudeCliPath(String claudeCliPath)
    {
        this.claudeCliPath = claudeCliPath;
    }


    /** Path of the codex CLI on the host (non-Docker agents of Codex accesses); empty = "codex" from the PATH. */
    @Column(name = "codex_cli_path")
    public String getCodexCliPath()
    {
        return codexCliPath;
    }

    public void setCodexCliPath(String codexCliPath)
    {
        this.codexCliPath = codexCliPath;
    }

    /** Path of the gemini CLI on the host (non-Docker agents of Gemini accesses); empty = "gemini" from the PATH. */
    @Column(name = "gemini_cli_path")
    public String getGeminiCliPath()
    {
        return geminiCliPath;
    }

    public void setGeminiCliPath(String geminiCliPath)
    {
        this.geminiCliPath = geminiCliPath;
    }

    public String getWorkspaceRoot()
    {
        return workspaceRoot;
    }

    public void setWorkspaceRoot(String workspaceRoot)
    {
        this.workspaceRoot = workspaceRoot;
    }

    /** Breadcrumb port links template, e.g. https://p{port}.apps.example.com - empty = plain http://host:port (see ProjectPortsService). */
    public String getPortLinkTemplate()
    {
        return portLinkTemplate;
    }

    public void setPortLinkTemplate(String portLinkTemplate)
    {
        this.portLinkTemplate = portLinkTemplate;
    }

    public boolean getEnabled()
    {
        return enabled;
    }

    /**
     * Platform-wide voice access (VoiceCleanupService): one Claude credential, independent of the
     * agents' own accesses and providers, that cleans up dictated messages. Off, or unusable for any
     * reason, means the dictated text goes to the agent as the browser delivered it.
     */
    @Column(name = "voice_enabled")
    public boolean getVoiceEnabled()
    {
        return voiceEnabled;
    }

    public void setVoiceEnabled(boolean voiceEnabled)
    {
        this.voiceEnabled = voiceEnabled;
    }

    /** API_KEY (Anthropic Console) or SETUP_TOKEN (`claude setup-token`) - a reusable credential; OAUTH has none. */
    @Enumerated(EnumType.STRING)
    @Column(name = "voice_auth_mode")
    public AgenticAuthMode getVoiceAuthMode()
    {
        return voiceAuthMode;
    }

    public void setVoiceAuthMode(AgenticAuthMode voiceAuthMode)
    {
        this.voiceAuthMode = voiceAuthMode;
    }

    @Column(name = "voice_api_key")
    public String getVoiceApiKey()
    {
        return voiceApiKey;
    }

    public void setVoiceApiKey(String voiceApiKey)
    {
        this.voiceApiKey = voiceApiKey;
    }

    /** Model for the cleanup; empty = VoiceCleanupService.DEFAULT_MODEL (a small, fast one). */
    @Column(name = "voice_model")
    public String getVoiceModel()
    {
        return voiceModel;
    }

    public void setVoiceModel(String voiceModel)
    {
        this.voiceModel = voiceModel;
    }

    public void setEnabled(boolean enabled)
    {
        this.enabled = enabled;
    }














}
