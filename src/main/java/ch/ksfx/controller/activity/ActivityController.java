package ch.ksfx.controller.activity;

import ch.ksfx.services.program.ContainerActivityExecution;
import ch.ksfx.services.program.ContainerProgramService;
import ch.ksfx.services.program.GroovyGate;
import ch.ksfx.services.program.ProgramSpec;
import org.springframework.data.domain.PageRequest;
import java.util.HashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import ch.ksfx.services.project.UserScope;
import ch.ksfx.services.project.ProjectContextService;
import ch.ksfx.model.Project;
import ch.ksfx.dao.ProjectDAO;
import ch.ksfx.dao.activity.ActivityDAO;
import ch.ksfx.dao.activity.ActivityInstanceDAO;
import ch.ksfx.model.activity.Activity;
import ch.ksfx.model.activity.ActivityCategory;
import ch.ksfx.model.activity.ActivityInstance;
import ch.ksfx.model.activity.ActivityInstanceParameter;
import ch.ksfx.services.ServiceProvider;
import ch.ksfx.services.activity.ActivityInstanceRunner;
import ch.ksfx.services.git.ActivityGitRepositoryService;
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
import ch.ksfx.web.ListSearch;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.io.*;
import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;

@Controller
@RequestMapping("/activity")
public class ActivityController
{
    @org.springframework.beans.factory.annotation.Autowired
    private ch.ksfx.services.ServerTexts serverTexts;

    @Autowired
    private UserScope userScope;

    private ActivityDAO activityDAO;
    private final ProjectContextService projectContextService;
    private final ProjectDAO projectDAO;
    private ActivityInstanceDAO activityInstanceDAO;
    private ActivityInstanceRunner activityInstanceRunner;
    private ServiceProvider serviceProvider;
    private SchedulerService schedulerService;
    private ActivityGitRepositoryService activityGitRepositoryService;

    public ActivityController(ActivityDAO activityDAO,
                              ActivityInstanceDAO activityInstanceDAO,
                              ActivityInstanceRunner activityInstanceRunner,
                              ServiceProvider serviceProvider,
                              SchedulerService schedulerService,
                              ActivityGitRepositoryService activityGitRepositoryService, ProjectDAO projectDAO, ProjectContextService projectContextService)
    {
        this.activityDAO = activityDAO;
        this.projectContextService = projectContextService;
        this.projectDAO = projectDAO;
        this.activityInstanceDAO = activityInstanceDAO;
        this.activityInstanceRunner = activityInstanceRunner;
        this.serviceProvider = serviceProvider;
        this.schedulerService = schedulerService;
        this.activityGitRepositoryService = activityGitRepositoryService;
    }

    @Autowired
    private ContainerProgramService containerProgramService;

    /** Groovy is for workspaces without isolation only; an isolated one gets its activities as programs from its team. */
    @ModelAttribute("groovyAllowed")
    public boolean groovyAllowed()
    {
        return GroovyGate.allowed(projectContextService.current());
    }

    @ModelAttribute("gitSyncActive")
    public boolean gitSyncActive()
    {
        // "Is the CURRENT project Git-backed?" - drives the "changes stay in the database" hint on the pages of this area.
        return activityGitRepositoryService.isActive(projectContextService.current());
    }

    /**
     * The current project's activities - searchable by name (optionally also in the Groovy code),
     * the category is one part of that search (ListSearch: kept per project in the session, so the
     * pagination and sort links keep it).
     */
    @GetMapping("/")
    public String activityIndex(Pageable pageable, Model model, HttpServletRequest request)
    {
        Long projectId = projectContextService.current().getId();
        ListSearch search = ListSearch.resolve(request, "activities", projectId);
        Page<Activity> activitiesPage = activityDAO.searchActivities(pageable, projectId, search.getCategoryId(), search.getQuery(), search.isInCode());

        model.addAttribute("activitiesPage", activitiesPage);
        model.addAttribute("activityCategories", activityDAO.getAllActivityCategoriesForProject(projectId));
        model.addAttribute("search", search);
        model.addAttribute("activityInstanceRunner",activityInstanceRunner);

        // Simple level: "last run: today 09:12" per row - one small query per listed activity.
        Map<Long, ActivityInstance> lastRuns = new HashMap<>();
        for (Activity activity : activitiesPage.getContent()) {
            Page<ActivityInstance> latest = activityInstanceDAO.getActivityInstancesForFilter(PageRequest.of(0, 1), projectId, activity.getId(), null, null, null, null, null);
            if (!latest.getContent().isEmpty()) {
                lastRuns.put(activity.getId(), latest.getContent().get(0));
            }
        }
        model.addAttribute("lastRuns", lastRuns);

        return "activity/activity";
    }

