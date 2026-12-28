package ch.ksfx.controller.publishing;

import ch.ksfx.services.program.ContainerProgramService;
import ch.ksfx.services.program.GroovyGate;
import ch.ksfx.services.program.ProgramSpec;
import ch.ksfx.services.publishing.PublishingStrategyConstructors;

import ch.ksfx.web.ListSearch;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.beans.factory.annotation.Autowired;
import ch.ksfx.services.project.UserScope;
import ch.ksfx.services.project.ProjectContextService;
import ch.ksfx.model.Project;
import ch.ksfx.dao.ProjectDAO;
import ch.ksfx.dao.PublishingConfigurationDAO;
import ch.ksfx.dao.publishing.PublishingResourceDAO;
import ch.ksfx.dao.publishing.PublishingSharedDataDAO;
import ch.ksfx.model.activity.Activity;
import ch.ksfx.model.publishing.*;
import ch.ksfx.services.ServiceProvider;
import ch.ksfx.services.git.ActivityGitRepositoryService;
import ch.ksfx.services.publishing.PublicationLoad;
import ch.ksfx.services.publishing.PublicationLoaderRunner;
import ch.ksfx.services.scheduler.SchedulerService;
import ch.ksfx.util.StacktraceUtil;
import groovy.lang.GroovyClassLoader;
import org.quartz.CronExpression;
import org.quartz.SchedulerException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import jakarta.validation.Valid;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Constructor;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Controller
@RequestMapping("/publishing")
public class PublishingController
{
    @org.springframework.beans.factory.annotation.Autowired
    private ch.ksfx.services.ServerTexts serverTexts;

    @Autowired
    private UserScope userScope;

    private PublishingConfigurationDAO publishingConfigurationDAO;
    private final ProjectContextService projectContextService;
    private final ProjectDAO projectDAO;
    private PublishingResourceDAO publishingResourceDAO;
    private PublishingSharedDataDAO publishingSharedDataDAO;
    private ServiceProvider serviceProvider;
    private PublicationLoaderRunner publicationLoaderRunner;
    private SchedulerService schedulerService;
    private ActivityGitRepositoryService activityGitRepositoryService;

    public PublishingController(PublishingConfigurationDAO publishingConfigurationDAO, PublishingResourceDAO publishingResourceDAO, PublishingSharedDataDAO publishingSharedDataDAO, ServiceProvider serviceProvider, PublicationLoaderRunner publicationLoaderRunner, SchedulerService schedulerService, ActivityGitRepositoryService activityGitRepositoryService, ProjectDAO projectDAO, ProjectContextService projectContextService)
    {
        this.publishingConfigurationDAO = publishingConfigurationDAO;
        this.projectContextService = projectContextService;
        this.projectDAO = projectDAO;
        this.publishingResourceDAO = publishingResourceDAO;
        this.publishingSharedDataDAO = publishingSharedDataDAO;
        this.serviceProvider = serviceProvider;
        this.publicationLoaderRunner = publicationLoaderRunner;
        this.schedulerService = schedulerService;
        this.activityGitRepositoryService = activityGitRepositoryService;
    }

    @ModelAttribute("gitSyncActive")
    public boolean gitSyncActive()
    {
        // "Is the CURRENT project Git-backed?" - drives the "changes stay in the database" hint on the pages of this area.
        return activityGitRepositoryService.isActive(projectContextService.current());
    }

    /**
     * The current project's publishing configurations - searchable by name and URI (optionally also
     * in the publishing strategy code), the category as one part of the search (see ListSearch).
     */
    @GetMapping("/")
    public String publishingIndex(Pageable pageable, Model model, HttpServletRequest request)
    {
        Long projectId = projectContextService.current().getId();
        ListSearch search = ListSearch.resolve(request, "publishing", projectId);
        Page<PublishingConfiguration> publishingConfigurationsPage = publishingConfigurationDAO.searchPublishingConfigurations(pageable, projectId, search.getCategoryId(), search.getQuery(), search.isInCode());

        model.addAttribute("publicationLoaderRunner", publicationLoaderRunner);
        model.addAttribute("publishingConfigurationsPage", publishingConfigurationsPage);
        model.addAttribute("publishingCategories", publishingConfigurationDAO.getAllPublishingCategoriesForProject(projectId));
        model.addAttribute("search", search);

        return "publishing/publishing";
    }

