package ch.ksfx.model;

import ch.ksfx.model.user.User;
import jakarta.persistence.*;
import java.util.Date;

/**
 * One turn of a chat with an {@link Agent}: the user's message, the assistant's final reply for
 * that turn, a system-role error, or an incoming message from another Agent (see {@link #fromAgent}).
 * {@link #toolActivity} holds a pre-formatted, human-readable summary of any tool calls made during
 * the turn (not raw JSON), so it can be rendered directly in Thymeleaf without a JSON-parsing helper.
 */
@Entity
@Table(name = "agent_message")
public class AgentMessage
{
    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private Long id;
    @ManyToOne
    @JoinColumn(name = "agent_id")
    private Agent agent;
    @ManyToOne
    @JoinColumn(name = "from_agent_id")
    private Agent fromAgent;
    @ManyToOne
    @JoinColumn(name = "from_user_id")
    private User fromUser;
    @ManyToOne
    @JoinColumn(name = "agentic_access_id")
    private AgenticAccess agenticAccess;
    @Enumerated(EnumType.STRING)
    private AgentMessageRole role;
    @Lob
    private String content;
    @Lob
    private String toolActivity;
    @Lob
    private String attachments;
    @Lob
    private String generatedFiles;
    private Date createdAt;

    /**
     * True for a row that isn't a real conversation turn - currently just the voice-input cleanup
     * call (see AgentTurnService.cleanupVoiceTranscript), persisted purely so its token usage
     * shows up in the usage stats instead of silently not being tracked. Excluded from the chat
     * transcript queries (AgentMessageDAO) so it never renders as a message bubble.
     */
    private boolean internal = false;

    /**
     * True for a USER-role message that was composed via the mic button and went through
     * AgentTurnService.cleanupVoiceTranscript before being stored - lets the chat UI show a
     * small indicator, so a cleanup mistake (wrong word, over-corrected phrasing) is easy to spot
     * and attribute to voice input rather than to something the user actually typed.
     */
    private boolean voiceInput = false;

    // Usage stats for this turn (ASSISTANT-role messages only) - captured from the CLI's
    // stream-json "result" event (see AgentTurnService). Generic/provider-neutral names,
    // unlike AgenticConfig's claudeRateLimit* fields - see plan discussion for the rationale.
    /** The model that actually answered this turn - from the CLI's init event, null for non-assistant rows and pre-capture history. */
    private String model;
    private Integer inputTokens;
    private Integer outputTokens;
    private Integer cacheCreationInputTokens;
    private Integer cacheReadInputTokens;
    private Integer durationMs;

    public Long getId()
    {
        return id;
    }

    public void setId(Long id)
    {
        this.id = id;
    }

    public Agent getAgent()
    {
        return agent;
    }

    public void setAgent(Agent agent)
    {
        this.agent = agent;
    }

    /**
     * The Agent that sent this message, set only when {@link #role} is {@link AgentMessageRole#AGENT}
     * (an agent-to-agent message via AgentMessageApiController) - null for USER/ASSISTANT/SYSTEM rows.
     */
    /** The human who sent a USER message from the chat; null for older rows, schedule prompts and non-USER rows. */
    public User getFromUser()
    {
        return fromUser;
    }

    public void setFromUser(User fromUser)
    {
        this.fromUser = fromUser;
    }

    /**
     * The access (account) this turn ran on - ASSISTANT rows only, incl. internal voice-cleanup
     * rows; null for other rows and for an access that was deleted since. Recorded per answer so
     * usage stays with the account it was spent on, even after the agent switches access.
     */
    public AgenticAccess getAgenticAccess()
    {
        return agenticAccess;
    }

    public void setAgenticAccess(AgenticAccess agenticAccess)
    {
        this.agenticAccess = agenticAccess;
    }

    /** Label for the chat: the sender's first name, else the login name; "User" when unknown (older messages, schedule prompts). */
    public String getUserLabel()
    {
        if (fromUser == null) {
            return "User";
        }

        return fromUser.getFirstName() != null && !fromUser.getFirstName().trim().isEmpty() ? fromUser.getFirstName().trim() : fromUser.getUsername();
    }

    public Agent getFromAgent()
    {
        return fromAgent;
    }

    public void setFromAgent(Agent fromAgent)
    {
        this.fromAgent = fromAgent;
    }

    public AgentMessageRole getRole()
    {
        return role;
    }

    public void setRole(AgentMessageRole role)
    {
        this.role = role;
    }

    public String getContent()
    {
        return content;
    }

    public void setContent(String content)
    {
        this.content = content;
    }

    public String getToolActivity()
    {
        return toolActivity;
    }

    public void setToolActivity(String toolActivity)
    {
        this.toolActivity = toolActivity;
    }

    /**
     * JSON array of files attached to this message (e.g. [{"fileName":"...","path":"uploads/..."}]) -
     * saved into the agent's own workspace directory so the CLI can read/see them via its normal
     * tools; this column only holds the display metadata for rendering attachment chips in the UI.
     */
    public String getAttachments()
    {
        return attachments;
    }

    public void setAttachments(String attachments)
    {
        this.attachments = attachments;
    }

    /**
     * JSON array of files the agent produced during this turn (new/modified since the turn
     * started), detected by diffing the workspace before and after - see AgentTurnService.
     * Same {fileName, path} shape as {@link #attachments}, just for the other direction.
     */
    public String getGeneratedFiles()
    {
        return generatedFiles;
    }

    public void setGeneratedFiles(String generatedFiles)
    {
        this.generatedFiles = generatedFiles;
    }

    public Date getCreatedAt()
    {
        return createdAt;
    }

    public void setCreatedAt(Date createdAt)
    {
        this.createdAt = createdAt;
    }

    public String getModel()
    {
        return model;
    }

    public void setModel(String model)
    {
        this.model = model;
    }

    public Integer getInputTokens()
    {
        return inputTokens;
    }

    public void setInputTokens(Integer inputTokens)
    {
        this.inputTokens = inputTokens;
    }

    public Integer getOutputTokens()
    {
        return outputTokens;
    }

    public void setOutputTokens(Integer outputTokens)
    {
        this.outputTokens = outputTokens;
    }

    public Integer getCacheCreationInputTokens()
    {
        return cacheCreationInputTokens;
    }

    public void setCacheCreationInputTokens(Integer cacheCreationInputTokens)
    {
        this.cacheCreationInputTokens = cacheCreationInputTokens;
    }

    public Integer getCacheReadInputTokens()
    {
        return cacheReadInputTokens;
    }

    public void setCacheReadInputTokens(Integer cacheReadInputTokens)
    {
        this.cacheReadInputTokens = cacheReadInputTokens;
    }

    public Integer getDurationMs()
    {
        return durationMs;
    }

    public void setDurationMs(Integer durationMs)
    {
        this.durationMs = durationMs;
    }

    public boolean getInternal()
    {
        return internal;
    }

    public void setInternal(boolean internal)
    {
        this.internal = internal;
    }

    public boolean getVoiceInput()
    {
        return voiceInput;
    }

    public void setVoiceInput(boolean voiceInput)
    {
        this.voiceInput = voiceInput;
    }
}
