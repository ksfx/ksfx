package ch.ksfx.dao;

import ch.ksfx.model.ProjectApplication;

import java.util.List;

public interface ProjectApplicationDAO
{
    public ProjectApplication getApplicationForId(Long id);

    public List<ProjectApplication> getApplicationsForProject(Long projectId);

    public int countApplicationsForProject(Long projectId);

    public void saveOrUpdateApplication(ProjectApplication application);

    public void deleteApplication(ProjectApplication application);
}