    @GetMapping({"/publishingconfigurationgeneratepublication/{id}"})
    public String publishingConfigurationGeneratePublication(@PathVariable(value = "id", required = true) Long publishingConfigurationId)
    {
        PublishingConfiguration publishingConfiguration = publishingConfigurationDAO.getPublishingConfigurationForId(publishingConfigurationId);
        userScope.requireWrite(publishingConfiguration.getProject());
        publicationLoaderRunner.loadPublication(publishingConfiguration);

        return "redirect:/publishing/";
    }

    @GetMapping({"/publishingconfigurationedit", "/publishingconfigurationedit/{id}"})
    public String publishingConfigurationEdit(@PathVariable(value = "id", required = false) Long publishingConfigurationId, Model model, Pageable pageable)
    {
        PublishingConfiguration publishingConfiguration = new PublishingConfiguration();

        if (publishingConfigurationId == null && !GroovyGate.allowed(projectContextService.current())) {
            return "redirect:/publishing/"; // the list says how reports come about here
        }

        if (publishingConfigurationId != null) {
            publishingConfiguration = publishingConfigurationDAO.getPublishingConfigurationForId(publishingConfigurationId);
            projectContextService.follow(publishingConfiguration.getProject()); // deep links win

            if (publishingConfiguration.isProgram()) {
                addProgramModel(publishingConfiguration, model);
            } else if (ActivityGitRepositoryService.hasGitPath(publishingConfiguration.getGitPath()) && activityGitRepositoryService.isActive(publishingConfiguration.getProject())) {
                try {
                    activityGitRepositoryService.sync(publishingConfiguration.getProject());
                    publishingConfiguration.setPublishingStrategy(activityGitRepositoryService.readActivitySource(publishingConfiguration.getProject(), publishingConfiguration.getGitPath()));
                } catch (Exception e) {
                    model.addAttribute("gitSyncWarning", "Konnte nicht mit Git synchronisieren, zeige zwischengespeicherten Stand: " + e.getMessage());
                }
            }
        } else {
            InputStream inputStream = null;
            String demoPublishingStrategy = null;

            try {
                inputStream = getClass().getClassLoader().getResourceAsStream("groovy/DemoPublishingStrategy.groovy");

                demoPublishingStrategy = new BufferedReader(new InputStreamReader(inputStream)).lines().collect(Collectors.joining("\n"));
            } catch (Exception e) {
                e.printStackTrace();
            } finally {
                try {
                    inputStream.close();
                } catch (IOException e) {
                    e.printStackTrace();
                }
            }

            publishingConfiguration.setPublishingStrategy(demoPublishingStrategy);
        }

        model.addAttribute("allPublishingCategories", publishingConfigurationDAO.getAllPublishingCategoriesForProject(projectContextService.current().getId()));

        if (publishingConfiguration.getId() != null) {
            model.addAttribute("publishingResources", publishingResourceDAO.getAllPublishingResourcesForPublishingConfiguration(publishingConfiguration));
            model.addAttribute("publishingSharedDataPage", publishingSharedDataDAO.getPublishingSharedDataForPageableAndPublishingConfiguration(pageable,publishingConfiguration));
        }

        model.addAttribute("publishingConfiguration", publishingConfiguration);

        return "publishing/publishing_configuration_edit";
    }