    @GetMapping("/activityinstances/{activityid}")
    public String activityInstancesViewer(Pageable pageable, @PathVariable(value = "activityid", required = true) Long activityId, Model model)
    {
        projectContextService.follow(activityDAO.getActivityForId(activityId).getProject()); // deep links win
        Page<ActivityInstance> activityInstancePage = activityInstanceDAO.getActivityInstancesForPageableAndActivity(pageable, activityDAO.getActivityForId(activityId), false);

        model.addAttribute("activityInstanceRunner", activityInstanceRunner);
        model.addAttribute("activity", activityDAO.getActivityForId(activityId));
        model.addAttribute("activityInstancesPage", activityInstancePage);

        Activity shown = activityDAO.getActivityForId(activityId);
        Map<Long, java.util.Set<String>> resultFiles = new HashMap<>();

        if (shown.isProgram()) {
            for (ActivityInstance instance : activityInstancePage.getContent()) {
                resultFiles.put(instance.getId(), containerProgramService.resultFiles(shown.getProject(), ContainerActivityExecution.runKeyFor(instance.getId())).keySet());
            }
        }

        model.addAttribute("resultFiles", resultFiles);

        return "activity/activity_instances_viewer";
    }

    @GetMapping({"/activityedit", "/activityedit/{id}"})
    public String activityEdit(@PathVariable(value = "id", required = false) Long activityId, Model model)
    {
        if (activityId == null) {
            userScope.requireWrite(projectContextService.current()); // a new activity is a write into the current project

            if (!GroovyGate.allowed(projectContextService.current())) {
                return "redirect:/activity/"; // the list says how activities come about here
            }
        }

        Activity activity = new Activity();

        if (activityId != null && activityDAO.getActivityForId(activityId).isProgram()) {
            activity = activityDAO.getActivityForId(activityId);
            projectContextService.follow(activity.getProject());
            model.addAttribute("allActivityCategories", activityDAO.getAllActivityCategoriesForProject(projectContextService.current().getId()));
            model.addAttribute("activity", activity);
            addProgramModel(activity, model);

            return "activity/activity_edit";
        }

        if (activityId != null) {
            activity = activityDAO.getActivityForId(activityId);
            projectContextService.follow(activity.getProject()); // deep links win

            if (ActivityGitRepositoryService.hasGitPath(activity.getGitPath()) && activityGitRepositoryService.isActive(activity.getProject())) {
                try {
                    activityGitRepositoryService.sync(activity.getProject());
                    activity.setGroovyCode(activityGitRepositoryService.readActivitySource(activity.getProject(), activity.getGitPath()));
                } catch (Exception e) {
                    model.addAttribute("gitSyncWarning", "Konnte nicht mit Git synchronisieren, zeige zwischengespeicherten Stand: " + e.getMessage());
                }
            }
        } else {
            InputStream inputStream = null;
            String activityDemo = null;

            try {
                inputStream = getClass().getClassLoader().getResourceAsStream("groovy/DemoActivity.groovy");

                activityDemo = new BufferedReader(new InputStreamReader(inputStream)).lines().collect(Collectors.joining("\n"));
            } catch (Exception e) {
                e.printStackTrace();
            } finally {
                try {
                    inputStream.close();
                } catch (IOException e) {
                    e.printStackTrace();
                }
            }

            activity.setGroovyCode(activityDemo);
        }
        model.addAttribute("allActivityCategories", activityDAO.getAllActivityCategoriesForProject(projectContextService.current().getId()));
        model.addAttribute("activity", activity);

        return "activity/activity_edit";
    }

