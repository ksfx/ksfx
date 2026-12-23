package ch.ksfx.dao.ebean;

import ch.ksfx.dao.ProjectApplicationDAO;
import ch.ksfx.model.ProjectApplication;
import io.ebean.DB;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public class EbeanProjectApplicationDAO implements ProjectApplicationDAO
{
    @Override
    public ProjectApplication getApplicationForId(Long id)
    {
        return DB.find(ProjectApplication.class, id);
    }

    @Override
    public List<ProjectApplication> getApplicationsForProject(Long projectId)
    {
        return DB.find(ProjectApplication.class).where().eq("project.id", projectId).orderBy().asc("name").findList();
    }

    @Override
    public int countApplicationsForProject(Long projectId)
    {
        return DB.find(ProjectApplication.class).where().eq("project.id", projectId).findCount();
    }

    @Override
    public void saveOrUpdateApplication(ProjectApplication application)
    {
        if (application.getId() != null) {
            DB.update(application);
        } else {
            DB.save(application);
        }
    }

    @Override
    public void deleteApplication(ProjectApplication application)
    {
        DB.delete(application);
    }
}
