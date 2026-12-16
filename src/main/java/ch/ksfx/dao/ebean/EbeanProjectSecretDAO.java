package ch.ksfx.dao.ebean;

import ch.ksfx.dao.ProjectSecretDAO;
import ch.ksfx.model.ProjectSecret;
import io.ebean.Ebean;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public class EbeanProjectSecretDAO implements ProjectSecretDAO
{
    @Override
    public ProjectSecret getProjectSecretForId(Long id)
    {
        return Ebean.find(ProjectSecret.class, id);
    }

    @Override
    public ProjectSecret getProjectSecretForName(Long projectId, String name)
    {
        return Ebean.find(ProjectSecret.class).where().eq("project.id", projectId).eq("name", name).findOne();
    }

    @Override
    public List<ProjectSecret> getSecretsForProject(Long projectId)
    {
        return Ebean.find(ProjectSecret.class).where().eq("project.id", projectId).order().asc("name").findList();
    }

    @Override
    public void saveOrUpdateProjectSecret(ProjectSecret secret)
    {
        if (secret.getId() != null) {
            Ebean.update(secret);
        } else {
            Ebean.save(secret);
        }
    }

    @Override
    public void deleteProjectSecret(ProjectSecret secret)
    {
        Ebean.delete(secret);
    }
}
