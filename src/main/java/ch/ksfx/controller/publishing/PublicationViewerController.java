package ch.ksfx.controller.publishing;

import ch.ksfx.services.program.ConsoleBuffer;
import ch.ksfx.services.program.ContainerProgramService;
import ch.ksfx.services.program.GroovyGate;
import ch.ksfx.services.program.ProgramSpec;
import ch.ksfx.model.Project;
import ch.ksfx.dao.PublishingConfigurationDAO;
import ch.ksfx.dao.publishing.PublishingResourceDAO;
import ch.ksfx.model.publishing.*;
import ch.ksfx.services.ServiceProvider;
import ch.ksfx.services.git.ActivityGitRepositoryService;
import ch.ksfx.services.systemlogger.SystemLogger;
import ch.ksfx.util.Console;
import ch.ksfx.util.GenericResponse;
import ch.ksfx.util.PublishingDataShare;
import groovy.lang.GroovyClassLoader;
import org.apache.commons.lang3.StringUtils;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import ch.ksfx.util.PublishingRequest;
import org.springframework.web.bind.annotation.RequestMapping;

import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

@Controller
@RequestMapping("/publishing")
public class PublicationViewerController
{
    private PublishingConfigurationDAO publishingConfigurationDAO;
    private PublishingResourceDAO publishingResourceDAO;
    private ServiceProvider serviceProvider;
    private SystemLogger systemLogger;
    private ActivityGitRepositoryService activityGitRepositoryService;
    private ContainerProgramService containerProgramService;

    public PublicationViewerController(PublishingConfigurationDAO publishingConfigurationDAO, PublishingResourceDAO publishingResourceDAO, ServiceProvider serviceProvider, SystemLogger systemLogger, ActivityGitRepositoryService activityGitRepositoryService, ContainerProgramService containerProgramService)
    {
        this.containerProgramService = containerProgramService;
        this.publishingConfigurationDAO = publishingConfigurationDAO;
        this.publishingResourceDAO = publishingResourceDAO;
        this.serviceProvider = serviceProvider;
        this.systemLogger = systemLogger;
        this.activityGitRepositoryService = activityGitRepositoryService;
    }

    @GetMapping("/publicationviewer/**")
    public /*@ResponseBody*/ Object viewPublication(HttpServletRequest request, ServletResponse response, Model model)
    {
        return answer(request, response, model);
    }

    /**
     * A form posted to a publication (contact forms, simple sites hosted as publications): the
     * strategy runs live and reads the fields via {@link PublishingRequest}; the answer is never
     * written to the cache. No CSRF token - the viewer is public (WebSecurityConfig).
     */
    @PostMapping("/publicationviewer/**")
    public Object submitToPublication(HttpServletRequest request, ServletResponse response, Model model)
    {
        return answer(request, response, model);
    }

    private Object answer(HttpServletRequest request, ServletResponse response, Model model)
    {
        PublishingRequest.start(request); // what the strategy may ask about the request - cleared below

        try {
            return route(request, response, model);
        } finally {
            PublishingRequest.end();
        }
    }

    private Object route(HttpServletRequest request, ServletResponse response, Model model)
    {
        List<String> pathVariables = extractPathVariables(request);

        Integer fromCache = 0;
        String stringContext = "";

        List<String> uriParameters = new ArrayList<String>();

        //For Fallback Reasons
        if (pathVariables.size() == 1) {
            stringContext = pathVariables.get(0);
        } else {
            fromCache = Integer.parseInt(pathVariables.get(0));
            stringContext = pathVariables.get(1);
        }

        if (pathVariables.size() > 2) {
            for (Integer i = 2; i < pathVariables.size(); i++) {
                uriParameters.add(pathVariables.get(i));
            }
        }

        if (PublishingRequest.isPost()) {
            fromCache = 0; // a posted form is always answered live
        }

        if (StringUtils.isNumeric(stringContext)) { //Request by ID
            return preparePublishingConfigurationForId(Long.parseLong(stringContext), fromCache, uriParameters, request, response, model);
        } else if (!stringContext.contains("-")) { //Request by URL / Name
            PublishingConfiguration publishingConfiguration = publishingConfigurationDAO.getPublishingConfigurationForUri(stringContext);
            return preparePublishingConfigurationForId(publishingConfiguration.getId(), fromCache, uriParameters, request, response, model);
        } else { //Request for additional publishing resource
            String[] parts = StringUtils.split(stringContext, "-");
            return preparePublishingResourceForConfigurationLocatorAndResourceLocator(parts[0], parts[1], fromCache, uriParameters, request, response, model);
        }

        //return "Hello World " + request.getRequestURL() + " --> Path variables: " + pathVariables.toString() + " --> URI Parameters " + uriParameters;
    }

