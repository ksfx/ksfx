package ch.ksfx.services.program;

import ch.ksfx.dao.PublishingConfigurationDAO;
import ch.ksfx.dao.activity.ActivityDAO;
import ch.ksfx.model.Project;
import ch.ksfx.model.activity.Activity;
import ch.ksfx.model.publishing.PublishingConfiguration;
import ch.ksfx.model.publishing.PublishingVisibility;
import ch.ksfx.services.scheduler.SchedulerService;
import ch.ksfx.services.systemlogger.SystemLogger;
import org.springframework.stereotype.Service;

/**
 * The entry (activity or report) that belongs to a published program - the same for a program an
 * AI teammate published over its API and one a person published from a folder.
 *
 * <p>Who is the master of what: the program's files live in Git (or, without Git, in the published
 * folder); everything else lives in the entry. The ksfx.json is the delivery note - it is read when
 * a program is published, and only then. Publishing again therefore replaces name, description,
 * command, set-up, inputs and time limit with what the note says. Never taken from it after the
 * first time: the timetable (people set it on the entry). Not in it at all: a report's visibility,
 * layout and address.
 */
@Service
public class ProgramEntryService
{
    public static class Entry
    {
        public final ContainerProgramService.Type type;
        public final Long id;
        public final String name;
        public final String slug;
        public final String uri;
        public final boolean created;

        Entry(ContainerProgramService.Type type, Long id, String name, String slug, String uri, boolean created)
        {
            this.type = type;
            this.id = id;
            this.name = name;
            this.slug = slug;
            this.uri = uri;
            this.created = created;
        }
    }

    private final ContainerProgramService containerProgramService;
    private final ActivityDAO activityDAO;
    private final PublishingConfigurationDAO publishingConfigurationDAO;
    private final SchedulerService schedulerService;
    private final SystemLogger systemLogger;

    public ProgramEntryService(ContainerProgramService containerProgramService, ActivityDAO activityDAO,
                               PublishingConfigurationDAO publishingConfigurationDAO, SchedulerService schedulerService, SystemLogger systemLogger)
    {
        this.containerProgramService = containerProgramService;
        this.activityDAO = activityDAO;
        this.publishingConfigurationDAO = publishingConfigurationDAO;
        this.schedulerService = schedulerService;
        this.systemLogger = systemLogger;
    }

    /** Creates the entry for a program that was just published, or brings the existing one up to date. */
    public Entry save(Project project, ContainerProgramService.Published published)
    {
        // One entry per program: two publishes at the same moment must not both create it.
        synchronized (containerProgramService.lockFor(project, published.type, published.slug)) {
            return published.type == ContainerProgramService.Type.REPORT ? saveReport(project, published) : saveActivity(project, published);
        }
    }

    public Activity activityFor(Project project, String slug)
    {
        for (Activity candidate : activityDAO.getAllActivitiesForProject(project.getId())) {
            if (candidate.isProgram() && slug.equals(candidate.getProgramSlug())) {
                return candidate;
            }
        }

        return null;
    }

    public PublishingConfiguration reportFor(Project project, String slug)
    {
        for (PublishingConfiguration candidate : publishingConfigurationDAO.getAllPublishingConfigurationsForProject(project.getId())) {
            if (candidate.isProgram() && slug.equals(candidate.getProgramSlug())) {
                return candidate;
            }
        }

        return null;
    }

    private Entry saveActivity(Project project, ContainerProgramService.Published published)
    {
        Activity activity = activityFor(project, published.slug);
        boolean created = activity == null;

        if (created) {
            activity = new Activity();
            activity.setProject(project);
            activity.setKind("PROGRAM");
            activity.setProgramSlug(published.slug);
            activity.setGroovyCode("");

            if (published.spec.schedule != null) {
                activity.setCronSchedule(published.spec.schedule);
                activity.setCronScheduleEnabled(true);
            }
        } else {
            noteChangedByHand(published, activity.getName(), activity.getProgramSpec());
        }

        activity.setName(published.spec.name);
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

        return new Entry(published.type, activity.getId(), activity.getName(), published.slug, null, created);
    }

    private Entry saveReport(Project project, ContainerProgramService.Published published)
    {
        PublishingConfiguration report = reportFor(project, published.slug);
        boolean created = report == null;

        if (created) {
            report = new PublishingConfiguration();
            report.setProject(project);
            report.setKind("PROGRAM");
            report.setProgramSlug(published.slug);
            report.setPublishingStrategy("");
            report.setUri(freeUri(published.slug));
            report.setPublishingVisibility(PublishingVisibility.INTERN.toString());
            report.setLayoutIntegration("publishing_viewer_layout_integration_full.html");
            report.setEmbedInLayout(true);
            report.setAllowInternalLoad(true); // what a timetable needs to prepare the report in the background
        } else {
            noteChangedByHand(published, report.getName(), report.getProgramSpec());
        }

        report.setName(published.spec.name);
        report.setProgramSpec(published.spec.toJson());
        report.setGitPath(published.gitPath);
        publishingConfigurationDAO.saveOrUpdatePublishingConfiguration(report);

        return new Entry(published.type, report.getId(), report.getName(), published.slug, report.getUri(), created);
    }

    /**
     * The entry no longer says what the last publish put there: a person changed name, command,
     * set-up, inputs or time limit in KSFX. The new publish replaces that - and says so.
     */
    private void noteChangedByHand(ContainerProgramService.Published published, String entryName, String entrySpecJson)
    {
        if (published.previousSpecJson == null) {
            return;
        }

        ProgramSpec last = ProgramSpec.stored(published.previousSpecJson);
        ProgramSpec now = ProgramSpec.stored(entrySpecJson);
        now.name = last.name;       // the entry's name is compared on its own
        now.schedule = last.schedule; // and the timetable is never taken over again anyway

        boolean nameChanged = last.name != null && entryName != null && !last.name.equals(entryName);

        if (nameChanged || !last.toJson().equals(now.toJson())) {
            published.warnings.add("Somebody had changed this program's settings in KSFX (name, command, set-up, inputs or time limit) since it was last published. This publish replaced them with what " + ProgramSpec.FILE_NAME + " says"
                    + (nameChanged ? " - the name was \"" + entryName + "\"" : "") + ". If those changes should stay, put them into " + ProgramSpec.FILE_NAME + " and publish again.");
        }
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
}
