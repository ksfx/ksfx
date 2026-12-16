package ch.ksfx.model;

import ch.ksfx.model.user.User;
import jakarta.persistence.*;
import java.util.Date;

/**
 * A chat message sent while the agent's turn was still running - waits here until that turn ends,
 * then becomes a normal USER AgentMessage and runs as (part of) the next turn. See
 * AgentTurnService (runTurn / the hand-off at the end of executeTurn) and the migration
 * 20261031090000 for why queued messages are not stored in agent_message directly.
 */
@Entity
@Table(name = "agent_message_queue")
public class AgentMessageQueueEntry
{
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne
    @JoinColumn(name = "agent_id")
    private Agent agent;
    @Lob
    private String content;
    @Lob
    @Column(name = "cli_text")
    private String cliText;
    @Lob
    private String attachments;
    @Column(name = "voice_input")
    private boolean voiceInput;
    @ManyToOne
    @JoinColumn(name = "from_agent_id")
    private Agent fromAgent;
    @ManyToOne
    @JoinColumn(name = "from_user_id")
    private User fromUser;
    @Column(name = "deliver_reply")
    private boolean deliverReply;
    @Column(name = "is_reply")
    private boolean reply;
    @Column(name = "created_at")
    private Date createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Agent getAgent() { return agent; }
    public void setAgent(Agent agent) { this.agent = agent; }

    /** What the chat shows (the - possibly voice-cleaned - message text). */
    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }

    /** Exactly what goes to the CLI: the message plus the note listing uploaded files. */
    public String getCliText() { return cliText; }
    public void setCliText(String cliText) { this.cliText = cliText; }

    public String getAttachments() { return attachments; }
    public void setAttachments(String attachments) { this.attachments = attachments; }

    public boolean getVoiceInput() { return voiceInput; }
    public void setVoiceInput(boolean voiceInput) { this.voiceInput = voiceInput; }

    /** The human who sent this chat message (null for agent messages). */
    public User getFromUser() { return fromUser; }
    public void setFromUser(User fromUser) { this.fromUser = fromUser; }

    /** Label for the chat: the sender's first name, else the login name; "User" when unknown (older messages, schedule prompts). */
    public String getUserLabel()
    {
        if (fromUser == null) {
            return "User";
        }

        return fromUser.getFirstName() != null && !fromUser.getFirstName().trim().isEmpty() ? fromUser.getFirstName().trim() : fromUser.getUsername();
    }

    /** Sending agent for agent-to-agent messages; null = a human in the chat. */
    public Agent getFromAgent() { return fromAgent; }
    public void setFromAgent(Agent fromAgent) { this.fromAgent = fromAgent; }

    /** The answer of the turn that processes this entry goes back to fromAgent automatically. */
    public boolean getDeliverReply() { return deliverReply; }
    public void setDeliverReply(boolean deliverReply) { this.deliverReply = deliverReply; }

    /** This entry IS such a delivered answer - never forwarded back again (no loops). */
    public boolean getReply() { return reply; }
    public void setReply(boolean reply) { this.reply = reply; }

    public Date getCreatedAt() { return createdAt; }
    public void setCreatedAt(Date createdAt) { this.createdAt = createdAt; }
}
