package ch.ksfx.dao.ebean;

import ch.ksfx.dao.ProjectSecretDAO;
import ch.ksfx.model.ProjectSecret;
import io.ebean.DB;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public class EbeanProjectSecretDAO implements ProjectSecretDAO
{
    @Override
    public ProjectSecret getProjectSecretForId(Long id)
    {
        return DB.find(ProjectSecret.class, id);
    }

    @Override
    public ProjectSecret getProjectSecretForName(Long projectId, String name)
    {
        return DB.find(ProjectSecret.class).where().eq("project.id", projectId).eq("name", name).findOne();
    }

    @Override
    public List<ProjectSecret> getSecretsForProject(Long projectId)
    {
        return DB.find(ProjectSecret.class).where().eq("project.id", projectId).orderBy().asc("name").findList();
    }

    @Override
    public void saveOrUpdateProjectSecret(ProjectSecret secret)
    {
        if (secret.getId() != null) {
            DB.update(secret);
        } else {
            DB.save(secret);
        }
    }

    @Override
    public void deleteProjectSecret(ProjectSecret secret)
    {
        DB.delete(secret);
    }
}
