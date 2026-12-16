package ch.ksfx.dao.ebean;

import ch.ksfx.dao.AgentScheduleDAO;
import ch.ksfx.model.AgentSchedule;
import io.ebean.DB;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public class EbeanAgentScheduleDAO implements AgentScheduleDAO
{
    @Override
    public void saveOrUpdateAgentSchedule(AgentSchedule agentSchedule)
    {
        if (agentSchedule.getId() != null) {
            DB.update(agentSchedule);
        } else {
            DB.save(agentSchedule);
        }
    }

    @Override
    public void deleteAgentSchedule(AgentSchedule agentSchedule)
    {
        DB.delete(agentSchedule);
    }

    @Override
    public AgentSchedule getAgentScheduleForId(Long agentScheduleId)
    {
        return DB.find(AgentSchedule.class, agentScheduleId);
    }

    @Override
    public List<AgentSchedule> getSchedulesForAgent(Long agentId)
    {
        return DB.find(AgentSchedule.class).where().eq("agent.id", agentId).orderBy().asc("name").findList();
    }

    @Override
    public List<AgentSchedule> getAllEnabledSchedules()
    {
        return DB.find(AgentSchedule.class).where().eq("cronScheduleEnabled", true).findList();
    }
}