    @PostMapping({"/publishingconfigurationedit", "/publishingconfigurationedit/{id}"})
    public String publishingConfigurationSubmit(@PathVariable(value = "id", required = false) Long publishingConfigurationId, @Valid @ModelAttribute PublishingConfiguration publishingConfiguration, BindingResult bindingResult, Model model, Pageable pageable, RedirectAttributes redirectAttributes)
    {
        // A report whose work is a program from the container keeps everything about the program;
        // people change name, address, timetable and visibility. Anything else is Groovy - never
        // compiled or saved for an isolated workspace, and never with program fields from a form.
        PublishingConfiguration storedConfiguration = publishingConfiguration.getId() != null ? publishingConfigurationDAO.getPublishingConfigurationForId(publishingConfiguration.getId()) : null;

        if (storedConfiguration != null && storedConfiguration.isProgram()) {
            publishingConfiguration.setKind(storedConfiguration.getKind());
            publishingConfiguration.setProgramSlug(storedConfiguration.getProgramSlug());
            publishingConfiguration.setProgramSpec(storedConfiguration.getProgramSpec());
            publishingConfiguration.setGitPath(storedConfiguration.getGitPath());
            publishingConfiguration.setPublishingStrategy("");

            // The program's own settings (command, set-up, what it shows, time limit), from "For professionals".
            ProgramSpec.Form programForm = ProgramSpec.Form.of(((org.springframework.web.context.request.ServletRequestAttributes) org.springframework.web.context.request.RequestContextHolder.currentRequestAttributes()).getRequest()::getParameter);

            if (programForm != null) {
                model.addAttribute("programForm", programForm);

                try {
                    publishingConfiguration.setProgramSpec(programForm.applyTo(ProgramSpec.stored(storedConfiguration.getProgramSpec()), true).toJson());
                } catch (IllegalArgumentException e) {
                    model.addAttribute("programError", e.getMessage());
                    bindingResult.reject("program", e.getMessage());
                }
            }

            addProgramModel(storedConfiguration, model);
        } else {
            GroovyGate.require(storedConfiguration != null && storedConfiguration.getProject() != null ? storedConfiguration.getProject() : projectContextService.current());
            publishingConfiguration.setKind("GROOVY");
            publishingConfiguration.setProgramSlug(null);
            publishingConfiguration.setProgramSpec(null);
        }

        // No address given (the simple form does not ask for one): derive it from the name, and
        // keep it unique - the viewer finds a report by this address. No "-" (the viewer reads
        // "a-b" as resource b of report a) and not only digits (read as an id).
        if ((publishingConfiguration.getUri() == null || publishingConfiguration.getUri().isBlank()) && publishingConfiguration.getName() != null) {
            String base = java.text.Normalizer.normalize(publishingConfiguration.getName(), java.text.Normalizer.Form.NFD)
                    .replaceAll("\\p{M}", "").toLowerCase().replaceAll("[^a-z0-9]+", "_").replaceAll("^_+|_+$", "");
            base = base.isEmpty() ? "report" : (base.matches("\\d+") ? "report_" + base : base);
            String uri = base;

            for (int n = 2; publishingConfigurationDAO.getPublishingConfigurationForUri(uri) != null; n++) {
                uri = base + "_" + n;
            }

            publishingConfiguration.setUri(uri);
        }

        validatePublishingConfiguration(publishingConfiguration, bindingResult);

        if (bindingResult.hasErrors()) {
            model.addAttribute("allPublishingCategories", publishingConfigurationDAO.getAllPublishingCategoriesForProject(projectContextService.current().getId()));

            if (publishingConfiguration.getId() != null) {
                model.addAttribute("publishingResources", publishingResourceDAO.getAllPublishingResourcesForPublishingConfiguration(publishingConfiguration));
                model.addAttribute("publishingSharedDataPage", publishingSharedDataDAO.getPublishingSharedDataForPageableAndPublishingConfiguration(pageable,publishingConfiguration));
            }

            return "publishing/publishing_configuration_edit";
        }

        if (publishingConfiguration.getPublishingCategory().getId() == 0) {
            publishingConfiguration.setPublishingCategory(null);
        }

        // No project on the form (see ActivityController.activitySubmit) - keep the stored one on edit, default on create.
        PublishingConfiguration previousConfiguration = publishingConfiguration.getId() != null ? publishingConfigurationDAO.getPublishingConfigurationForId(publishingConfiguration.getId()) : null;
        publishingConfiguration.setProject(previousConfiguration != null && previousConfiguration.getProject() != null ? previousConfiguration.getProject() : projectContextService.current());
        userScope.requireWrite(publishingConfiguration.getProject());

        if (!publishingConfiguration.isProgram() && activityGitRepositoryService.isActive(publishingConfiguration.getProject())) {
            try {
                if (!ActivityGitRepositoryService.hasGitPath(publishingConfiguration.getGitPath())) {
                    String slug = activityGitRepositoryService.uniqueSlug(publishingConfiguration.getProject(), 
                            activityGitRepositoryService.slugify(publishingConfiguration.getName()),
                            ActivityGitRepositoryService.REPORTS_DIRECTORY);
                    publishingConfiguration.setGitPath(ActivityGitRepositoryService.REPORTS_DIRECTORY + "/" + slug + ".groovy");
                    activityGitRepositoryService.writeActivitySource(publishingConfiguration.getProject(), publishingConfiguration.getGitPath(), publishingConfiguration.getPublishingStrategy(), "Create report: " + publishingConfiguration.getName());
                } else {
                    Set<String> siblingPaths = new HashSet<>();
                    for (PublishingConfiguration other : publishingConfigurationDAO.getAllPublishingConfigurations()) {
                        if (!other.getId().equals(publishingConfiguration.getId()) && ActivityGitRepositoryService.hasGitPath(other.getGitPath())) {
                            siblingPaths.add(other.getGitPath());
                        }
                    }

                    String desiredPath = activityGitRepositoryService.desiredPath(ActivityGitRepositoryService.REPORTS_DIRECTORY, publishingConfiguration.getName(), publishingConfiguration.getGitPath(), siblingPaths);

                    if (!desiredPath.equals(publishingConfiguration.getGitPath())) {
                        activityGitRepositoryService.renameAndWriteActivitySource(publishingConfiguration.getProject(), publishingConfiguration.getGitPath(), desiredPath, publishingConfiguration.getPublishingStrategy(), "Rename report: " + publishingConfiguration.getName());
                        publishingConfiguration.setGitPath(desiredPath);
                    } else {
                        activityGitRepositoryService.writeActivitySource(publishingConfiguration.getProject(), publishingConfiguration.getGitPath(), publishingConfiguration.getPublishingStrategy(), "Update report: " + publishingConfiguration.getName());
                    }
                }
            } catch (Exception e) {
                bindingResult.rejectValue("publishingStrategy", "publishingConfiguration.publishingStrategy", "Konnte nicht ins Git-Repository schreiben: " + e.getMessage() + StacktraceUtil.getStackTrace(e));

                model.addAttribute("allPublishingCategories", publishingConfigurationDAO.getAllPublishingCategoriesForProject(projectContextService.current().getId()));

                if (publishingConfiguration.getId() != null) {
                    model.addAttribute("publishingResources", publishingResourceDAO.getAllPublishingResourcesForPublishingConfiguration(publishingConfiguration));
                    model.addAttribute("publishingSharedDataPage", publishingSharedDataDAO.getPublishingSharedDataForPageableAndPublishingConfiguration(pageable, publishingConfiguration));
                }

                return "publishing/publishing_configuration_edit";
            }
        }

        // A timetable without a rhythm cannot be on.
        if (publishingConfiguration.getCronSchedule() == null || publishingConfiguration.getCronSchedule().isBlank()) {
            publishingConfiguration.setCronScheduleEnabled(false);
        }

        publishingConfigurationDAO.saveOrUpdatePublishingConfiguration(publishingConfiguration);

        // Saving is what makes a changed rhythm count (see ActivityController).
        try {
            schedulerService.deleteJob("PublishingConfiguration" + publishingConfiguration.getId().toString(), "Publications");

            if (publishingConfiguration.getCronScheduleEnabled()) {
                schedulerService.schedulePublication(publishingConfiguration);
            }
        } catch (SchedulerException e) {
            redirectAttributes.addFlashAttribute("gitSyncWarning", e.getMessage());
        }

        redirectAttributes.addFlashAttribute("resultMessage", serverTexts.tr("Saved."));

        return "redirect:/publishing/publishingconfigurationedit/" + publishingConfiguration.getId();
    }