    @PostMapping({"/activityedit", "/activityedit/{id}"})
    public String activitySubmit(@PathVariable(value = "id", required = false) Long activityId, @Valid @ModelAttribute Activity activity, BindingResult bindingResult,
                                 @RequestParam(value = "run", defaultValue = "false") boolean run, Model model, RedirectAttributes redirectAttributes)
    {
        Activity storedActivity = activity.getId() != null ? activityDAO.getActivityForId(activity.getId()) : null;

        if (storedActivity != null && storedActivity.isProgram()) {
            return programSubmit(storedActivity, activity, bindingResult, run, model, redirectAttributes);
        }

        // Nothing of the form may be compiled, let alone saved, for an isolated workspace. And the
        // program fields are never taken from a form.
        GroovyGate.require(storedActivity != null && storedActivity.getProject() != null ? storedActivity.getProject() : projectContextService.current());
        activity.setKind("GROOVY");
        activity.setProgramSlug(null);
        activity.setProgramSpec(null);

        activityValidate(activity, bindingResult);

        if (bindingResult.hasErrors()) {
            model.addAttribute("allActivityCategories", activityDAO.getAllActivityCategoriesForProject(projectContextService.current().getId()));

            return "activity/activity_edit";
        }

        if (activity.getActivityCategory().getId() == 0) {
            activity.setActivityCategory(null);
        }

        // The form carries no project (projects change only in Admin > Projects > Assignments) -
        // keep the stored one on edit, default project on create. Must precede the Git block,
        // which writes into the project's repository.
        Activity previousActivity = activity.getId() != null ? activityDAO.getActivityForId(activity.getId()) : null;
        activity.setProject(previousActivity != null && previousActivity.getProject() != null ? previousActivity.getProject() : projectContextService.current());
        userScope.requireWrite(activity.getProject());

        if (activityGitRepositoryService.isActive(activity.getProject())) {
            try {
                if (!ActivityGitRepositoryService.hasGitPath(activity.getGitPath())) {
                    String slug = activityGitRepositoryService.uniqueSlug(activity.getProject(), 
                            activityGitRepositoryService.slugify(activity.getName()),
                            ActivityGitRepositoryService.ACTIVITIES_DIRECTORY);
                    activity.setGitPath(ActivityGitRepositoryService.ACTIVITIES_DIRECTORY + "/" + slug + ".groovy");
                    activityGitRepositoryService.writeActivitySource(activity.getProject(), activity.getGitPath(), activity.getGroovyCode(), "Create activity: " + activity.getName());
                } else {
                    Set<String> siblingPaths = new HashSet<>();
                    for (Activity other : activityDAO.getAllActivities()) {
                        if (!other.getId().equals(activity.getId()) && ActivityGitRepositoryService.hasGitPath(other.getGitPath())) {
                            siblingPaths.add(other.getGitPath());
                        }
                    }

                    String desiredPath = activityGitRepositoryService.desiredPath(ActivityGitRepositoryService.ACTIVITIES_DIRECTORY, activity.getName(), activity.getGitPath(), siblingPaths);

                    if (!desiredPath.equals(activity.getGitPath())) {
                        activityGitRepositoryService.renameAndWriteActivitySource(activity.getProject(), activity.getGitPath(), desiredPath, activity.getGroovyCode(), "Rename activity: " + activity.getName());
                        activity.setGitPath(desiredPath);
                    } else {
                        activityGitRepositoryService.writeActivitySource(activity.getProject(), activity.getGitPath(), activity.getGroovyCode(), "Update activity: " + activity.getName());
                    }
                }
            } catch (Exception e) {
                bindingResult.rejectValue("groovyCode", "activity.groovyCode", "Konnte nicht ins Git-Repository schreiben: " + e.getMessage() + StacktraceUtil.getStackTrace(e));
                model.addAttribute("allActivityCategories", activityDAO.getAllActivityCategoriesForProject(projectContextService.current().getId()));

                return "activity/activity_edit";
            }
        }

        // A timetable without a rhythm cannot be on.
        if (activity.getCronSchedule() == null || activity.getCronSchedule().isBlank()) {
            activity.setCronScheduleEnabled(false);
        }

        activityDAO.saveOrUpdateActivity(activity);

        // Saving is what makes a changed rhythm count: without this the scheduler kept running the
        // old one until somebody switched the timetable off and on again.
        try {
            schedulerService.deleteJob("Activity" + activity.getId().toString(), "Activities");

            if (activity.getCronScheduleEnabled()) {
                schedulerService.scheduleActivity(activity);
            }
        } catch (SchedulerException e) {
            redirectAttributes.addFlashAttribute("gitSyncWarning", e.getMessage());
        }

        // "Save & Run" on the edit page: runs exactly what was just saved (a plain run link would
        // run the stored code and silently ignore unsaved edits), then shows its instances.
        if (run) {
            startInstance(activityDAO.getActivityForId(activity.getId()));

            return "redirect:/activity/activityinstances/" + activity.getId();
        }

        redirectAttributes.addFlashAttribute("resultMessage", serverTexts.tr("Saved."));

        return "redirect:/activity/activityedit/" + activity.getId();
    }

