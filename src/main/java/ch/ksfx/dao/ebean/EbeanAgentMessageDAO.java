package ch.ksfx.dao.ebean;

import ch.ksfx.dao.AgentMessageDAO;
import ch.ksfx.model.AgentMessage;
import ch.ksfx.model.AgentMessageRole;
import io.ebean.DB;
import org.springframework.stereotype.Repository;

import java.util.Collections;
import java.util.List;

@Repository
public class EbeanAgentMessageDAO implements AgentMessageDAO
{
    @Override
    public void saveAgentMessage(AgentMessage agentMessage)
    {
        DB.save(agentMessage);
    }

    @Override
    public void deleteAgentMessage(AgentMessage agentMessage)
    {
        DB.delete(agentMessage);
    }

    @Override
    public AgentMessage getAgentMessageForId(Long agentMessageId)
    {
        return DB.find(AgentMessage.class, agentMessageId);
    }

    @Override
    public List<AgentMessage> getRecentMessagesForAgent(Long agentId, int limit)
    {
        return oldestFirst(DB.find(AgentMessage.class).fetch("fromAgent")
                .where().eq("agent.id", agentId).eq("internal", false)
                .orderBy().desc("id")
                .setMaxRows(limit)
                .findList());
    }

    @Override
    public List<AgentMessage> getMessagesForAgentBefore(Long agentId, Long beforeMessageId, int limit)
    {
        return oldestFirst(DB.find(AgentMessage.class).fetch("fromAgent")
                .where().eq("agent.id", agentId).eq("internal", false).lt("id", beforeMessageId)
                .orderBy().desc("id")
                .setMaxRows(limit)
                .findList());
    }

    @Override
    public AgentMessage getLastMessageForAgent(Long agentId)
    {
        return DB.find(AgentMessage.class)
                .where().eq("agent.id", agentId).eq("internal", false)
                .orderBy().desc("id")
                .setMaxRows(1)
                .findOneOrEmpty()
                .orElse(null);
    }

    /**
     * Both paged queries above fetch newest-first (so `LIMIT` keeps the *most recent* rows, not
     * the oldest overall) but the chat UI renders top-to-bottom oldest-first - flip in Java rather
     * than adding a second DB round-trip or a window-function query just to get the ordering back.
     */
    private List<AgentMessage> oldestFirst(List<AgentMessage> newestFirst)
    {
        Collections.reverse(newestFirst);
        return newestFirst;
    }

    @Override
    public List<AgentMessage> getMessagesForAgentAfter(Long agentId, Long afterMessageId, int limit)
    {
        // Already oldest-first by construction (ascending id) - no reversal needed, unlike the
        // "before"/"recent" queries above.
        return DB.find(AgentMessage.class).fetch("fromAgent")
                .where().eq("agent.id", agentId).eq("internal", false).gt("id", afterMessageId)
                .orderBy().asc("id")
                .setMaxRows(limit)
                .findList();
    }

    @Override
    public List<AgentMessage> getAssistantMessagesWithUsage()
    {
        return DB.find(AgentMessage.class).where().eq("role", AgentMessageRole.ASSISTANT).isNotNull("inputTokens").orderBy().desc("createdAt").findList();
    }

    @Override
    public List<AgentMessage> getAssistantMessagesWithUsageForProject(Long projectId)
    {
        return DB.find(AgentMessage.class).where().eq("role", AgentMessageRole.ASSISTANT).isNotNull("inputTokens").eq("agent.project.id", projectId).orderBy().desc("createdAt").findList();
    }

    @Override
    public List<AgentMessage> getAssistantMessagesWithUsageForAgent(Long agentId)
    {
        return DB.find(AgentMessage.class).fetch("agenticAccess", "name").where().eq("role", AgentMessageRole.ASSISTANT).isNotNull("inputTokens").eq("agent.id", agentId).orderBy().desc("createdAt").findList();
    }

    @Override
    public String getLatestModelForAgent(Long agentId)
    {
        AgentMessage message = DB.find(AgentMessage.class).where().eq("agent.id", agentId).eq("role", AgentMessageRole.ASSISTANT).isNotNull("model").orderBy().desc("id").setMaxRows(1).findOne();

        return message != null ? message.getModel() : null;
    }

    @Override
    public List<AgentMessage> searchMessages(String term, int limit)
    {
        return DB.find(AgentMessage.class).fetch("agent").fetch("fromAgent")
                .where().eq("internal", false).icontains("content", term)
                .orderBy().desc("id")
                .setMaxRows(limit)
                .findList();
    }

    @Override
    public List<AgentMessage> getRecentTasksForProject(Long projectId, int limit)
    {
        return DB.find(AgentMessage.class).fetch("agent").fetch("fromAgent").fetch("fromUser")
                .where().eq("agent.project.id", projectId).eq("internal", false)
                .in("role", AgentMessageRole.USER, AgentMessageRole.AGENT)
                .orderBy().desc("id")
                .setMaxRows(limit)
                .findList();
    }

    @Override
    public AgentMessage getOutcomeAfter(Long agentId, Long afterMessageId)
    {
        return DB.find(AgentMessage.class)
                .where().eq("agent.id", agentId).eq("internal", false).gt("id", afterMessageId)
                .in("role", AgentMessageRole.ASSISTANT, AgentMessageRole.SYSTEM)
                .orderBy().asc("id")
                .setMaxRows(1)
                .findOne();
    }
}
