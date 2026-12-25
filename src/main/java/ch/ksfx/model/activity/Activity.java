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

package ch.ksfx.model.activity;

import ch.ksfx.model.Project;
import jakarta.persistence.*;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * Created by Kejo on 22.02.2015.
 */
@Entity
@Table(name = "activity")
public class Activity
{
    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private Long id;
    @ManyToOne
    @JoinColumn(name = "project_id")
    private Project project;

    @NotNull
    @Size(min=2, max=200)
    @NotEmpty
    private String name;
    @ManyToOne
    @JoinColumn(name = "activity_category")
    private ActivityCategory activityCategory;
    private String cronSchedule;
    private boolean cronScheduleEnabled = false;
    @Lob
    private String groovyCode;
    private String gitPath;
    // What runs: GROOVY = a script inside KSFX (workspaces without isolation only), PROGRAM = a
    // program published from the workspace's container (see ContainerProgramService).
    private String kind = "GROOVY";
    private String programSlug;
    @Lob
    private String programSpec;

    @Deprecated
    private boolean requiresApproval = false;
    @OneToMany(mappedBy = "activity")
    private List<RequiredActivity> requiredActivities;
    @OneToMany(mappedBy = "activity")
    private List<TriggerActivity> triggerActivities;

    public Long getId()
    {
        return id;
    }

    public void setId(Long id)
    {
        this.id = id;
    }

    public String getName()
    {
        return name;
    }

    public void setName(String name)
    {
        this.name = name;
    }

    public ActivityCategory getActivityCategory()
    {
        return activityCategory;
    }

    public void setActivityCategory(ActivityCategory activityCategory)
    {
        this.activityCategory = activityCategory;
    }

    public String getCronSchedule()
    {
        return cronSchedule;
    }

    public void setCronSchedule(String cronSchedule)
    {
        this.cronSchedule = cronSchedule;
    }

    public String getGroovyCode()
    {
        return groovyCode;
    }

    public void setGroovyCode(String groovyCode)
    {
        this.groovyCode = groovyCode;
    }

    public String getGitPath()
    {
        return gitPath;
    }

    public void setGitPath(String gitPath)
    {
        this.gitPath = gitPath;
    }

    public boolean getRequiresApproval()
    {
        return requiresApproval;
    }

    public void setRequiresApproval(boolean requiresApproval)
    {
        this.requiresApproval = requiresApproval;
    }

    public boolean getCronScheduleEnabled()
    {
        return cronScheduleEnabled;
    }

    public void setCronScheduleEnabled(boolean cronScheduleEnabled)
    {
        this.cronScheduleEnabled = cronScheduleEnabled;
    }

    public List<RequiredActivity> getRequiredActivities()
    {
        return requiredActivities;
    }

    public void setRequiredActivities(List<RequiredActivity> requiredActivities)
    {
        this.requiredActivities = requiredActivities;
    }

    public List<TriggerActivity> getTriggerActivities()
    {
        return triggerActivities;
    }

    public void setTriggerActivities(List<TriggerActivity> triggerActivities)
    {
        this.triggerActivities = triggerActivities;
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