    private void addProgramModel(Activity activity, Model model)
    {
        model.addAttribute("programSpec", ProgramSpec.stored(activity.getProgramSpec()));
        model.addAttribute("programFolder", "shared/" + ContainerProgramService.PUBLISHED_DIRECTORY + "/" + ContainerProgramService.Type.ACTIVITY.directory + "/" + activity.getProgramSlug());

        if (!model.containsAttribute("programForm")) {
            model.addAttribute("programForm", ProgramSpec.Form.of(ProgramSpec.stored(activity.getProgramSpec())));
        }
    }

    /**
     * Saving an activity whose work is a program from the container: people own its name, category
     * and timetable - the program itself only changes when a teammate publishes it again.
     */
    private String programSubmit(Activity stored, Activity form, BindingResult bindingResult, boolean run, Model model, RedirectAttributes redirectAttributes)
    {
        userScope.requireWrite(stored.getProject());

        // The program's own settings (command, set-up, inputs, time limit), from "For professionals".
        ProgramSpec.Form programForm = ProgramSpec.Form.of(currentRequest()::getParameter);
        ProgramSpec changedSpec = null;
        String programError = null;

        if (programForm != null) {
            model.addAttribute("programForm", programForm);

            try {
                changedSpec = programForm.applyTo(ProgramSpec.stored(stored.getProgramSpec()), false);
            } catch (IllegalArgumentException e) {
                programError = e.getMessage();
            }
        }

        String name = form.getName() != null ? form.getName().trim() : "";
        String cron = form.getCronSchedule() != null ? form.getCronSchedule().trim() : "";
        boolean nameBad = name.isEmpty() || name.length() > 255;
        boolean cronBad = !cron.isEmpty() && !CronExpression.isValidExpression(cron);

        if (nameBad || cronBad || programError != null) {
            model.addAttribute("programError", programError);
            org.springframework.validation.BeanPropertyBindingResult errors = new org.springframework.validation.BeanPropertyBindingResult(form, "activity");

            if (nameBad) {
                errors.rejectValue("name", "activity.name", "Name not valid");
            }

            if (cronBad) {
                errors.rejectValue("cronSchedule", "activity.cronSchedule", "Cron Schedule not valid");
            }

            form.setKind(stored.getKind());
            form.setProgramSlug(stored.getProgramSlug());
            form.setProgramSpec(stored.getProgramSpec());
            model.addAttribute(org.springframework.validation.BindingResult.MODEL_KEY_PREFIX + "activity", errors);
            model.addAttribute("activity", form);
            model.addAttribute("allActivityCategories", activityDAO.getAllActivityCategoriesForProject(projectContextService.current().getId()));
            addProgramModel(stored, model);

            return "activity/activity_edit";
        }

        if (changedSpec != null) {
            stored.setProgramSpec(changedSpec.toJson());
        }

        stored.setName(name);
        stored.setCronSchedule(cron.isEmpty() ? null : cron);
        stored.setCronScheduleEnabled(!cron.isEmpty() && form.getCronScheduleEnabled());
        stored.setActivityCategory(form.getActivityCategory() != null && form.getActivityCategory().getId() != null && form.getActivityCategory().getId() != 0
                ? activityDAO.getActivityCategoryForId(form.getActivityCategory().getId()) : null);

        activityDAO.saveOrUpdateActivity(stored);

        try {
            schedulerService.deleteJob("Activity" + stored.getId().toString(), "Activities");

            if (stored.getCronScheduleEnabled()) {
                schedulerService.scheduleActivity(stored);
            }
        } catch (SchedulerException e) {
            redirectAttributes.addFlashAttribute("gitSyncWarning", e.getMessage());
        }

        if (run) {
            return "redirect:/activity/activityrun/" + stored.getId();
        }

        redirectAttributes.addFlashAttribute("resultMessage", serverTexts.tr("Saved."));

        return "redirect:/activity/activityedit/" + stored.getId();
    }

