package ch.ksfx.dao.ebean;

import ch.ksfx.dao.AgentUnitDAO;
import ch.ksfx.model.AgentUnit;
import io.ebean.DB;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class EbeanAgentUnitDAO implements AgentUnitDAO
{
    @Override
    public AgentUnit getAgentUnitForId(Long id)
    {
        return id != null ? DB.find(AgentUnit.class, id) : null;
    }

    @Override
    public List<AgentUnit> getUnitsForProject(Long projectId)
    {
        return DB.find(AgentUnit.class).where().eq("project.id", projectId)
                .orderBy("sortOrder asc, name asc")
                .findList();
    }

    @Override
    public void saveOrUpdateAgentUnit(AgentUnit unit)
    {
        if (unit.getId() != null) {
            DB.update(unit);
        } else {
            DB.save(unit);
        }
    }

    @Override
    public void deleteAgentUnit(AgentUnit unit)
    {
        // agent.agent_unit_id is ON DELETE SET NULL: the unit's agents just lose their unit.
        DB.delete(unit);
    }
}
