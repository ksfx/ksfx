package ch.ksfx.controller.agentic;

import ch.ksfx.dao.PublishingConfigurationDAO;
import ch.ksfx.dao.activity.ActivityDAO;
import ch.ksfx.model.Agent;
import ch.ksfx.model.Project;
import ch.ksfx.model.activity.Activity;
import ch.ksfx.model.publishing.PublishingConfiguration;
import ch.ksfx.model.publishing.PublishingVisibility;
import ch.ksfx.services.program.ContainerProgramService;
import ch.ksfx.services.program.ProgramSpec;
import ch.ksfx.services.scheduler.SchedulerService;
import ch.ksfx.services.systemlogger.SystemLogger;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * How an AI teammate in an isolated workspace turns something it built into an activity or a
 * report people can start and open without it: it publishes the program's folder. KSFX takes a copy
 * (see ContainerProgramService) and creates or refreshes the entry - in the same tables as the
 * Groovy activities and reports, as kind PROGRAM. People own the entry afterwards (name, timetable,
 * visibility); publishing again only replaces the program and its description.
 */
@RestController
@RequestMapping("/agentic/api/programs")
public class AgentProgramApiController
{
    private final ContainerProgramService containerProgramService;
    private final ActivityDAO activityDAO;
    private final PublishingConfigurationDAO publishingConfigurationDAO;
    private final SchedulerService schedulerService;
    private final SystemLogger systemLogger;

    @org.springframework.beans.factory.annotation.Autowired
    private ch.ksfx.services.agentic.AgentApiAuth agentApiAuth;

    public AgentProgramApiController(ContainerProgramService containerProgramService, ActivityDAO activityDAO,
                                     PublishingConfigurationDAO publishingConfigurationDAO, SchedulerService schedulerService, SystemLogger systemLogger)
    {
        this.containerProgramService = containerProgramService;
        this.activityDAO = activityDAO;
        this.publishingConfigurationDAO = publishingConfigurationDAO;
        this.schedulerService = schedulerService;
        this.systemLogger = systemLogger;
    }

    public static class PublishRequest
    {
        public String type;
        public String path;
        public String slug;
    }

    @GetMapping
    public ResponseEntity<?> list(HttpServletRequest request)
    {
        Agent agent = agentApiAuth.authenticate(request);

        if (agent == null) {
            return unauthorized();
        }

        Project project = agent.getProject();
        List<Map<String, Object>> programs = new ArrayList<>();

        if (project != null) {
            for (Activity activity : activityDAO.getAllActivitiesForProject(project.getId())) {
                if (activity.isProgram()) {
                    programs.add(describe("activity", activity.getId(), activity.getName(), activity.getProgramSlug(), null));
                }
            }

            for (PublishingConfiguration report : publishingConfigurationDAO.getAllPublishingConfigurationsForProject(project.getId())) {
                if (report.isProgram()) {
                    programs.add(describe("report", report.getId(), report.getName(), report.getProgramSlug(), report.getUri()));
                }
            }
        }

        return ResponseEntity.ok(programs);
    }

    @PostMapping
    public ResponseEntity<?> publish(HttpServletRequest request, @RequestBody PublishRequest body)
    {
        Agent agent = agentApiAuth.authenticate(request);

        if (agent == null) {
            return unauthorized();
        }

        if (agent.getProject() == null || !containerProgramService.available(agent.getProject())) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(error("Programs can only be published in a workspace with container isolation."));
        }

        ContainerProgramService.Published published;

        try {
            published = containerProgramService.publish(agent, ContainerProgramService.Type.of(body != null ? body.type : null), body.path, body.slug);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(error(e.getMessage()));
        } catch (Exception e) {
            systemLogger.logMessage("PROGRAM", "Publishing a program failed (agent " + agent.getId() + ")", e);

            return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(error("Could not publish: " + e.getMessage()));
        }

        Map<String, Object> answer;

        // One entry per program: two publishes at the same moment must not both create it.
        synchronized (containerProgramService.lockFor(agent.getProject(), published.type, published.slug)) {
            answer = published.type == ContainerProgramService.Type.REPORT ? saveReport(agent.getProject(), published) : saveActivity(agent.getProject(), published);
        }