    private static HttpServletRequest currentRequest()
    {
        return ((org.springframework.web.context.request.ServletRequestAttributes) org.springframework.web.context.request.RequestContextHolder.currentRequestAttributes()).getRequest();
    }

    /** The form a person fills in to start a program that asks for inputs. */
    @GetMapping("/programrun/{id}")
    public String programRun(@PathVariable("id") Long activityId, Model model)
    {
        Activity activity = activityDAO.getActivityForId(activityId);
        userScope.requireWrite(activity.getProject());
        projectContextService.follow(activity.getProject());

        if (!activity.isProgram()) {
            return "redirect:/activity/activityrun/" + activityId;
        }

        model.addAttribute("activity", activity);
        model.addAttribute("programSpec", ProgramSpec.stored(activity.getProgramSpec()));
        model.addAttribute("values", new HashMap<String, String>());

        return "activity/program_run";
    }

    @PostMapping("/programrun/{id}")
    public String programRunSubmit(@PathVariable("id") Long activityId, HttpServletRequest request, Model model)
    {
        Activity activity = activityDAO.getActivityForId(activityId);
        userScope.requireWrite(activity.getProject());

        if (!activity.isProgram()) {
            return "redirect:/activity/";
        }

        ProgramSpec spec = ProgramSpec.stored(activity.getProgramSpec());
        Map<String, String> values = new java.util.LinkedHashMap<>();
        java.util.List<String> missing = new java.util.ArrayList<>();

        for (ProgramSpec.Input input : spec.inputs) {
            String value = request.getParameter("in_" + input.key);

            if ("checkbox".equals(input.type)) {
                value = value != null ? "true" : "false";
            }

            value = value == null ? "" : value.trim();

            if (value.length() > 10000) {
                value = value.substring(0, 10000);
            }

            if ("select".equals(input.type) && !value.isEmpty() && (input.options == null || !input.options.contains(value))) {
                value = "";
            }

            if (input.required && value.isEmpty()) {
                missing.add(input.key);
            }

            values.put(input.key, value);
        }

        if (!missing.isEmpty()) {
            model.addAttribute("activity", activity);
            model.addAttribute("programSpec", spec);
            model.addAttribute("values", values);
            model.addAttribute("missing", missing);

            return "activity/program_run";
        }

        ActivityInstance activityInstance = new ActivityInstance();
        activityInstance.setActivity(activity);
        activityInstanceDAO.saveOrUpdateActivityInstance(activityInstance);

        for (Map.Entry<String, String> value : values.entrySet()) {
            ActivityInstanceParameter parameter = new ActivityInstanceParameter();
            parameter.setActivityInstance(activityInstance);
            parameter.setDataKey(value.getKey());
            parameter.setDataValue(value.getValue());
            activityInstanceDAO.saveOrUpdateActivityInstanceParameter(parameter);
        }

        activityInstanceRunner.runActivity(activityInstanceDAO.getActivityInstanceForId(activityInstance.getId()));

        return "redirect:/activity/activityinstances/" + activityId;
    }

    /**
     * A file a program run left in its result folder. Always handed over as a download: it is
     * content from the container and must not be shown as part of KSFX.
     */
    @GetMapping("/activityinstancefile/{activityInstanceId}")
    public org.springframework.http.ResponseEntity<byte[]> activityInstanceFile(@PathVariable("activityInstanceId") Long activityInstanceId, @RequestParam("name") String name)
    {
        ActivityInstance activityInstance = activityInstanceDAO.getActivityInstanceForId(activityInstanceId);

        if (activityInstance == null || activityInstance.getActivity() == null || !activityInstance.getActivity().isProgram()) {
            return org.springframework.http.ResponseEntity.notFound().build();
        }

        userScope.requireRead(activityInstance.getActivity().getProject());

        try {
            byte[] content = containerProgramService.readResultFile(activityInstance.getActivity().getProject(), ContainerActivityExecution.runKeyFor(activityInstanceId), name);

            return org.springframework.http.ResponseEntity.ok()
                    .header("Content-Disposition", "attachment; filename=\"" + name.replaceAll("[^A-Za-z0-9._ -]", "_") + "\"")
                    .header("X-Content-Type-Options", "nosniff")
                    .contentType(org.springframework.http.MediaType.APPLICATION_OCTET_STREAM)
                    .body(content);
        } catch (IOException e) {
            return org.springframework.http.ResponseEntity.notFound().build();
        }
    }

