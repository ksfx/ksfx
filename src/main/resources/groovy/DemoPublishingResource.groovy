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

import ch.ksfx.model.publishing.PublishingStrategy
import ch.ksfx.model.publishing.PublishingSharedData
import ch.ksfx.services.ServiceProvider
import ch.ksfx.util.Console
import ch.ksfx.util.GenericResponse
import ch.ksfx.util.PublishingDataShare
import ch.ksfx.util.PublishingRequest

/**
 * Demo publishing resource. Resources answer requests like configurations do: GET or POST, and
 * PublishingRequest.current() carries the form fields, query parameters and the visitor's address
 * (null when generated in the background). A POST answer is not cached.
 */
class DemoPublishingResource implements PublishingStrategy
{
    private ServiceProvider serviceProvider;

    public DemoPublishingResource(ServiceProvider serviceProvider, List<String> uriParameters)
    {
        this.serviceProvider = serviceProvider;
    }

    public GenericResponse getPublishingData()
    {
        Console.write("Hello World Publishing Resource");

        PublishingSharedData psd = new PublishingSharedData();
        psd.setTextData("Hello World Publishing Resource Data");
        PublishingDataShare.addData("HelloWorldPublishingResourceKey",psd);

        PublishingSharedData psdFromStore = PublishingDataShare.getData("HelloWorldPublishingResourceKey");

        PublishingRequest request = PublishingRequest.current();
        String text = "Hello World Publishing Resource";

        if (request != null) {
            // ?name=... on GET, or a posted field "name" - same call for both.
            String name = request.getParameter("name");

            if (name != null) {
                text += " - hello " + name + " (" + request.getMethod() + " from " + request.getRemoteAddress() + ")";
            }
        }

        return new GenericResponse(text.getBytes("UTF-8"), "", "text/plain; charset=UTF-8", false);
    }
}
