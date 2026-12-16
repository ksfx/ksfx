package ch.ksfx.dao;

import ch.ksfx.model.ProjectSecret;

import java.util.List;

public interface ProjectSecretDAO
{
    public ProjectSecret getProjectSecretForId(Long id);

    public ProjectSecret getProjectSecretForName(Long projectId, String name);

    /** A project's secrets by name. */
    public List<ProjectSecret> getSecretsForProject(Long projectId);

    public void saveOrUpdateProjectSecret(ProjectSecret secret);

    public void deleteProjectSecret(ProjectSecret secret);
}
