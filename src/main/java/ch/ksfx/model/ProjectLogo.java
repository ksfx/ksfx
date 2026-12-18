package ch.ksfx.model;

import jakarta.persistence.*;

/** The logo image of a {@link Project} - kept apart from the project row, see the migration. */
@Entity
@Table(name = "project_logo")
public class ProjectLogo
{
    @Id
    @Column(name = "project_id")
    private Long projectId;
    private String contentType;
    @Lob
    @Column(name = "image_data")
    private byte[] imageData;

    public Long getProjectId() { return projectId; }
    public void setProjectId(Long projectId) { this.projectId = projectId; }
    public String getContentType() { return contentType; }
    public void setContentType(String contentType) { this.contentType = contentType; }
    public byte[] getImageData() { return imageData; }
    public void setImageData(byte[] imageData) { this.imageData = imageData; }
}
