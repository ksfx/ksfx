package ch.ksfx.dao.ebean;

import ch.ksfx.dao.ProjectDAO;
import ch.ksfx.model.Project;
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
public class EbeanProjectDAO implements ProjectDAO
{
    @Override
    public void saveOrUpdateProject(Project project)
    {
        if (project.getId() != null) {
            DB.update(project);
        } else {
            DB.save(project);
        }
    }

    @Override
    public void deleteProject(Project project)
    {
        DB.delete(project);
    }

    @Override
    public List<Project> getAllProjects()
    {
        return DB.find(Project.class).orderBy().asc("name").findList();
    }

    @Override
    public Page<Project> getProjectsForPageable(Pageable pageable)
    {
        ExpressionList expressionList = DB.find(Project.class).where();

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

        return new PageImpl<Project>(expressionList.findList(), pageable, expressionList.findCount());
    }

    @Override
    public Project getProjectForId(Long projectId)
    {
        return DB.find(Project.class, projectId);
    }

    @Override
    public Long getLastProjectId(Long userId)
    {
        if (userId == null) {
            return null;
        }

        io.ebean.SqlRow row = DB.sqlQuery("SELECT last_project_id FROM ksfxuser WHERE id = :id").setParameter("id", userId).findOne();

        return row != null ? row.getLong("last_project_id") : null;
    }

    // Plain SQL on purpose: not a field of User, so no form that saves a user can overwrite it.
    @Override
    public void rememberLastProject(Long userId, Long projectId)
    {
        if (userId != null && projectId != null) {
            DB.sqlUpdate("UPDATE ksfxuser SET last_project_id = :project WHERE id = :id").setParameter("project", projectId).setParameter("id", userId).execute();
        }
    }
}
