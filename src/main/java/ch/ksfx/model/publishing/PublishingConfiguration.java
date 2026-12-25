/**
 *
 * Copyright (C) 2011-2017 KSFX. All rights reserved.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package ch.ksfx.model.publishing;

import ch.ksfx.model.Project;
import jakarta.persistence.*;
import java.util.List;


@Entity
@Table(name = "publishing_configuration")
public class PublishingConfiguration
{
    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private Long id;
    @ManyToOne
    @JoinColumn(name = "project_id")
    private Project project;
    private String name;
	private String uri;
    @ManyToOne
    @JoinColumn(name = "publishing_category")
    private PublishingCategory publishingCategory;
    @Lob
    private String publishingStrategy;
    private String console;
	@Lob
	private byte[] cacheData;
//	private String contentType;
	private boolean embedInLayout;
	private String layoutIntegration;
    private boolean lockedForEditing;
    private boolean lockedForCacheUpdate;
    private String publishingVisibility;
    private boolean allowInternalLoad;
	private String cronSchedule;
	private boolean cronScheduleEnabled;
	private String gitPath;
    // What runs: GROOVY = a script inside KSFX (workspaces without isolation only), PROGRAM = a
    // program published from the workspace's container (see ContainerProgramService).
    private String kind = "GROOVY";
    private String programSlug;
    @Lob
    private String programSpec;
    @OneToMany(mappedBy = "publishingConfiguration")
    private List<PublishingConfigurationCacheData> publishingConfigurationCacheDatas;

    public Long getId()
    {
        return id;
    }

    public void setId(Long id)
    {
        this.id = id;
    }
	
	public String getUri()
	{
		return uri;
	}
	
	public void setUri(String uri)
	{
		this.uri = uri;
	}

    public String getName()
    {
        return name;
    }

    public void setName(String name)
    {
        this.name = name;
    }

    public PublishingCategory getPublishingCategory()
    {
        return publishingCategory;
    }

    public void setPublishingCategory(PublishingCategory publishingCategory)
    {
        this.publishingCategory = publishingCategory;
    }

    public String getPublishingStrategy()
    {
        return publishingStrategy;
    }

    public void setPublishingStrategy(String publishingStrategy)
    {
        this.publishingStrategy = publishingStrategy;
    }
    
    public String getConsole()
    {
    	return console;
    }
    
    public void setConsole(String console)
    {
    	this.console = console;
    }
	
	public byte[] getCacheData()
	{
		return cacheData;
	}
	
	public void setCacheData(byte[] cacheData)
	{
		this.cacheData = cacheData;
	}
	
//	public String getContentType()
//	{
//		return contentType;
//	}
	
//	public void setContentType(String contentType)
//	{
//		this.contentType = contentType;
//	}
	
	public boolean getEmbedInLayout()
	{
		return embedInLayout;
	}
	
	public void setEmbedInLayout(boolean embedInLayout)
	{
		this.embedInLayout = embedInLayout;
	}

	public String getLayoutIntegration() {
		return layoutIntegration;
	}

	public void setLayoutIntegration(String layoutIntegration) {
		this.layoutIntegration = layoutIntegration;
	}

	public boolean getLockedForEditing()
	{
		return lockedForEditing;
	}
	
	public void setLockedForEditing(boolean lockedForEditing)
	{
		this.lockedForEditing = lockedForEditing;
	}
    
	public boolean getLockedForCacheUpdate()
	{
		return lockedForCacheUpdate;
	}
	
	public void setLockedForCacheUpdate(boolean lockedForCacheUpdate)
	{
		this.lockedForCacheUpdate = lockedForCacheUpdate;
	}

    public String getPublishingVisibility()
    {
        return publishingVisibility;
    }

    public void setPublishingVisibility(String publishingVisibility)
    {
        this.publishingVisibility = publishingVisibility;
    }

	public boolean getAllowInternalLoad() {
		return allowInternalLoad;
	}

	public void setAllowInternalLoad(boolean allowInternalLoad) {
		this.allowInternalLoad = allowInternalLoad;
	}

	public String getCronSchedule()
	{
		return cronSchedule;
	}

	public void setCronSchedule(String cronSchedule)
	{
		this.cronSchedule = cronSchedule;
	}

	public boolean getCronScheduleEnabled()
	{
		return cronScheduleEnabled;
	}

	public void setCronScheduleEnabled(boolean cronScheduleEnabled)
	{
		this.cronScheduleEnabled = cronScheduleEnabled;
	}

	public String getGitPath()
	{
		return gitPath;
	}

	public void setGitPath(String gitPath)
	{
		this.gitPath = gitPath;
	}

	public List<PublishingConfigurationCacheData> getPublishingConfigurationCacheDatas()
	{
		return publishingConfigurationCacheDatas;
	}
	
	public void setPublishingConfigurationCacheDatas(List<PublishingConfigurationCacheData> publishingConfigurationCacheDatas)
	{
		this.publishingConfigurationCacheDatas = publishingConfigurationCacheDatas;
	}
	
	public PublishingConfigurationCacheData getPublishingConfigurationCacheDataForUriParameter(String uriParameter)
	{
		for (PublishingConfigurationCacheData publishingConfigurationCacheData : publishingConfigurationCacheDatas) {
			if (publishingConfigurationCacheData.getUriParameter().equals(uriParameter)) {
				return publishingConfigurationCacheData;
			}
		}
		
		return null;
	}

    public Project getProject()
    {
        return project;
    }

    public void setProject(Project project)
    {
        this.project = project;
    }

    public String getKind()
    {
        return kind == null || kind.isEmpty() ? "GROOVY" : kind;
    }

    public void setKind(String kind)
    {
        this.kind = kind;
    }

    public boolean isProgram()
    {
        return "PROGRAM".equals(getKind());
    }

    public String getProgramSlug()
    {
        return programSlug;
    }

    public void setProgramSlug(String programSlug)
    {
        this.programSlug = programSlug;
    }

    public String getProgramSpec()
    {
        return programSpec;
    }

    public void setProgramSpec(String programSpec)
    {
        this.programSpec = programSpec;
    }
}
