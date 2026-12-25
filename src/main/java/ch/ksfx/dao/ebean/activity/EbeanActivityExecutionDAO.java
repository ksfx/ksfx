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

package ch.ksfx.dao.ebean.activity;

import ch.ksfx.services.program.ContainerActivityExecution;
import ch.ksfx.services.program.ContainerProgramService;
import ch.ksfx.services.program.GroovyGate;
import ch.ksfx.dao.activity.ActivityExecutionDAO;
import ch.ksfx.model.activity.Activity;
import ch.ksfx.model.activity.ActivityExecution;
import ch.ksfx.services.ServiceProvider;
import ch.ksfx.services.git.ActivityGitRepositoryService;
import ch.ksfx.services.systemlogger.SystemLogger;
import groovy.lang.GroovyClassLoader;
import org.springframework.stereotype.Repository;

import java.lang.reflect.Constructor;

@Repository
public class EbeanActivityExecutionDAO implements ActivityExecutionDAO
{
    private SystemLogger systemLogger;
    private ServiceProvider serviceProvider;

    public EbeanActivityExecutionDAO(SystemLogger systemLogger, ServiceProvider serviceProvider)
    {
        this.systemLogger = systemLogger;
        this.serviceProvider = serviceProvider;
    }

    @Override
    public ActivityExecution getActivityExecution(Activity activity)
    {
        if (activity.isProgram()) {
            return new ContainerActivityExecution((ContainerProgramService) serviceProvider.getService(ContainerProgramService.class), activity);
        }

        if (!GroovyGate.allowed(activity.getProject())) {
            // Never compile Groovy for an isolated workspace: the run fails with the reason.
            return new ActivityExecution()
            {
                @Override
                public java.util.List<ch.ksfx.model.activity.ActivityInstancePersistentData> executeActivity(java.util.List<ch.ksfx.model.activity.ActivityInstanceParameter> activityInstanceParameters)
                {
                    throw new GroovyGate.NotAllowedException();
                }

                @Override
                public void terminateActivity()
                {
                }
            };
        }

        try {
            String groovyCode = activity.getGroovyCode();

            if (ActivityGitRepositoryService.hasGitPath(activity.getGitPath())) {
                ActivityGitRepositoryService activityGitRepositoryService = (ActivityGitRepositoryService) serviceProvider.getService(ActivityGitRepositoryService.class);

                if (activityGitRepositoryService.isActive(activity.getProject())) {
                    try {
                        activityGitRepositoryService.sync(activity.getProject());
                        groovyCode = activityGitRepositoryService.readActivitySource(activity.getProject(), activity.getGitPath());
                    } catch (Exception e) {
                        systemLogger.logMessage("WARN", "Could not read activity source from Git, falling back to cached groovyCode", e);
                    }
                }
            }

            if (groovyCode == null || groovyCode.isEmpty()) {
                throw new IllegalArgumentException("Activity has no code");
            }

            GroovyClassLoader groovyClassLoader = new GroovyClassLoader();
            Class clazz = groovyClassLoader.parseClass(groovyCode);

            Constructor cons = clazz.getDeclaredConstructor(ServiceProvider.class);

            return (ActivityExecution) cons.newInstance(serviceProvider);
        } catch (Exception e) {
            e.printStackTrace();
            systemLogger.logMessage("FATAL","Error while getting activity execution strategy",e);
        }

        return null;
    }
}