    public Object preparePublishingConfigurationForId(Long publishingConfigurationId, Integer fromCache, List<String> uriParameters, HttpServletRequest request, ServletResponse servletResponse, Model model)
    {
        PublishingConfiguration publishingConfiguration = publishingConfigurationDAO.getPublishingConfigurationForId(publishingConfigurationId);

        List<String> requestHeaderNames = Collections.list(request.getHeaderNames());

        if (!publishingConfiguration.getAllowInternalLoad() || (!request.getRemoteAddr().equals("127.0.0.1") || requestHeaderNames.contains("x-forwarded-for"))) {
            if (publishingConfiguration.getPublishingVisibility() == null || !publishingConfiguration.getPublishingVisibility().equals(PublishingVisibility.PUBLIC.toString())) {
                if ((!SecurityContextHolder.getContext().getAuthentication().isAuthenticated() || (SecurityContextHolder.getContext().getAuthentication() instanceof AnonymousAuthenticationToken)) && (publishingConfiguration.getPublishingVisibility() == null || !publishingConfiguration.getPublishingVisibility().equals(PublishingVisibility.CACHE_FOR_ALL.toString()) || fromCache == 0)) {
                    return new ResponseEntity(HttpStatus.FORBIDDEN);
                } else {
                    System.out.println("Load from cache allowed, no authentication required");
//                    System.out.println("Security Context Authentication: " + SecurityContextHolder.getContext().getAuthentication().isAuthenticated());
//                    System.out.println("Publishing visibility: " + publishingConfiguration.getPublishingVisibility());
//                    System.out.println("Is visibility cache for all? " + publishingConfiguration.getPublishingVisibility().equals(PublishingVisibility.CACHE_FOR_ALL.toString()));
//                    System.out.println("From cache " + fromCache);
//                    System.out.println("Authentication " + SecurityContextHolder.getContext().getAuthentication());
                }
            } else {
                System.out.println("Public visibility, no authentication required");
            }
        } else {
            System.out.println("Internal load, no authentication required");
//            System.out.println("Remote address: " + request.getRemoteAddr());
        }

        if (fromCache == 1) {
            PublishingConfigurationCacheData pccd = publishingConfiguration.getPublishingConfigurationCacheDataForUriParameter(uriParameters.toString());

            if (pccd == null) {
                model.addAttribute("pageHeaderTitle", "KSFX - Error While Loading Analysis");
                return "publishing/error";
            }

            if (publishingConfiguration.isProgram()) {
                return answerProgram(publishingConfiguration, pccd.getCacheData(), pccd.getContentType(), pccd.getFileNameOrPageTitle(), servletResponse, model);
            }

            if (pccd.getContentType().contains("text") && publishingConfiguration.getLayoutIntegration() != null && !publishingConfiguration.getLayoutIntegration().trim().isEmpty() && !publishingConfiguration.getLayoutIntegration().equals("NONE")) {
                model.addAttribute("content", new String(pccd.getCacheData()));

                if (pccd.getFileNameOrPageTitle() != null && !pccd.getFileNameOrPageTitle().trim().isEmpty()) {
                    model.addAttribute("pageHeaderTitle", pccd.getFileNameOrPageTitle());
                }

                return "publishing/" + publishingConfiguration.getLayoutIntegration();
            } else { // Binary image etc...
                servletResponse.setContentType(pccd.getContentType());

                servletResponse.setContentLength(pccd.getCacheData().length);

                OutputStream os = null;

                try {
                    os = servletResponse.getOutputStream();
                    os.write(pccd.getCacheData(), 0, pccd.getCacheData().length);
                } catch (Exception excp) {
                    //handle error
                } finally {
                    if (os != null) {
                        try {
                            os.close();
                        } catch (IOException e) {
                            e.printStackTrace();
                        }
                    }
                }
            }

            return null;
        }

        if (!publishingConfiguration.isProgram() && !GroovyGate.allowed(publishingConfiguration.getProject())) {
            return refuseGroovy(model);
        }

        try { //Not from cache but live loading....
            Console.startConsole(publishingConfiguration);
            PublishingDataShare.startShare(publishingConfiguration);

            GenericResponse streamResponse;

            if (publishingConfiguration.isProgram()) {
                try {
                    streamResponse = runProgramReport(publishingConfiguration, uriParameters);
                } catch (Exception e) {
                    systemLogger.logMessage("PUBLICATION", "Report program did not work: " + publishingConfiguration.getName(), e);
                    Console.writeln("[KSFX] " + e.getMessage());
                    model.addAttribute("pageHeaderTitle", publishingConfiguration.getName());
                    model.addAttribute("programFailed", true);
                    return "publishing/error";
                }
            } else {
                streamResponse = loadPublishingStrategy(resolveGroovySource(publishingConfiguration.getProject(), publishingConfiguration.getGitPath(), publishingConfiguration.getPublishingStrategy()), uriParameters);
            }

            systemLogger.logMessage("PUBLICATION", "Data can be cached: " + publishingConfiguration.getName());

            //ByteArrayInputStream byteArrayInputStream = (ByteArrayInputStream) inputStream;
            byte[] cacheData = streamResponse.getResponse(); //IOUtils.toByteArray(byteArrayInputStream);
            String contentType = streamResponse.getContentType();
            String pageTitle = streamResponse.getFileName();

            publishingConfiguration = publishingConfigurationDAO.getPublishingConfigurationForId(publishingConfigurationId);

            if (!publishingConfiguration.getLockedForCacheUpdate() && !PublishingRequest.isPost()) {
                 publishingConfigurationDAO.deletePublishingConfigurationCacheDataForPublishingConfigurationAndUriParameter(publishingConfiguration, uriParameters.toString());

                //if (pccd == null) {
                    PublishingConfigurationCacheData pccd = new PublishingConfigurationCacheData();
                    pccd.setPublishingConfiguration(publishingConfiguration);
                    pccd.setUriParameter(uriParameters.toString());
                    pccd.setFileNameOrPageTitle(pageTitle);
                //}

                pccd.setCacheData(cacheData);
                pccd.setContentType(contentType);
                publishingConfigurationDAO.saveOrUpdatePublishingConfigurationCacheData(pccd);
            }

            //byteArrayInputStream.reset();

            if (publishingConfiguration.isProgram()) {
                return answerProgram(publishingConfiguration, cacheData, contentType, pageTitle, servletResponse, model);
            }

            if (contentType.contains("text") && publishingConfiguration.getLayoutIntegration() != null && !publishingConfiguration.getLayoutIntegration().trim().isEmpty() && !publishingConfiguration.getLayoutIntegration().equals("NONE")) {
            //if (contentType.contains("text") && publishingConfiguration.getEmbedInLayout()) {
                model.addAttribute("content", new String(cacheData));

                if (pageTitle != null && !pageTitle.trim().isEmpty()) {
                    model.addAttribute("pageHeaderTitle", pageTitle);
                }

                return "publishing/" + publishingConfiguration.getLayoutIntegration();
            } else { // Binary image etc...
                servletResponse.setContentType(contentType);

                servletResponse.setContentLength(cacheData.length);

                OutputStream os = null;

                try {
                    os = servletResponse.getOutputStream();
                    os.write(cacheData , 0, cacheData.length);
                } catch (Exception excp) {
                    throw(excp);
                } finally {
                    if (os != null) {
                        try {
                            os.close();
                        } catch (IOException e) {
                            e.printStackTrace();
                        }
                    }
                }
            }

            return null;
        } catch (Exception e) {
            systemLogger.logMessage("PUBLICATION","Error while creating publication PublicationViewer",e);
            throw new RuntimeException(e);
        } finally {
            Console.endConsole();
            PublishingDataShare.endShare();
        }
    }

