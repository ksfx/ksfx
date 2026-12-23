package ch.ksfx.controller;

import ch.ksfx.dao.NoteDAO;
import ch.ksfx.dao.PublishingConfigurationDAO;
import ch.ksfx.dao.activity.ActivityDAO;
import ch.ksfx.model.activity.Activity;
import ch.ksfx.model.publishing.PublishingConfiguration;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * The notes attached to an activity or a publishing configuration, shown in the modal of their
 * list pages. (Time series, spidering and resource loader plugin notes went with those features.)
 */
@Controller
@RequestMapping("/noteviewer")
public class NoteViewerController
{
    private final ActivityDAO activityDAO;
    private final PublishingConfigurationDAO publishingConfigurationDAO;
    private final NoteDAO noteDAO;

    public NoteViewerController(ActivityDAO activityDAO, PublishingConfigurationDAO publishingConfigurationDAO, NoteDAO noteDAO)
    {
        this.activityDAO = activityDAO;
        this.publishingConfigurationDAO = publishingConfigurationDAO;
        this.noteDAO = noteDAO;
    }

    @GetMapping("/")
    public String viewNote(@RequestParam(name = "activityId", required = false) Long activityId,
                           @RequestParam(name = "publishingConfigurationId", required = false) Long publishingConfigurationId,
                           Model model)
    {
        Activity activity = activityId != null ? activityDAO.getActivityForId(activityId) : null;
        PublishingConfiguration publishingConfiguration = publishingConfigurationId != null
                ? publishingConfigurationDAO.getPublishingConfigurationForId(publishingConfigurationId) : null;

        String entityType = null;
        Long entityId = null;
        String name = "";

        if (activity != null) {
            entityId = activityId;
            entityType = "activity";
            name = activity.getName();
        }

        if (publishingConfiguration != null) {
            entityId = publishingConfigurationId;
            entityType = "publishingConfiguration";
            name = publishingConfiguration.getName();
        }

        model.addAttribute("name", name);
        model.addAttribute("mainNotes", noteDAO.searchNotes(null, null, activity, publishingConfiguration, true));
        model.addAttribute("relatedNotes", noteDAO.searchNotes(null, null, activity, publishingConfiguration, false));
        model.addAttribute("entityId", entityId);
        model.addAttribute("entityType", entityType);

        return "note_viewer";
    }
}
