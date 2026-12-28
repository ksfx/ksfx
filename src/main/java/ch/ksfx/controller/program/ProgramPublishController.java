package ch.ksfx.controller.program;

import ch.ksfx.model.Project;
import ch.ksfx.model.activity.Activity;
import ch.ksfx.model.publishing.PublishingConfiguration;
import ch.ksfx.services.program.ContainerProgramService;
import ch.ksfx.services.program.ProgramEntryService;
import ch.ksfx.services.project.ProjectContextService;
import ch.ksfx.services.project.UserScope;
import ch.ksfx.services.systemlogger.SystemLogger;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * "New activity" / "New report" in a workspace with container isolation. What they do is a program
 * in the container, so there are two ways to a new one: an AI teammate builds and publishes it
 * (AgentProgramApiController), or a person publishes a folder of the workspace that holds a program
 * - the same step with the same checks, done by hand.
 */
@Controller
@RequestMapping("/programs")
public class ProgramPublishController
{
    private final ContainerProgramService containerProgramService;
    private final ProgramEntryService programEntryService;
    private final ProjectContextService projectContextService;
    private final UserScope userScope;
    private final SystemLogger systemLogger;

    @org.springframework.beans.factory.annotation.Autowired
    private ch.ksfx.services.ServerTexts serverTexts;

    public ProgramPublishController(ContainerProgramService containerProgramService, ProgramEntryService programEntryService,
                                    ProjectContextService projectContextService, UserScope userScope, SystemLogger systemLogger)
    {
        this.containerProgramService = containerProgramService;
        this.programEntryService = programEntryService;
        this.projectContextService = projectContextService;
        this.userScope = userScope;
        this.systemLogger = systemLogger;
    }

    @GetMapping("/new")
    public String form(@RequestParam(value = "type", defaultValue = "activity") String type, Model model)
    {
        boolean report = isReport(type);
        Project project = projectContextService.current();

        // Without a container there are no programs: the old page is the way to a new entry there.
        if (project == null || !containerProgramService.available(project)) {
            return report ? "redirect:/publishing/publishingconfigurationedit" : "redirect:/activity/activityedit";
        }

        fill(model, project, report);

        return "program/program_new";
    }

    @PostMapping("/new")
    public String publish(@RequestParam(value = "type", defaultValue = "activity") String type,
                          @RequestParam(value = "path", required = false) String path,
                          @RequestParam(value = "otherPath", required = false) String otherPath,
                          Model model, RedirectAttributes redirectAttributes)
    {
        boolean report = isReport(type);
        Project project = projectContextService.current();

        if (project == null || !containerProgramService.available(project)) {
            return report ? "redirect:/publishing/" : "redirect:/activity/";
        }

        userScope.requireWrite(project);

        // A folder typed in wins over the one ticked in the list.
        String typed = otherPath == null ? "" : otherPath.trim();
        String folder = !typed.isEmpty() ? typed : (path == null ? "" : path.trim());
        String problem = null;
        ContainerProgramService.Published published = null;

        if (folder.isEmpty()) {
            problem = serverTexts.tr("Choose a folder.");
        } else {
            try {
                published = containerProgramService.publish(project, null, WHO.apply(userScope),
                        report ? ContainerProgramService.Type.REPORT : ContainerProgramService.Type.ACTIVITY, folder, null);
            } catch (IllegalArgumentException e) {
                problem = forPeople(e.getMessage());
            } catch (Exception e) {
                systemLogger.logMessage("PROGRAM", "Publishing a program from a folder failed (workspace " + project.getId() + ")", e);
                problem = "Could not publish: " + e.getMessage();
            }
        }

        if (problem != null) {
            model.addAttribute("chosen", path);
            model.addAttribute("otherPath", typed);
            fill(model, project, report);
            model.addAttribute("publishError", serverTexts.tr(problem));

            return "program/program_new";
        }

        ProgramEntryService.Entry entry = programEntryService.save(project, published);

        if (!published.warnings.isEmpty()) {
            redirectAttributes.addFlashAttribute("gitSyncWarning", String.join(" ", published.warnings));
        }

        redirectAttributes.addFlashAttribute("resultMessage", serverTexts.tr(entry.created ? "Published." : "Published again."));

        return report ? "redirect:/publishing/publishingconfigurationedit/" + entry.id : "redirect:/activity/activityedit/" + entry.id;
    }

    private static final java.util.function.Function<UserScope, String> WHO = scope -> {
        try {
            return scope.currentUser().getUsername();
        } catch (Exception e) {
            return "a person";
        }
    };

    private void fill(Model model, Project project, boolean report)
    {
        List<ContainerProgramService.Candidate> candidates = containerProgramService.candidates(project);
        Map<String, String> existing = new HashMap<>();

        for (ContainerProgramService.Candidate candidate : candidates) {
            if (report) {
                PublishingConfiguration entry = programEntryService.reportFor(project, candidate.slug);

                if (entry != null) {
                    existing.put(candidate.slug, entry.getName());
                }
            } else {
                Activity entry = programEntryService.activityFor(project, candidate.slug);

                if (entry != null) {
                    existing.put(candidate.slug, entry.getName());
                }
            }
        }

        model.addAttribute("report", report);
        model.addAttribute("candidates", candidates);
        model.addAttribute("existing", existing);
        model.addAttribute("canWrite", projectContextService.canWrite());
        model.addAttribute("example", "{\n  \"name\": \"" + (report ? "Sales this week" : "Daily closing") + "\",\n  \"command\": \"python3 main.py\"\n}");

        if (!model.containsAttribute("chosen")) {
            model.addAttribute("chosen", "");
            model.addAttribute("otherPath", "");
        }
    }

    private static boolean isReport(String type)
    {
        return type != null && type.trim().toLowerCase().startsWith("report");
    }

    /** The messages of publishing are written for an agent calling the API ("path" is its field, its working folder its base). */
    private static String forPeople(String message)
    {
        if (message == null) {
            return "Could not publish this folder.";
        }

        if (message.startsWith("\"path\" is required")) {
            return "Choose a folder.";
        }

        if (message.startsWith("\"path\" must be inside the workspace")) {
            return "The folder must be inside the workspace, e.g. \"shared/monthly-sales\".";
        }

        return message.replace("\"path\" must point to", "It must be")
                .replace("Build the program in your working folder and publish it from there.", "Publish from the folder the program was prepared in.");
    }
}