    public Object preparePublishingResourceForConfigurationLocatorAndResourceLocator(String configurationLocator, String resourceLocator, Integer fromCache, List<String> uriParameters, HttpServletRequest request, ServletResponse servletResponse, Model model)
    {
        PublishingConfiguration publishingConfiguration = publishingConfigurationDAO.getPublishingConfigurationForUri(configurationLocator);

        List<String> requestHeaderNames = Collections.list(request.getHeaderNames());

        if (!publishingConfiguration.getAllowInternalLoad() || (!request.getRemoteAddr().equals("127.0.0.1") || requestHeaderNames.contains("x-forwarded-for"))) {
            if (publishingConfiguration.getPublishingVisibility() == null || !publishingConfiguration.getPublishingVisibility().equals(PublishingVisibility.PUBLIC.toString())) {
                if ((!SecurityContextHolder.getContext().getAuthentication().isAuthenticated() || (SecurityContextHolder.getContext().getAuthentication() instanceof AnonymousAuthenticationToken)) && (publishingConfiguration.getPublishingVisibility() == null || !publishingConfiguration.getPublishingVisibility().equals(PublishingVisibility.CACHE_FOR_ALL.toString()) || fromCache == 0)) {
                    return new ResponseEntity(HttpStatus.FORBIDDEN);
                }
            }
        }

        PublishingResource publishingResource = publishingResourceDAO.getPublishingResourceForPublishingConfigurationAndUri(publishingConfiguration, resourceLocator);

        if (fromCache == 1) {
            //Tapestry backwards comptibility
            PublishingResourceCacheData prcd = publishingResource.getPublishingResourceCacheDataForUriParameter(uriParameters.toString().replaceAll("\\$0020", " "));

            if (prcd == null) {
                model.addAttribute("pageHeaderTitle", "KSFX - Error While Loading Analysis");
                return "publishing/error";
            }

            if (prcd.getContentType().contains("text") && publishingResource.getLayoutIntegration() != null && !publishingResource.getLayoutIntegration().trim().isEmpty() && !publishingResource.getLayoutIntegration().equals("NONE")) {
                model.addAttribute("content", new String(prcd.getCacheData()));

                if (prcd.getFileNameOrPageTitle() != null && !prcd.getFileNameOrPageTitle().trim().isEmpty()) {
                    model.addAttribute("pageHeaderTitle", prcd.getFileNameOrPageTitle());
                }

                return "publishing/" + publishingResource.getLayoutIntegration();
            } else { // Binary image etc...

                servletResponse.setContentType(prcd.getContentType());

                servletResponse.setContentLength(prcd.getCacheData().length);

                OutputStream os = null;

                try {
                    os = servletResponse.getOutputStream();
                    os.write(prcd.getCacheData(), 0, prcd.getCacheData().length);
                } catch (Exception excp) {
                    //handle error
                } finally {
                    if (os != null) {
                        try {
                            os.close();
                        } catch (IOException e) {
                            e.printStackTrace();
                        }
                    }
                }
            }

            return null;
        }

        if (!GroovyGate.allowed(publishingResource.getPublishingConfiguration().getProject())) {
            return refuseGroovy(model);
        }

        try { //Not from cache -> live loading....
            Console.startConsole(publishingConfiguration);
            PublishingDataShare.startShare(publishingConfiguration);

            GenericResponse streamResponse = loadPublishingStrategy(resolveGroovySource(publishingResource.getPublishingConfiguration().getProject(), publishingResource.getGitPath(), publishingResource.getPublishingStrategy()), uriParameters);
//            InputStream inputStream = streamResponse.getStream();

            systemLogger.logMessage("PUBLICATION", "Data can be cached: " + publishingResource.getTitle());

//            ByteArrayInputStream byteArrayInputStream = (ByteArrayInputStream) inputStream;
            byte[] cacheData = streamResponse.getResponse();
            String contentType = streamResponse.getContentType();
            String pageTitle = streamResponse.getFileName();

            if (!publishingConfiguration.getLockedForCacheUpdate() && !PublishingRequest.isPost()) {

                publishingResourceDAO.deletePublishingResourceCacheDataForPublishingResourceAndUriParameter(publishingResource, uriParameters.toString().replaceAll("\\$0020", " "));

//                PublishingResourceCacheData prcd = publishingResourceDAO.getPublishingResourceCacheDataForPublishingResourceAndUriParameter(publishingResource, uriParameters.toString());

//                if (prcd == null) {
                    PublishingResourceCacheData prcd = new PublishingResourceCacheData();
                    prcd.setPublishingResource(publishingResource);
                    prcd.setFileNameOrPageTitle(pageTitle);
//                }

                //Tapestry backwards compatibility
                System.out.println("Saving URL parameter: " + uriParameters.toString().replaceAll("\\$0020", " "));
                prcd.setUriParameter(uriParameters.toString().replaceAll("\\$0020", " "));

                prcd.setCacheData(cacheData);
                prcd.setContentType(contentType);
                publishingResourceDAO.saveOrUpdatePublishingResourceCacheData(prcd);
            }

            if (contentType.contains("text") && publishingResource.getLayoutIntegration() != null && !publishingResource.getLayoutIntegration().trim().isEmpty() && !publishingResource.getLayoutIntegration().equals("NONE")) {
//            if (contentType.contains("text") && publishingResource.getEmbedInLayout()) {
                model.addAttribute("content", new String(cacheData));

                if (pageTitle != null && !pageTitle.trim().isEmpty()) {
                    model.addAttribute("pageHeaderTitle", pageTitle);
                }

                return "publishing/" + publishingResource.getLayoutIntegration();
            } else { // Binary image etc...
                servletResponse.setContentType(contentType);

                servletResponse.setContentLength(cacheData.length);

                OutputStream os = null;

                try {
                    os = servletResponse.getOutputStream();
                    os.write(cacheData, 0, cacheData.length);
                } catch (Exception excp) {
                    throw(excp);
                } finally {
                    if (os != null) {
                        try {
                            os.close();
                        } catch (IOException e) {
                            e.printStackTrace();
                        }
                    }
                }
            }

            return null;
        } catch (Exception e) {
            systemLogger.logMessage("PUBLICATION","Error while creating publication PublicationViewer",e);
            throw new RuntimeException(e);
        } finally {
            Console.endConsole();
            PublishingDataShare.endShare();
        }
    }

