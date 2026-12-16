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

import jakarta.persistence.*;

/**
 * Created by Kejo on 27.02.2015.
 */
@Entity
@Table(name = "activity_instance_persistent_data")
public class ActivityInstancePersistentData
{
    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private Long id;
    @ManyToOne
    @JoinColumn(name = "activity_instance")
    private ActivityInstance activityInstance;
    private String dataKey;
    private String dataValue;

    public ActivityInstancePersistentData()
    {

    }

    public ActivityInstancePersistentData(String dataKey, String dataValue)
    {
        this.dataKey = dataKey;
        this.dataValue = dataValue;
    }

    public Long getId()
    {
        return id;
    }

    public void setId(Long id)
    {
        this.id = id;
    }

    public ActivityInstance getActivityInstance()
    {
        return activityInstance;
    }

    public void setActivityInstance(ActivityInstance activityInstance)
    {
        this.activityInstance = activityInstance;
    }

    public String getDataKey()
    {
        return dataKey;
    }

    public void setDataKey(String dataKey)
    {
        this.dataKey = dataKey;
    }

    public String getDataValue()
    {
        return dataValue;
    }

    public void setDataValue(String dataValue)
    {
        this.dataValue = dataValue;
    }
}
