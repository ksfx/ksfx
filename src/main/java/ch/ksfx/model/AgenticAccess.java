package ch.ksfx.model;

import com.fasterxml.jackson.annotation.JsonIgnore;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.util.Date;

/**
 * One named account of a project (concept "Agentic accesses"): auth mode and key decide whose
 * Anthropic account a turn runs on. A project can hold several - "company API key", "Kejo's Max
 * subscription" - and each agent names the one it runs on (Agent.agenticAccess, required since
 * 2026-11-17 - there is no default access). Project-bound: managed by the project's OWNERs on its Agentic Settings
 * page, never shared across projects.
 *
 * Default model, default permission mode and the enabled switch live here too (since 2026-11-17,
 * before that per project): the model often follows the account, and switching one account off
 * stops exactly its agents. An agent's own model / permission mode still wins.
 *
 * The rate-limit snapshot lives here because it describes the account: captured from the CLI after
 * every turn that ran on this access. OAUTH accesses all use the host's one `claude login`, so two
 * OAUTH accesses are the same account under two names.
 */
@Entity
@Table(name = "agentic_access")
public class AgenticAccess
{
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne
    @JoinColumn(name = "project_id")
    private Project project;

    @Column(name = "name")
    private String name;

    /** Which agent CLI this account runs its agents on - see AgenticProvider. */
    @Enumerated(EnumType.STRING)
    @Column(name = "provider")
    private AgenticProvider provider = AgenticProvider.CLAUDE;

    @Enumerated(EnumType.STRING)
    @Column(name = "auth_mode")
    private AgenticAuthMode authMode = AgenticAuthMode.API_KEY;

    @Column(name = "api_key")
    private String apiKey;

    /** Model for agents on this access that set none themselves; empty = the provider's own default. */
    @Column(name = "default_model")
    private String defaultModel;

    /** Permission mode for agents on this access that set none themselves. */
    @Column(name = "default_permission_mode")
    private String defaultPermissionMode = "default";

    /** Switch per account: a disabled access runs no turns - its agents stop with a clear message. */
    @Column(name = "enabled")
    private boolean enabled = true;

    /**
     * An access KSFX itself provides and bills (see AiBillingService): offered to the workspaces
     * of entitled accounts, never editable or readable there. Set by the platform administrator.
     */
    @Column(name = "ksfx_provided")
    private boolean ksfxProvided = false;

    public boolean isKsfxProvided()
    {
        return ksfxProvided;
    }

    public void setKsfxProvided(boolean ksfxProvided)
    {
        this.ksfxProvided = ksfxProvided;
    }

    @Column(name = "claude_rate_limit_status")
    private String claudeRateLimitStatus;

    @Column(name = "claude_rate_limit_type")
    private String claudeRateLimitType;

    @Column(name = "claude_rate_limit_resets_at")
    private Date claudeRateLimitResetsAt;

    @Column(name = "claude_rate_limit_overage_status")
    private String claudeRateLimitOverageStatus;

    @Column(name = "claude_rate_limit_overage_resets_at")
    private Date claudeRateLimitOverageResetsAt;

    @Column(name = "claude_rate_limit_using_overage")
    private Boolean claudeRateLimitUsingOverage;

    @Column(name = "claude_rate_limit_updated_at")
    private Date claudeRateLimitUpdatedAt;