    public void validatePublishingConfiguration(PublishingConfiguration publishingConfiguration, BindingResult bindingResult)
    {
        PublishingConfiguration publishingConfigurationOld = null;

        if (publishingConfiguration.getId() != null) {
            publishingConfigurationOld = publishingConfigurationDAO.getPublishingConfigurationForId(publishingConfiguration.getId());
        }

        if (publishingConfigurationOld != null && publishingConfigurationOld.getLockedForEditing() == true && publishingConfiguration.getLockedForEditing() == true) {
            bindingResult.rejectValue("lockedForEditing","publishingConfiguration.lockedForEditing","This publishing configuration is locked, please unlock it first!");
        }

        if (publishingConfiguration.getCronSchedule() != null && !publishingConfiguration.getCronSchedule().isEmpty()) {
            try {
                CronExpression cronExpression = new CronExpression(publishingConfiguration.getCronSchedule());
            } catch (Exception e) {
                bindingResult.rejectValue("cronSchedule", "publishingConfiguration.cronSchedule", "Cron Schedule not valid");
            }
        }

        if (publishingConfiguration.isProgram()) {
            return;
        }

        try {
            GroovyClassLoader groovyClassLoader = new GroovyClassLoader();
            Class clazz = groovyClassLoader.parseClass(publishingConfiguration.getPublishingStrategy());

            PublishingStrategyConstructors.requireSupported(clazz); // the constructors that actually run
        } catch (Exception e) {
            bindingResult.rejectValue("publishingStrategy", "publishingConfiguration.publishingStrategy", e.getMessage() + StacktraceUtil.getStackTrace(e));
        }
    }