        answer.put("files", published.files);
        answer.put("git", published.gitPath != null);

        return ResponseEntity.ok(answer);
    }

    private Map<String, Object> saveActivity(Project project, ContainerProgramService.Published published)
    {
        Activity activity = null;

        for (Activity candidate : activityDAO.getAllActivitiesForProject(project.getId())) {
            if (candidate.isProgram() && published.slug.equals(candidate.getProgramSlug())) {
                activity = candidate;
                break;
            }
        }

        boolean created = activity == null;

        if (created) {
            activity = new Activity();
            activity.setProject(project);
            activity.setName(published.spec.name);
            activity.setKind("PROGRAM");
            activity.setProgramSlug(published.slug);
            activity.setGroovyCode("");

            if (published.spec.schedule != null) {
                activity.setCronSchedule(published.spec.schedule);
                activity.setCronScheduleEnabled(true);
            }
        }

        activity.setProgramSpec(published.spec.toJson());
        activity.setGitPath(published.gitPath);
        activityDAO.saveOrUpdateActivity(activity);

        if (created && activity.getCronScheduleEnabled()) {
            try {
                schedulerService.scheduleActivity(activity);
            } catch (Exception e) {
                systemLogger.logMessage("PROGRAM", "Could not schedule the new program activity " + activity.getId(), e);
            }
        }

        Map<String, Object> answer = describe("activity", activity.getId(), activity.getName(), published.slug, null);
        answer.put("created", created);
        answer.put("page", "/activity/activityinstances/" + activity.getId());

        return answer;
    }

    private Map<String, Object> saveReport(Project project, ContainerProgramService.Published published)
    {
        PublishingConfiguration report = null;

        for (PublishingConfiguration candidate : publishingConfigurationDAO.getAllPublishingConfigurationsForProject(project.getId())) {
            if (candidate.isProgram() && published.slug.equals(candidate.getProgramSlug())) {
                report = candidate;
                break;
            }
        }

        boolean created = report == null;

        if (created) {
            report = new PublishingConfiguration();
            report.setProject(project);
            report.setName(published.spec.name);
            report.setKind("PROGRAM");
            report.setProgramSlug(published.slug);
            report.setPublishingStrategy("");
            report.setUri(freeUri(published.slug));
            report.setPublishingVisibility(PublishingVisibility.INTERN.toString());
            report.setLayoutIntegration("publishing_viewer_layout_integration_full.html");
            report.setEmbedInLayout(true);
            report.setAllowInternalLoad(true); // what a timetable needs to prepare the report in the background
        }

        report.setProgramSpec(published.spec.toJson());
        report.setGitPath(published.gitPath);
        publishingConfigurationDAO.saveOrUpdatePublishingConfiguration(report);

        Map<String, Object> answer = describe("report", report.getId(), report.getName(), published.slug, report.getUri());
        answer.put("created", created);

        return answer;
    }

    /** The viewer finds a report by this address: no "-" (read as report-resource) and not only digits (read as an id). */
    private String freeUri(String slug)
    {
        String base = slug.replace('-', '_');
        base = base.matches("\\d+") ? "report_" + base : base;
        String uri = base;

        for (int n = 2; publishingConfigurationDAO.getPublishingConfigurationForUri(uri) != null; n++) {
            uri = base + "_" + n;
        }

        return uri;
    }

    private Map<String, Object> describe(String type, Long id, String name, String slug, String uri)
    {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("type", type);
        entry.put("id", id);
        entry.put("name", name);
        entry.put("slug", slug);
        entry.put("folder", "shared/" + ContainerProgramService.PUBLISHED_DIRECTORY + "/" + ("report".equals(type) ? "reports" : "activities") + "/" + slug);

        if (uri != null) {
            entry.put("page", "/publishing/publicationviewer/0/" + uri);
        }

        return entry;
    }

    private ResponseEntity<?> unauthorized()
    {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(error("Unauthorized"));
    }

    private Map<String, String> error(String message)
    {
        Map<String, String> body = new LinkedHashMap<>();
        body.put("error", message);

        return body;
    }
}
