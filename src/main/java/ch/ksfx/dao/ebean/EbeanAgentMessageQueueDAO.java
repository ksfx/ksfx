package ch.ksfx.dao.ebean;

import ch.ksfx.dao.AgentMessageQueueDAO;
import ch.ksfx.model.AgentMessageQueueEntry;
import io.ebean.DB;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class EbeanAgentMessageQueueDAO implements AgentMessageQueueDAO
{
    @Override
    public List<AgentMessageQueueEntry> getQueueForAgent(Long agentId)
    {
        return DB.find(AgentMessageQueueEntry.class).where().eq("agent.id", agentId).orderBy().asc("id").findList();
    }

    @Override
    public AgentMessageQueueEntry getEntryForId(Long id)
    {
        return DB.find(AgentMessageQueueEntry.class, id);
    }

    @Override
    public void saveEntry(AgentMessageQueueEntry entry)
    {
        DB.save(entry);
    }

    @Override
    public void deleteEntry(AgentMessageQueueEntry entry)
    {
        DB.delete(entry);
    }
}
