package ch.ksfx.dao;

import ch.ksfx.model.Project;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.util.List;

public interface ProjectDAO
{
    public void saveOrUpdateProject(Project project);
    public void deleteProject(Project project);
    public List<Project> getAllProjects();
    public Page<Project> getProjectsForPageable(Pageable pageable);
    public Project getProjectForId(Long projectId);
    /** The workspace this user was in last (on any device), or null. */
    public Long getLastProjectId(Long userId);

    public void rememberLastProject(Long userId, Long projectId);
}