    @Column(name = "created_at")
    private Date createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Project getProject() { return project; }
    public void setProject(Project project) { this.project = project; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public AgenticProvider getProvider() { return provider != null ? provider : AgenticProvider.CLAUDE; }
    public void setProvider(AgenticProvider provider) { this.provider = provider; }
    public AgenticAuthMode getAuthMode() { return authMode; }
    public void setAuthMode(AgenticAuthMode authMode) { this.authMode = authMode; }
    @JsonIgnore
    public String getApiKey() { return apiKey; }
    public void setApiKey(String apiKey) { this.apiKey = apiKey; }
    public String getClaudeRateLimitStatus() { return claudeRateLimitStatus; }
    public void setClaudeRateLimitStatus(String v) { this.claudeRateLimitStatus = v; }
    public String getClaudeRateLimitType() { return claudeRateLimitType; }
    public void setClaudeRateLimitType(String v) { this.claudeRateLimitType = v; }
    public Date getClaudeRateLimitResetsAt() { return claudeRateLimitResetsAt; }
    public void setClaudeRateLimitResetsAt(Date v) { this.claudeRateLimitResetsAt = v; }
    public String getClaudeRateLimitOverageStatus() { return claudeRateLimitOverageStatus; }
    public void setClaudeRateLimitOverageStatus(String v) { this.claudeRateLimitOverageStatus = v; }
    public Date getClaudeRateLimitOverageResetsAt() { return claudeRateLimitOverageResetsAt; }
    public void setClaudeRateLimitOverageResetsAt(Date v) { this.claudeRateLimitOverageResetsAt = v; }
    public Boolean getClaudeRateLimitUsingOverage() { return claudeRateLimitUsingOverage; }
    public void setClaudeRateLimitUsingOverage(Boolean v) { this.claudeRateLimitUsingOverage = v; }
    public Date getClaudeRateLimitUpdatedAt() { return claudeRateLimitUpdatedAt; }
    public void setClaudeRateLimitUpdatedAt(Date v) { this.claudeRateLimitUpdatedAt = v; }
    public String getDefaultModel() { return defaultModel; }
    public void setDefaultModel(String defaultModel) { this.defaultModel = defaultModel; }
    public String getDefaultPermissionMode() { return defaultPermissionMode; }
    public void setDefaultPermissionMode(String defaultPermissionMode) { this.defaultPermissionMode = defaultPermissionMode; }
    public boolean getEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public Date getCreatedAt() { return createdAt; }
    public void setCreatedAt(Date createdAt) { this.createdAt = createdAt; }

    /**
     * Whether a turn can run on this access at all: OAUTH needs no key (Claude: host login; Codex:
     * the ChatGPT login KSFX keeps per access - CodexProvider checks it), the others do.
     */
    public boolean isUsable()
    {
        return authMode == AgenticAuthMode.OAUTH || (apiKey != null && !apiKey.trim().isEmpty());
    }

    /** The key for display: first and last characters only. */
    public String getMaskedKey()
    {
        if (authMode == AgenticAuthMode.OAUTH) {
            return provider == AgenticProvider.CODEX ? "ChatGPT login" : "host login";
        }

        if (authMode == AgenticAuthMode.SETUP_TOKEN && provider == AgenticProvider.GEMINI) {
            return apiKey == null || apiKey.trim().isEmpty() ? "no login pasted" : "Google login";
        }

        if (apiKey == null || apiKey.trim().isEmpty()) {
            return "no key set";
        }

        String key = apiKey.trim();

        return key.length() <= 12 ? "••••" : key.substring(0, 7) + "…" + key.substring(key.length() - 4);
    }

    public String getAuthModeLabel()
    {
        if (authMode == AgenticAuthMode.SETUP_TOKEN) {
            return provider == AgenticProvider.GEMINI ? "Google login" : "Setup token";
        }

        if (authMode == AgenticAuthMode.OAUTH) {
            return provider == AgenticProvider.CODEX ? "ChatGPT login" : "OAuth";
        }

        return "API key";
    }

    /**
     * Status of the last rate-limit snapshot as a CSS modifier: ok / warning / blocked / unknown.
     * A "rejected" snapshot whose reset time has passed is shown as unknown - the block is over,
     * but no turn has confirmed the new state yet.
     */
    public String getStatusKey()
    {
        if (claudeRateLimitStatus == null) {
            return "unknown";
        }

        if ("rejected".equals(claudeRateLimitStatus)) {
            return claudeRateLimitResetsAt != null && claudeRateLimitResetsAt.before(new Date()) ? "unknown" : "blocked";
        }

        return claudeRateLimitStatus.contains("warning") ? "warning" : "ok";
    }
}
