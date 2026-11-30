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
 * Demo publishing strategy: a page with a form. GET renders the form, POST (the form's own
 * submit) echoes what was sent. The viewer accepts POST on every publication; the strategy sees
 * the request via PublishingRequest.current() - form fields, query parameters (?name=...) and the
 * visitor's address. A POST answer is never cached, so the cached page stays the form.
 */
class DemoPublishingStrategy implements PublishingStrategy
{
    private ServiceProvider serviceProvider;
    private List<String> uriParameters;

    public DemoPublishingStrategy(ServiceProvider serviceProvider, List<String> uriParameters)
    {
        this.serviceProvider = serviceProvider;
        this.uriParameters = uriParameters;
    }

    public GenericResponse getPublishingData()
    {
    	Console.write("Hello World Publishing Configuration");

    	PublishingSharedData psd = new PublishingSharedData();
		psd.setTextData("Hello World Data");
		PublishingDataShare.addData("HelloWorldKey",psd);

		PublishingSharedData psdFromStore = PublishingDataShare.getData("HelloWorldKey");

        PublishingRequest request = PublishingRequest.current(); // null when generated in the background
        String body;

        if (request != null && request.isPostRequest()) {
            // The posted form: PublishingRequest.getParameter("field") - first value, null when absent.
            String name = request.getParameter("name") ?: ""
            String message = request.getParameter("message") ?: ""

            body = """<h1>Thank you, ${escape(name)}!</h1>
<p>You wrote: ${escape(message)}</p>
<p>Sent from ${escape(request.getRemoteAddress())}. This answer is not cached - the cached page is still the form.</p>
<p><a href="">Back to the form</a></p>"""
        } else {
            // GET: query parameters are available the same way (try ?greeting=Hi).
            String greeting = request?.getParameter("greeting") ?: "Hello"

            body = """<h1>${escape(greeting)} World</h1>
<p>URI parameters: ${escape(uriParameters.toString())}</p>
<form method="post">
  <p><label>Name <input name="name"></label></p>
  <p><label>Message <textarea name="message"></textarea></label></p>
  <p><button type="submit">Send</button></p>
</form>"""
        }

		return new GenericResponse("<!DOCTYPE html><html><body>${body}</body></html>".getBytes("UTF-8"), "", "text/html; charset=UTF-8", false);
    }

    private static String escape(String text)
    {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace('"', "&quot;")
    }
}
