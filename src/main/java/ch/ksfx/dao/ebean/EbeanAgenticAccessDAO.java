package ch.ksfx.dao.ebean;

import ch.ksfx.dao.AgenticAccessDAO;
import ch.ksfx.model.AgenticAccess;
import io.ebean.DB;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class EbeanAgenticAccessDAO implements AgenticAccessDAO
{
    @Override
    public AgenticAccess getAgenticAccessForId(Long id)
    {
        return id != null ? DB.find(AgenticAccess.class, id) : null;
    }

    @Override
    public List<AgenticAccess> getAccessesForProject(Long projectId)
    {
        return DB.find(AgenticAccess.class).where().eq("project.id", projectId)
                .orderBy("name asc")
                .findList();
    }

    @Override
    public List<AgenticAccess> getKsfxAccesses()
    {
        return DB.find(AgenticAccess.class).fetch("project").where().eq("ksfxProvided", true)
                .orderBy("name asc")
                .findList();
    }

    @Override
    public List<AgenticAccess> getAllAccesses()
    {
        return DB.find(AgenticAccess.class).fetch("project")
                .orderBy("project.name asc, name asc")
                .findList();
    }

    @Override
    public void saveOrUpdateAgenticAccess(AgenticAccess access)
    {
        if (access.getId() != null) {
            DB.update(access);
        } else {
            DB.save(access);
        }
    }

    @Override
    public void deleteAgenticAccess(AgenticAccess access)
    {
        // Only called for an access no agent uses (AgenticAccessController refuses otherwise);
        // agent_message.agentic_access_id is ON DELETE SET NULL - its usage stays as "deleted access".
        DB.delete(access);
    }
}
