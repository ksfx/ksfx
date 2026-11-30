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

package ch.ksfx.controller;

import ch.ksfx.model.user.User;
import ch.ksfx.services.project.UserScope;
import java.util.List;
import ch.ksfx.model.Project;
import ch.ksfx.dao.ProjectDAO;
import ch.ksfx.services.SystemEnvironment;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

/**
 * Makes the instance's identity (as configured in conf.xml) available to every Thymeleaf
 * template, so non-production instances can render a visible banner:
 * <pre>
 *   &lt;instanceName&gt;Staging Lexaris&lt;/instanceName&gt;        free text, shown in the banner
 *   &lt;productionInstance&gt;true&lt;/productionInstance&gt;    no banner at all (default false)
 *   &lt;instanceBannerColor&gt;#1d6fb8&lt;/instanceBannerColor&gt;  banner background (default red)
 * </pre>
 * The name is free - whether it says "Test" is the operator's choice. For configurations from
 * before productionInstance existed, the name PRODUCTION still means production.
 */
@ControllerAdvice
public class GlobalModelAttributesControllerAdvice
{
    public static final String PRODUCTION_INSTANCE_NAME = "PRODUCTION";
    public static final String DEFAULT_BANNER_COLOR = "#d9534f";

    @Autowired
    private SystemEnvironment systemEnvironment;

    @ModelAttribute("instanceName")
    public String instanceName()
    {
        return systemEnvironment.getMainConfiguration().getString("instanceName");
    }

    @Autowired
    private ProjectDAO projectDAO;

    @Autowired
    private UserScope userScope;

    /** The projects the logged-in user may see (all for administrators) - the switcher's list and every project select. */
    @ModelAttribute("allProjects")
    public List<Project> allProjects()
    {
        User user = userScope.currentUser();

        return user != null ? userScope.accessibleProjects(user) : projectDAO.getAllProjects();
    }

    @ModelAttribute("isInstanceAdmin")
    public boolean isInstanceAdmin()
    {
        return userScope.isAdmin(userScope.currentUser());
    }

    @ModelAttribute("isProductionInstance")
    public boolean isProductionInstance()
    {
        return systemEnvironment.getMainConfiguration().getBoolean("productionInstance", false)
                || PRODUCTION_INSTANCE_NAME.equals(instanceName());
    }

    /** CSS colour of the instance banner - a hex value or CSS colour name from conf.xml, red when not set. */
    @ModelAttribute("instanceBannerColor")
    public String instanceBannerColor()
    {
        String color = systemEnvironment.getMainConfiguration().getString("instanceBannerColor", "");

        // Only what can safely go into a style attribute: #hex or a plain colour name.
        return color != null && color.trim().matches("#[0-9a-fA-F]{3,8}|[a-zA-Z]{3,30}") ? color.trim() : DEFAULT_BANNER_COLOR;
    }
}