    public void activityValidate(Activity activity, BindingResult bindingResult)
    {
        try {
            GroovyClassLoader groovyClassLoader = new GroovyClassLoader();
            Class clazz = groovyClassLoader.parseClass(activity.getGroovyCode());

            Constructor cons = clazz.getDeclaredConstructor(ServiceProvider.class);
            cons.newInstance(serviceProvider);
        } catch (Exception e) {
            bindingResult.rejectValue("groovyCode", "activity.groovyCode", e.getMessage() + StacktraceUtil.getStackTrace(e));
        }

        if (activity.getCronSchedule() != null && !activity.getCronSchedule().isEmpty()) {
            try {
                CronExpression cronExpression = new CronExpression(activity.getCronSchedule());
            } catch (Exception e) {
                bindingResult.rejectValue("cronSchedule", "activity.cronSchedule","Cron Schedule not valid");
            }
        }
    }

    @GetMapping({"/activityrun/{id}"})
    public String activityRun(@PathVariable(value = "id", required = true) Long activityId)
    {
        Activity activity = activityDAO.getActivityForId(activityId);
        userScope.requireWrite(activity.getProject());

        if (activity.isProgram() && !ProgramSpec.stored(activity.getProgramSpec()).inputs.isEmpty()) {
            return "redirect:/activity/programrun/" + activityId;
        }

        startInstance(activity);

        // Straight to the activity's instances, where the new run and its console appear - not
        // back to page 1 of the list.
        return "redirect:/activity/activityinstances/" + activityId;
    }

    /** Starts one run of the activity (no parameters) - the list's play icon and the edit page's "Save & Run". */
    private void startInstance(Activity activity)
    {
        ActivityInstance activityInstance = new ActivityInstance();
        activityInstance.setActivity(activity);

        activityInstanceDAO.saveOrUpdateActivityInstance(activityInstance);

        activityInstanceRunner.runActivity(activityInstance);
    }

    @GetMapping({"/activityschedule/{id}"})
    public String activitySchedule(@PathVariable(value = "id", required = true) Long activityId)
    {
        Activity activity = activityDAO.getActivityForId(activityId);
        userScope.requireWrite(activity.getProject());
        activity.setCronScheduleEnabled(true);

        activityDAO.saveOrUpdateActivity(activity);

        schedulerService.scheduleActivity(activity);

        return "redirect:/activity/";
    }

    @GetMapping({"/activitydeleteschedule/{id}"})
    public String activityDeleteSchedule(@PathVariable(value = "id", required = true) Long activityId) throws SchedulerException
    {
        Activity activity = activityDAO.getActivityForId(activityId);
        userScope.requireWrite(activity.getProject());
        activity.setCronScheduleEnabled(false);

        schedulerService.deleteJob("Activity" + activity.getId().toString(),"Activities");

        activityDAO.saveOrUpdateActivity(activity);

        return "redirect:/activity/";
    }

    @GetMapping({"/activitydelete/{id}"})
    public String activityDelete(@PathVariable(value = "id", required = true) Long activityId, RedirectAttributes redirectAttributes)
    {
        Activity activity = activityDAO.getActivityForId(activityId);
        userScope.requireWrite(activity.getProject());
        if (activity.isProgram()) {
            containerProgramService.remove(activity.getProject(), ContainerProgramService.Type.ACTIVITY, activity.getProgramSlug(), activity.getGitPath(), "KSFX");
        } else if (ActivityGitRepositoryService.hasGitPath(activity.getGitPath()) && activityGitRepositoryService.isActive(activity.getProject())) {
            try {
                activityGitRepositoryService.deleteAndPush(activity.getProject(), activity.getGitPath(), "Delete activity: " + activity.getName());
            } catch (Exception e) {
                redirectAttributes.addFlashAttribute("gitSyncWarning", "Konnte Datei nicht aus Git löschen: " + e.getMessage());
            }
        }

        // Without this the scheduler kept firing a job whose activity no longer exists.
        try {
            schedulerService.deleteJob("Activity" + activity.getId().toString(), "Activities");
        } catch (SchedulerException e) {
            // nothing was scheduled
        }

        activityDAO.deleteActivity(activity);

        return "redirect:/activity/";
    }

