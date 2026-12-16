package ch.ksfx.controller.agentic;

import ch.ksfx.services.agentic.AgenticUsageStatsService;
import ch.ksfx.dao.AgenticAccessDAO;
import ch.ksfx.dao.AgentMessageDAO;
import ch.ksfx.dao.AgenticConfigDAO;
import ch.ksfx.model.AgentMessage;
import ch.ksfx.model.AgenticConfig;
import ch.ksfx.services.SystemEnvironment;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import jakarta.validation.Valid;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Controller
@RequestMapping("/admin/agentic")
public class AgenticConfigController
{
    private final AgenticConfigDAO agenticConfigDAO;
    private final AgenticUsageStatsService usageStatsService;
    private final SystemEnvironment systemEnvironment;

    @org.springframework.beans.factory.annotation.Autowired
    private AgenticAccessDAO agenticAccessDAO;

    @org.springframework.beans.factory.annotation.Autowired
    private ch.ksfx.services.agentic.VoiceUsageStatsService voiceUsageStatsService;

    public AgenticConfigController(AgenticConfigDAO agenticConfigDAO, AgenticUsageStatsService usageStatsService, SystemEnvironment systemEnvironment)
    {
        this.agenticConfigDAO = agenticConfigDAO;
        this.usageStatsService = usageStatsService;
        this.systemEnvironment = systemEnvironment;
    }

    @GetMapping("/")
    public String index(@RequestParam(value = "statsDate", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate statsDate, Model model)
    {
        AgenticConfig agenticConfig = agenticConfigDAO.getAgenticConfig();

        if (agenticConfig == null) {
            agenticConfig = new AgenticConfig();
        }

        if (agenticConfig.getWorkspaceRoot() == null || agenticConfig.getWorkspaceRoot().trim().isEmpty()) {
            agenticConfig.setWorkspaceRoot(systemEnvironment.getApplicationHomeDirectoryPath() + SystemEnvironment.FILE_SEPARATOR + "agentic-workspaces");
        }

        model.addAttribute("agenticConfig", agenticConfig);
        model.addAttribute("allAccesses", agenticAccessDAO.getAllAccesses()); // overview only - managed per project

        usageStatsService.addUsageStats(model, statsDate != null ? statsDate : LocalDate.now(), null);
        model.addAttribute("voiceStats", voiceUsageStatsService.stats());
        model.addAttribute("voiceDefaultModel", ch.ksfx.services.agentic.VoiceCleanupService.DEFAULT_MODEL);
        model.addAttribute("voiceDefaultModelSetupToken", ch.ksfx.services.agentic.VoiceCleanupService.DEFAULT_MODEL_SETUP_TOKEN);

        return "agentic/config/agentic_config";
    }

    @PostMapping("/")
    public String save(@Valid @ModelAttribute("agenticConfig") AgenticConfig agenticConfig, BindingResult bindingResult)
    {
        if (bindingResult.hasErrors()) {
            return "agentic/config/agentic_config";
        }

        if (agenticConfig.getVoiceApiKey() != null && agenticConfig.getVoiceApiKey().trim().isEmpty()) {
            agenticConfig.setVoiceApiKey(null);
        }

        if (agenticConfig.getVoiceModel() != null && agenticConfig.getVoiceModel().trim().isEmpty()) {
            agenticConfig.setVoiceModel(null);
        }

        agenticConfigDAO.saveOrUpdateAgenticConfig(agenticConfig);

        return "redirect:/admin/agentic/";
    }

}