    @org.springframework.beans.factory.annotation.Autowired
    private ContainerProgramService containerProgramService;

    /** Groovy is for workspaces without isolation only; an isolated one gets its reports as programs from its team. */
    @ModelAttribute("groovyAllowed")
    public boolean groovyAllowed()
    {
        return GroovyGate.allowed(projectContextService.current());
    }

    private void addProgramModel(PublishingConfiguration publishingConfiguration, Model model)
    {
        model.addAttribute("programSpec", ProgramSpec.stored(publishingConfiguration.getProgramSpec()));
        model.addAttribute("programFolder", "shared/" + ContainerProgramService.PUBLISHED_DIRECTORY + "/" + ContainerProgramService.Type.REPORT.directory + "/" + publishingConfiguration.getProgramSlug());

        if (!model.containsAttribute("programForm")) {
            model.addAttribute("programForm", ProgramSpec.Form.of(ProgramSpec.stored(publishingConfiguration.getProgramSpec())));
        }
    }

    @GetMapping("/publishingconfigurationdelete/{id}")
    public String publishingConfigurationDelete(@PathVariable(value = "id", required = false) Long publishingConfigurationId, RedirectAttributes redirectAttributes)
    {
        PublishingConfiguration publishingConfiguration = publishingConfigurationDAO.getPublishingConfigurationForId(publishingConfigurationId);
        userScope.requireWrite(publishingConfiguration.getProject());

        if (publishingConfiguration.isProgram()) {
            containerProgramService.remove(publishingConfiguration.getProject(), ContainerProgramService.Type.REPORT, publishingConfiguration.getProgramSlug(), publishingConfiguration.getGitPath(), "KSFX");
        }

        // deleting the configuration cascades (DB foreign key) to its resources without going
        // through publishingResourceDAO, so their git files have to be cleaned up here too
        if (!publishingConfiguration.isProgram() && activityGitRepositoryService.isActive(publishingConfiguration.getProject())) {
            try {
                activityGitRepositoryService.sync(publishingConfiguration.getProject());

                boolean deletedAny = false;

                if (ActivityGitRepositoryService.hasGitPath(publishingConfiguration.getGitPath())) {
                    activityGitRepositoryService.deleteFile(publishingConfiguration.getProject(), publishingConfiguration.getGitPath());
                    deletedAny = true;
                }

                for (PublishingResource publishingResource : publishingResourceDAO.getAllPublishingResourcesForPublishingConfiguration(publishingConfiguration)) {
                    if (ActivityGitRepositoryService.hasGitPath(publishingResource.getGitPath())) {
                        activityGitRepositoryService.deleteFile(publishingConfiguration.getProject(), publishingResource.getGitPath());
                        deletedAny = true;
                    }
                }

                if (deletedAny) {
                    activityGitRepositoryService.commitAndPush(publishingConfiguration.getProject(), "Delete report: " + publishingConfiguration.getName());
                }
            } catch (Exception e) {
                redirectAttributes.addFlashAttribute("gitSyncWarning", "Konnte Datei(en) nicht aus Git löschen: " + e.getMessage());
            }
        }

        try {
            schedulerService.deleteJob("PublishingConfiguration" + publishingConfiguration.getId().toString(), "Publications");
        } catch (SchedulerException e) {
            // nothing was scheduled
        }

        publishingConfigurationDAO.deletePublishingConfiguration(publishingConfiguration);

        return "redirect:/publishing/";
    }