    private Object refuseGroovy(Model model)
    {
        model.addAttribute("pageHeaderTitle", "KSFX");
        model.addAttribute("groovyRefused", true);

        return "publishing/error";
    }

    /**
     * Runs a report whose work is a program in the workspace's container and picks up the one file
     * it is meant to produce. The result folder is dropped again - the report's stored copy is the
     * cache row, as for Groovy reports.
     */
    private GenericResponse runProgramReport(PublishingConfiguration publishingConfiguration, List<String> uriParameters) throws Exception
    {
        ProgramSpec spec = ProgramSpec.stored(publishingConfiguration.getProgramSpec());
        String runKey = "report-" + publishingConfiguration.getId() + "-" + Long.toString(System.nanoTime(), 36);

        try (ConsoleBuffer console = new ConsoleBuffer()) {
            PublishingRequest request = PublishingRequest.current();
            java.util.Map<String, String> requestEnvironment = request != null
                    ? ContainerProgramService.requestEnvironment(request.getMethod(), request.getRemoteAddress(), request.isPostRequest() ? request.getParameters() : null)
                    : null;

            ContainerProgramService.Outcome outcome = containerProgramService.run(publishingConfiguration.getProject(), ContainerProgramService.Type.REPORT,
                    publishingConfiguration.getProgramSlug(), publishingConfiguration.getGitPath(), spec, null, uriParameters, requestEnvironment, runKey, console);

            if (!outcome.ok()) {
                throw new java.io.IOException(outcome.timedOut ? "The report program was stopped before it finished." : "The report program ended with an error (exit code " + outcome.exitCode + ").");
            }

            byte[] content = containerProgramService.readResultFile(publishingConfiguration.getProject(), runKey, spec.output);

            // Mail only for a run somebody caused by sending a form - opening a page must never mail.
            if (request != null && request.isPostRequest()) {
                containerProgramService.sendMail(publishingConfiguration.getProject(), ContainerProgramService.Type.REPORT, publishingConfiguration.getProgramSlug(), runKey, console);
            }

            return new GenericResponse(content, publishingConfiguration.getName(), ContainerProgramService.contentTypeFor(spec.output), false);
        } finally {
            containerProgramService.discardRun(publishingConfiguration.getProject(), runKey);
        }
    }

