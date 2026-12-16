package ch.ksfx.model;

import jakarta.persistence.*;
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
    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private Long id;
    private String claudeCliPath = "claude";
    @Column(name = "codex_cli_path")
    private String codexCliPath;
    @Column(name = "gemini_cli_path")
    private String geminiCliPath;
    private String workspaceRoot;
    private boolean enabled = false;
    private String portLinkTemplate;
    @Column(name = "voice_enabled")
    private boolean voiceEnabled = false;
    @Enumerated(EnumType.STRING)
    @Column(name = "voice_auth_mode")
    private AgenticAuthMode voiceAuthMode = AgenticAuthMode.API_KEY;
    @Column(name = "voice_api_key")
    private String voiceApiKey;
    @Column(name = "voice_model")
    private String voiceModel;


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
    public String getCodexCliPath()
    {
        return codexCliPath;
    }

    public void setCodexCliPath(String codexCliPath)
    {
        this.codexCliPath = codexCliPath;
    }

    /** Path of the gemini CLI on the host (non-Docker agents of Gemini accesses); empty = "gemini" from the PATH. */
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
    public boolean getVoiceEnabled()
    {
        return voiceEnabled;
    }

    public void setVoiceEnabled(boolean voiceEnabled)
    {
        this.voiceEnabled = voiceEnabled;
    }

    /** API_KEY (Anthropic Console) or SETUP_TOKEN (`claude setup-token`) - a reusable credential; OAUTH has none. */
    public AgenticAuthMode getVoiceAuthMode()
    {
        return voiceAuthMode;
    }

    public void setVoiceAuthMode(AgenticAuthMode voiceAuthMode)
    {
        this.voiceAuthMode = voiceAuthMode;
    }

    public String getVoiceApiKey()
    {
        return voiceApiKey;
    }

    public void setVoiceApiKey(String voiceApiKey)
    {
        this.voiceApiKey = voiceApiKey;
    }

    /** Model for the cleanup; empty = VoiceCleanupService.DEFAULT_MODEL (a small, fast one). */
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