    @GetMapping({"/publishingresourceedit/{publishingConfigurationId}", "/publishingresourceedit/{publishingConfigurationId}/{publishingResourceId}"})
    public String publishingResourceEdit(@PathVariable(value = "publishingConfigurationId", required = true) Long publishingConfigurationId, @PathVariable(value = "publishingResourceId", required = false) Long publishingResourceId, Model model, Pageable pageable)
    {
        PublishingResource publishingResource = new PublishingResource();

        if (publishingResourceId != null) {
            publishingResource = publishingResourceDAO.getPublishingResourceForId(publishingResourceId);

            if (ActivityGitRepositoryService.hasGitPath(publishingResource.getGitPath()) && activityGitRepositoryService.isActive(publishingResource.getPublishingConfiguration().getProject())) {
                try {
                    activityGitRepositoryService.sync(publishingResource.getPublishingConfiguration().getProject());
                    publishingResource.setPublishingStrategy(activityGitRepositoryService.readActivitySource(publishingResource.getPublishingConfiguration().getProject(), publishingResource.getGitPath()));
                } catch (Exception e) {
                    model.addAttribute("gitSyncWarning", "Konnte nicht mit Git synchronisieren, zeige zwischengespeicherten Stand: " + e.getMessage());
                }
            }
        } else {
            InputStream inputStream = null;
            String demoPublishingResource = null;

            try {
                inputStream = getClass().getClassLoader().getResourceAsStream("groovy/DemoPublishingResource.groovy");

                demoPublishingResource = new BufferedReader(new InputStreamReader(inputStream)).lines().collect(Collectors.joining("\n"));
            } catch (Exception e) {
                e.printStackTrace();
            } finally {
                try {
                    inputStream.close();
                } catch (IOException e) {
                    e.printStackTrace();
                }
            }

            publishingResource.setPublishingStrategy(demoPublishingResource);
        }


        PublishingConfiguration publishingConfiguration = publishingConfigurationDAO.getPublishingConfigurationForId(publishingConfigurationId);
        userScope.requireRead(publishingConfiguration.getProject());
        model.addAttribute("publishingConfiguration", publishingConfiguration);
        model.addAttribute("publishingResource", publishingResource);

        return "publishing/publishing_resource_edit";
    }