    private static final String SANDBOX = "allow-scripts allow-forms allow-popups allow-popups-to-escape-sandbox allow-downloads";

    /**
     * Added to a program report shown inside the KSFX page: the frame cannot be measured from
     * outside (it has no origin), so the report tells its own height.
     */
    private static final String FRAME_HEIGHT_SCRIPT = "<script>(function(){function t(){try{parent.postMessage({ksfxReportHeight:document.documentElement.scrollHeight},'*')}catch(e){}}"
            + "window.addEventListener('load',t);window.addEventListener('resize',t);if(window.ResizeObserver){new ResizeObserver(t).observe(document.documentElement)}t()})();</script>";

    /**
     * What a container program produced is content from outside KSFX. It must never run as part of
     * the KSFX page: with the viewer's session it could do whatever the viewer may do. A page goes
     * into a frame without origin (inside the KSFX layout) or is delivered with a sandbox policy
     * (on its own); files that browsers do not show safely are handed over as downloads.
     */
    private Object answerProgram(PublishingConfiguration publishingConfiguration, byte[] content, String contentType, String title, ServletResponse servletResponse, Model model)
    {
        String type = contentType == null ? "application/octet-stream" : contentType;
        String layout = publishingConfiguration.getLayoutIntegration();
        boolean page = type.startsWith("text/html");

        if (page && layout != null && !layout.trim().isEmpty() && !layout.equals("NONE")) {
            model.addAttribute("content", new String(content, java.nio.charset.StandardCharsets.UTF_8) + FRAME_HEIGHT_SCRIPT);
            model.addAttribute("sandboxed", true);
            model.addAttribute("sandbox", SANDBOX);
            model.addAttribute("pageHeaderTitle", title != null && !title.trim().isEmpty() ? title : publishingConfiguration.getName());

            return "publishing/" + layout;
        }

        jakarta.servlet.http.HttpServletResponse response = (jakarta.servlet.http.HttpServletResponse) servletResponse;
        boolean shown = page || type.startsWith("text/plain") || type.startsWith("text/csv") || type.equals("application/json")
                || type.equals("application/pdf") || type.equals("image/png") || type.equals("image/jpeg") || type.equals("image/gif") || type.equals("image/webp");

        response.setHeader("X-Content-Type-Options", "nosniff");

        if (page) {
            response.setHeader("Content-Security-Policy", "sandbox " + SANDBOX);
        }

        if (!shown) {
            String extension = publishingConfiguration.getProgramSpec() != null ? ProgramSpec.stored(publishingConfiguration.getProgramSpec()).output : null;
            String fileName = (publishingConfiguration.getProgramSlug() != null ? publishingConfiguration.getProgramSlug() : "report")
                    + (extension != null && extension.contains(".") ? extension.substring(extension.lastIndexOf('.')) : "");
            response.setHeader("Content-Disposition", "attachment; filename=\"" + fileName.replaceAll("[^A-Za-z0-9._-]", "_") + "\"");
        }

        response.setContentType(type);
        response.setContentLength(content.length);

        try (OutputStream os = response.getOutputStream()) {
            os.write(content, 0, content.length);
        } catch (IOException e) {
            // the visitor went away
        }

        return null;
    }

