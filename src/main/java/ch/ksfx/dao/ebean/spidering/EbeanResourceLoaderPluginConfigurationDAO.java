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

package ch.ksfx.dao.ebean.spidering;

import ch.ksfx.dao.spidering.ResourceLoaderPluginConfigurationDAO;
import ch.ksfx.model.activity.Activity;
import ch.ksfx.model.spidering.ResourceLoaderPluginConfiguration;
import io.ebean.DB;
import io.ebean.ExpressionList;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Repository;

import java.util.Iterator;
import java.util.List;

@Repository
public class EbeanResourceLoaderPluginConfigurationDAO implements ResourceLoaderPluginConfigurationDAO
{
    @Override
    public void saveOrUpdate(ResourceLoaderPluginConfiguration resourceLoaderPluginConfiguration)
    {
        if (resourceLoaderPluginConfiguration.getId() != null) {
            DB.update(resourceLoaderPluginConfiguration);
        } else {
            DB.save(resourceLoaderPluginConfiguration);
        }
    }

    @Override
    public List<ResourceLoaderPluginConfiguration> getAllResourceLoaderPluginConfigurations()
    {
        return DB.find(ResourceLoaderPluginConfiguration.class).findList();
    }

    @Override
    public Page<ResourceLoaderPluginConfiguration> getResourceLoaderPluginConfigurationsForPageable(Pageable pageable)
    {
        ExpressionList expressionList = DB.find(ResourceLoaderPluginConfiguration.class).where();

        expressionList.setFirstRow(new Long(pageable.getOffset()).intValue());
        expressionList.setMaxRows(pageable.getPageSize());

        if (!pageable.getSort().isUnsorted()) {
            Iterator<Sort.Order> orderIterator = pageable.getSort().iterator();
            while (orderIterator.hasNext()) {
                Sort.Order order = orderIterator.next();

                if (!order.getProperty().equals("UNSORTED")) {
                    if (order.isAscending()) {
                        expressionList.orderBy().asc(order.getProperty());
                    }

                    if (order.isDescending()) {
                        expressionList.orderBy().desc(order.getProperty());
                    }
                }
            }
        }

        Page<ResourceLoaderPluginConfiguration> page = new PageImpl<ResourceLoaderPluginConfiguration>(expressionList.findList(), pageable, expressionList.findCount());

        return page;
    }

    @Override
    public ResourceLoaderPluginConfiguration getResourceLoaderPluginConfigurationForId(Long resourceLoaderPluginConfigurationId)
    {
        return DB.find(ResourceLoaderPluginConfiguration.class, resourceLoaderPluginConfigurationId);
    }

    @Override
    public void deleteResourceLoaderPluginConfiguration(ResourceLoaderPluginConfiguration resourceLoaderPluginConfiguration)
    {
        DB.delete(resourceLoaderPluginConfiguration);
    }
}