    @PostMapping({"/publishingresourceedit/{publishingConfigurationId}", "/publishingresourceedit/{publishingConfigurationId}/{publishingResourceId}"})
    public String publishingResourceSubmit(@PathVariable(value = "publishingConfigurationId", required = true) Long publishingConfigurationId, @PathVariable(value = "publishingResourceId", required = false) Long publishingResourceId, @Valid @ModelAttribute PublishingResource publishingResource, BindingResult bindingResult, Model model)
    {
        System.out.println("ID: " + publishingConfigurationId);

        // Always the persisted configuration (the form's reference is id-only, and the Git block
        // below needs its project).
        publishingResource.setPublishingConfiguration(publishingConfigurationDAO.getPublishingConfigurationForId(
                publishingResource.getPublishingConfiguration() != null && publishingResource.getPublishingConfiguration().getId() != null
                        ? publishingResource.getPublishingConfiguration().getId() : publishingConfigurationId));
        userScope.requireWrite(publishingResource.getPublishingConfiguration().getProject());
        GroovyGate.require(publishingResource.getPublishingConfiguration().getProject());
        validatePublishingResource(publishingResource, bindingResult);

        if (bindingResult.hasErrors()) {
            PublishingConfiguration publishingConfiguration = publishingConfigurationDAO.getPublishingConfigurationForId(publishingConfigurationId);
        userScope.requireWrite(publishingConfiguration.getProject());
            model.addAttribute("publishingConfiguration", publishingConfiguration);

            return "publishing/publishing_resource_edit";
        }

        if (activityGitRepositoryService.isActive(publishingResource.getPublishingConfiguration().getProject())) {
            try {
                if (!ActivityGitRepositoryService.hasGitPath(publishingResource.getGitPath())) {
                    String slug = activityGitRepositoryService.uniqueSlug(publishingResource.getPublishingConfiguration().getProject(), 
                            activityGitRepositoryService.slugify(publishingResource.getTitle()),
                            ActivityGitRepositoryService.REPORT_RESOURCES_DIRECTORY);
                    publishingResource.setGitPath(ActivityGitRepositoryService.REPORT_RESOURCES_DIRECTORY + "/" + slug + ".groovy");
                    activityGitRepositoryService.writeActivitySource(publishingResource.getPublishingConfiguration().getProject(), publishingResource.getGitPath(), publishingResource.getPublishingStrategy(), "Create report resource: " + publishingResource.getTitle());
                } else {
                    Set<String> siblingPaths = new HashSet<>();
                    for (PublishingResource other : publishingResourceDAO.getAllPublishingResources()) {
                        if (!other.getId().equals(publishingResource.getId()) && ActivityGitRepositoryService.hasGitPath(other.getGitPath())) {
                            siblingPaths.add(other.getGitPath());
                        }
                    }

                    String desiredPath = activityGitRepositoryService.desiredPath(ActivityGitRepositoryService.REPORT_RESOURCES_DIRECTORY, publishingResource.getTitle(), publishingResource.getGitPath(), siblingPaths);

                    if (!desiredPath.equals(publishingResource.getGitPath())) {
                        activityGitRepositoryService.renameAndWriteActivitySource(publishingResource.getPublishingConfiguration().getProject(), publishingResource.getGitPath(), desiredPath, publishingResource.getPublishingStrategy(), "Rename report resource: " + publishingResource.getTitle());
                        publishingResource.setGitPath(desiredPath);
                    } else {
                        activityGitRepositoryService.writeActivitySource(publishingResource.getPublishingConfiguration().getProject(), publishingResource.getGitPath(), publishingResource.getPublishingStrategy(), "Update report resource: " + publishingResource.getTitle());
                    }
                }
            } catch (Exception e) {
                bindingResult.rejectValue("publishingStrategy", "publishingResource.publishingStrategy", "Konnte nicht ins Git-Repository schreiben: " + e.getMessage() + StacktraceUtil.getStackTrace(e));

                PublishingConfiguration publishingConfigurationForError = publishingConfigurationDAO.getPublishingConfigurationForId(publishingConfigurationId);
                model.addAttribute("publishingConfiguration", publishingConfigurationForError);

                return "publishing/publishing_resource_edit";
            }
        }

        publishingResourceDAO.saveOrUpdatePublishingResource(publishingResource);

        return "redirect:/publishing/publishingresourceedit/" + publishingResource.getPublishingConfiguration().getId() + "/" + publishingResource.getId();
    }

    public void validatePublishingResource(PublishingResource publishingResource, BindingResult bindingResult)
    {
        PublishingConfiguration publishingConfiguration = publishingConfigurationDAO.getPublishingConfigurationForId(publishingResource.getPublishingConfiguration().getId());

        if (publishingConfiguration.getLockedForEditing() == true) {
            bindingResult.rejectValue("title","publishingResource.title","This publishing configuration is locked, please unlock it first!");
        }

        try {
            GroovyClassLoader groovyClassLoader = new GroovyClassLoader();
            Class clazz = groovyClassLoader.parseClass(publishingResource.getPublishingStrategy());

            PublishingStrategyConstructors.requireSupported(clazz); // the constructors that actually run
        } catch (Exception e) {
            bindingResult.rejectValue("publishingStrategy", "publishingResource.publishingStrategy", e.getMessage() + StacktraceUtil.getStackTrace(e));
        }
    }

    @GetMapping({"/publishingresourcedelete/{publishingResourceId}"})
    public String publishingResourceDelete(@PathVariable(value = "publishingResourceId", required = false) Long publishingResourceId, RedirectAttributes redirectAttributes)
    {
        PublishingResource publishingResource = publishingResourceDAO.getPublishingResourceForId(publishingResourceId);
        userScope.requireWrite(publishingResource.getPublishingConfiguration().getProject());
        if (ActivityGitRepositoryService.hasGitPath(publishingResource.getGitPath()) && activityGitRepositoryService.isActive(publishingResource.getPublishingConfiguration().getProject())) {
            try {
                activityGitRepositoryService.deleteAndPush(publishingResource.getPublishingConfiguration().getProject(), publishingResource.getGitPath(), "Delete report resource: " + publishingResource.getTitle());
            } catch (Exception e) {
                redirectAttributes.addFlashAttribute("gitSyncWarning", "Konnte Datei nicht aus Git löschen: " + e.getMessage());
            }
        }

        publishingResourceDAO.deletePublishingResource(publishingResource);

        return "redirect:/publishing/publishingconfigurationedit/" + publishingResource.getPublishingConfiguration().getId();
    }