    private List<String> extractPathVariables(HttpServletRequest request)
    {
        String pathVariablesUrl = request.getRequestURL().toString().replaceAll(".+\\/publishing\\/publicationviewer\\/","");
        pathVariablesUrl = pathVariablesUrl.replaceAll("\\?.+","");

        if (pathVariablesUrl.endsWith("/")) {
            pathVariablesUrl = pathVariablesUrl.substring(0,pathVariablesUrl.length() - 1);
        }

        return Arrays.asList(StringUtils.split(pathVariablesUrl,'/'));
    }

    /** Reads the Groovy source from Git when gitPath is set and Git is active, falling back to the DB-cached value on failure. */
    private String resolveGroovySource(Project project, String gitPath, String dbGroovyCode)
    {
        if (gitPath != null && activityGitRepositoryService.isActive(project)) {
            try {
                activityGitRepositoryService.sync(project);
                return activityGitRepositoryService.readActivitySource(project, gitPath);
            } catch (Exception e) {
                systemLogger.logMessage("WARN", "Could not read publishing strategy source from Git, falling back to cached value", e);
            }
        }

        return dbGroovyCode;
    }

    public GenericResponse loadPublishingStrategy(String publishingStrategyCode) throws Exception
    {
        return loadPublishingStrategy(publishingStrategyCode, new ArrayList<String>());
    }

    public GenericResponse loadPublishingStrategy(String publishingStrategyCode, List<String> uriParameters) throws Exception
    {
        GroovyClassLoader groovyClassLoader = new GroovyClassLoader();
        Class clazz = groovyClassLoader.parseClass(publishingStrategyCode);

        Constructor cons = null;
        PublishingStrategy publishingStrategy = null;

        try {
            cons = clazz.getDeclaredConstructor(ServiceProvider.class, List.class);
            publishingStrategy = (PublishingStrategy) cons.newInstance(serviceProvider, uriParameters);
        } catch (NoSuchMethodException e) {
            cons = clazz.getDeclaredConstructor(ServiceProvider.class);
            publishingStrategy = (PublishingStrategy) cons.newInstance(serviceProvider);
        }

        return publishingStrategy.getPublishingData();
    }
}
