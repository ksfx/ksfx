package ch.ksfx.dao.ebean;

import ch.ksfx.dao.AgentDAO;
import ch.ksfx.model.Agent;
import io.ebean.DB;
import io.ebean.ExpressionList;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Repository;

import java.util.Iterator;
import java.util.List;

@Repository
public class EbeanAgentDAO implements AgentDAO
{
    @Override
    public void saveOrUpdateAgent(Agent agent)
    {
        if (agent.getId() != null) {
            DB.update(agent);
        } else {
            DB.save(agent);
        }
    }

    @Override
    public void deleteAgent(Agent agent)
    {
        DB.delete(agent);
    }

    @Override
    public List<Agent> getAllAgents()
    {
        return DB.find(Agent.class).findList();
    }

    @Override
    public Page<Agent> getAgentsForPageable(Pageable pageable)
    {
        ExpressionList expressionList = DB.find(Agent.class).where();

        expressionList.setFirstRow(new Long(pageable.getOffset()).intValue());
        expressionList.setMaxRows(pageable.getPageSize());

        boolean hasOrder = false;

        if (!pageable.getSort().isUnsorted()) {
            Iterator<Sort.Order> orderIterator = pageable.getSort().iterator();
            while (orderIterator.hasNext()) {
                Sort.Order order = orderIterator.next();

                if (!order.getProperty().equals("UNSORTED")) {
                    if (order.isAscending()) {
                        expressionList.orderBy().asc(order.getProperty());
                        hasOrder = true;
                    }

                    if (order.isDescending()) {
                        expressionList.orderBy().desc(order.getProperty());
                        hasOrder = true;
                    }
                }
            }
        }

        if (!hasOrder) {
            expressionList.orderBy().asc("name");
        }

        return new PageImpl<Agent>(expressionList.findList(), pageable, expressionList.findCount());
    }

    @Override
    public Agent getAgentForId(Long agentId)
    {
        return DB.find(Agent.class, agentId);
    }

    @Override
    public Agent getAgentForApiToken(String apiToken)
    {
        return DB.find(Agent.class).where().eq("apiToken", apiToken).findOne();
    }

    @Override
    public List<Agent> getAgentsForProject(Long projectId)
    {
        return DB.find(Agent.class).where().eq("project.id", projectId).orderBy().asc("name").findList();
    }

    @Override
    public List<Agent> getAgentsWithoutProject()
    {
        return DB.find(Agent.class).where().isNull("project").orderBy().asc("name").findList();
    }
}