    @GetMapping({"/publishingconfigurationschedule/{id}"})
    public String publishingConfigurationSchedule(@PathVariable(value = "id", required = true) Long publishingConfigurationId)
    {
        PublishingConfiguration publishingConfiguration = publishingConfigurationDAO.getPublishingConfigurationForId(publishingConfigurationId);
        userScope.requireWrite(publishingConfiguration.getProject());
        publishingConfiguration.setCronScheduleEnabled(true);

        publishingConfigurationDAO.saveOrUpdatePublishingConfiguration(publishingConfiguration);

        schedulerService.schedulePublication(publishingConfiguration);

        return "redirect:/publishing/";
    }

    @GetMapping({"/publishingconfigurationdeleteschedule/{id}"})
    public String publishingConfigurationDeleteSchedule(@PathVariable(value = "id", required = true) Long publishingConfigurationId) throws SchedulerException
    {
        PublishingConfiguration publishingConfiguration = publishingConfigurationDAO.getPublishingConfigurationForId(publishingConfigurationId);
        userScope.requireWrite(publishingConfiguration.getProject());
        publishingConfiguration.setCronScheduleEnabled(false);

        schedulerService.deleteJob("PublishingConfiguration" + publishingConfiguration.getId().toString(),"Publications");

        publishingConfigurationDAO.saveOrUpdatePublishingConfiguration(publishingConfiguration);

        return "redirect:/publishing/";
    }

    @GetMapping({"/publishingconfigurationpurgecaches/{id}"})
    public String publishingConfigurationPurgeCaches(@PathVariable(value = "id", required = true) Long publishingConfigurationId)
    {
        PublishingConfiguration publishingConfiguration = publishingConfigurationDAO.getPublishingConfigurationForId(publishingConfigurationId);
        userScope.requireWrite(publishingConfiguration.getProject());
        if (!publishingConfiguration.getLockedForCacheUpdate()) {
            publishingConfiguration.setConsole("");
            publishingConfigurationDAO.saveOrUpdatePublishingConfiguration(publishingConfiguration);

            for (PublishingConfigurationCacheData pccd : publishingConfiguration.getPublishingConfigurationCacheDatas()) {
                publishingConfigurationDAO.deletePublishingConfigurationCacheData(pccd);
            }

            for (PublishingResource publishingResourse : publishingResourceDAO.getAllPublishingResourcesForPublishingConfiguration(publishingConfiguration)) {
                for (PublishingResourceCacheData prcd : publishingResourse.getPublishingResourceCacheDatas()) {
                    publishingResourceDAO.deletePublishingResourceCacheData(prcd);
                }
            }
        }

        return "redirect:/publishing/";
    }

    @GetMapping({"/publishingshareddatadelete/{id}"})
    public String publishingSharedDataDelete(@PathVariable(value = "id", required = true) Long publishingSharedDataId)
    {
        PublishingSharedData publishingSharedData = publishingSharedDataDAO.getPublishingSharedDataForId(publishingSharedDataId);
        userScope.requireWrite(publishingSharedData.getPublishingConfiguration().getProject());
        publishingSharedDataDAO.deletePublishingSharedData(publishingSharedData);

        return "redirect:/publishing/publishingconfigurationedit/" + publishingSharedData.getPublishingConfiguration().getId();
    }

    @GetMapping({"/publishingshareddatadeleteall/{id}"})
    public String publishingSharedDataDeleteAll(@PathVariable(value = "id", required = true) Long publishingConfigurationId)
    {
        PublishingConfiguration publishingConfiguration = publishingConfigurationDAO.getPublishingConfigurationForId(publishingConfigurationId);
        userScope.requireWrite(publishingConfiguration.getProject());
        List<PublishingSharedData> publishingSharedDatas = publishingSharedDataDAO.getAllPublishingSharedDatasForPublishingConfiguration(publishingConfiguration);

        for (PublishingSharedData publishingSharedData : publishingSharedDatas) {
            publishingSharedDataDAO.deletePublishingSharedData(publishingSharedData);
        }

        return "redirect:/publishing/publishingconfigurationedit/" + publishingConfiguration.getId();
    }
}