    @GetMapping({"/activityrunwithparameters/{activityid}"})
    public String activityRunWithParameters(@PathVariable(value = "activityid", required = true) Long activityId, Model model, HttpServletRequest request)
    {
        if (request.getSession().getAttribute("activityInstance") == null || ((ActivityInstance) request.getSession().getAttribute("activityInstance")).getActivity().getId() != activityId) {
            ActivityInstance activityInstance = new ActivityInstance();
            activityInstance.setActivity(activityDAO.getActivityForId(activityId));
        userScope.requireWrite(activityInstance.getActivity().getProject());

            request.getSession().setAttribute("activityInstance", activityInstance);
        }

//        model.addAttribute("activityId",activityId);
        model.addAttribute("activityInstance", request.getSession().getAttribute("activityInstance"));

        return "activity/run_with_parameters";
    }

    @PostMapping({"/activityrunwithparameters/","/activityrunwithparameters/{activityid}"})
    public String activityRunWithParametersSubmit(@PathVariable(value = "activityid", required = false) Long activityId, @Valid @ModelAttribute ActivityInstance activityInstance, BindingResult bindingResult, Model model, HttpServletRequest request)
    {
        Long targetActivityId = activityInstance.getActivity() != null && activityInstance.getActivity().getId() != null ? activityInstance.getActivity().getId() : activityId;
        userScope.requireWrite(activityDAO.getActivityForId(targetActivityId).getProject());

        activityInstanceDAO.saveOrUpdateActivityInstance(activityInstance);

        System.out.println(activityInstance.getActivity());

        for (ActivityInstanceParameter activityInstanceParameter : activityInstance.getActivityInstanceParameters()) {

            System.out.println("Activity instance parameter " + activityInstanceParameter.getDataKey() + " / " + activityInstanceParameter.getDataValue());

            activityInstanceParameter.setActivityInstance(activityInstance);

            activityInstanceDAO.saveOrUpdateActivityInstanceParameter(activityInstanceParameter);
        }

        activityInstanceRunner.runActivity(activityInstanceDAO.getActivityInstanceForId(activityInstance.getId()));

        request.getSession().removeAttribute("activityInstance");

        model.addAttribute("started", true);

        return "activity/run_with_parameters";
    }

    @GetMapping({"/activityinstanceparameteradd/{activityid}"})
    public String activityRunWithParametersAddParameter(@PathVariable(value = "activityid", required = true) Long activityId, HttpServletRequest request)
    {
        userScope.requireWrite(activityDAO.getActivityForId(activityId).getProject());

        if (request.getSession().getAttribute("activityInstance") == null) {
            request.getSession().setAttribute("activityInstance", new ActivityInstance());
        }

        ActivityInstance activityInstance = (ActivityInstance) request.getSession().getAttribute("activityInstance");

        if (activityInstance.getActivityInstanceParameters() == null) {
            activityInstance.setActivityInstanceParameters(new ArrayList<ActivityInstanceParameter>());
        }

        activityInstance.getActivityInstanceParameters().add(new ActivityInstanceParameter());

        request.getSession().setAttribute("activityInstance", activityInstance);

        return "redirect:/activity/activityrunwithparameters/" + activityId;
    }

    @GetMapping({"/activityinstancedelete/{activityInstanceId}"})
    public String activityInstanceDelete(@PathVariable(value = "activityInstanceId", required = true) Long activityInstanceId)
    {
        ActivityInstance activityInstance = activityInstanceDAO.getActivityInstanceForId(activityInstanceId);
        userScope.requireWrite(activityInstance.getActivity().getProject());

        if (activityInstance.getActivity().isProgram()) {
            containerProgramService.discardRun(activityInstance.getActivity().getProject(), ContainerActivityExecution.runKeyFor(activityInstanceId));
        }

        activityInstanceDAO.deleteActivityInstance(activityInstance);

        return "redirect:/activity/activityinstances/" + activityInstance.getActivity().getId();
    }

    @GetMapping({"/activityinstanceterminate/{activityInstanceId}"})
    public String activityInstanceTerminate(@PathVariable(value = "activityInstanceId", required = true) Long activityInstanceId)
    {
        ActivityInstance activityInstance = activityInstanceDAO.getActivityInstanceForId(activityInstanceId);
        userScope.requireWrite(activityInstance.getActivity().getProject());
        activityInstanceRunner.terminateActivity(activityInstance);

        return "redirect:/activity/activityinstances/" + activityInstance.getActivity().getId();
    }
}
