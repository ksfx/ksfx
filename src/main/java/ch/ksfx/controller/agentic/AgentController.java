package ch.ksfx.controller.agentic;

import ch.ksfx.services.agentic.EffectiveModelService;
import ch.ksfx.services.agentic.AgenticAccessService;
import ch.ksfx.services.agentic.AgenticUsageStatsService;
import ch.ksfx.dao.AgenticAccessDAO;
import ch.ksfx.dao.AgentUnitDAO;
import ch.ksfx.model.AgentUnit;
import ch.ksfx.services.agentic.AgentUnitService;
import ch.ksfx.model.AgenticAccess;
import ch.ksfx.model.AgenticProvider;
import org.springframework.beans.factory.annotation.Autowired;
import ch.ksfx.services.project.UserScope;
import ch.ksfx.services.project.ProjectContextService;
import ch.ksfx.dao.AgentDAO;
import ch.ksfx.dao.AgentMessageDAO;
import ch.ksfx.dao.AgentScheduleDAO;
import ch.ksfx.dao.AgenticConfigDAO;
import ch.ksfx.dao.ProjectDAO;
import ch.ksfx.model.Agent;
import ch.ksfx.model.AgentMessage;
import ch.ksfx.model.AgentSchedule;
import ch.ksfx.model.AgenticConfig;
import ch.ksfx.model.Project;
import ch.ksfx.services.agentic.AgentWorkspaceService;
import ch.ksfx.services.agentic.AgentTurnService;
import ch.ksfx.services.scheduler.SchedulerService;
import ch.ksfx.util.StacktraceUtil;
import org.quartz.SchedulerException;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.MediaTypeFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.util.AntPathMatcher;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;

@Controller
@RequestMapping("/agentic")
public class AgentController
{
    @org.springframework.beans.factory.annotation.Autowired
    private EffectiveModelService effectiveModelService;

    @Autowired
    private ch.ksfx.services.ServerTexts serverTexts;

    @Autowired
    private AgenticAccessService agenticAccessService;

    @Autowired
    private AgenticAccessDAO agenticAccessDAO;

    @Autowired
    private AgentUnitService agentUnitService;

    @Autowired
    private AgentUnitDAO agentUnitDAO;

    @Autowired
    private AgenticUsageStatsService agenticUsageStatsService;

    @Autowired
    private UserScope userScope;

    private final AgentDAO agentDAO;
    private final ProjectContextService projectContextService;
    private final AgentMessageDAO agentMessageDAO;
    private final AgenticConfigDAO agenticConfigDAO;
    private final ProjectDAO projectDAO;
    private final AgentWorkspaceService agentWorkspaceService;
    private final AgentTurnService agentTurnService;
    private final AgentScheduleDAO agentScheduleDAO;
    private final SchedulerService schedulerService;

    public AgentController(AgentDAO agentDAO,
                            AgentMessageDAO agentMessageDAO,
                            AgenticConfigDAO agenticConfigDAO,
                            ProjectDAO projectDAO,
                            AgentWorkspaceService agentWorkspaceService,
                            AgentTurnService agentTurnService,
                            AgentScheduleDAO agentScheduleDAO,
                            SchedulerService schedulerService, ProjectContextService projectContextService)
    {
        this.agentDAO = agentDAO;
        this.projectContextService = projectContextService;
        this.agentMessageDAO = agentMessageDAO;
        this.agenticConfigDAO = agenticConfigDAO;
        this.projectDAO = projectDAO;
        this.agentWorkspaceService = agentWorkspaceService;
        this.agentTurnService = agentTurnService;
        this.agentScheduleDAO = agentScheduleDAO;
        this.schedulerService = schedulerService;
    }

    /**
     * "Agentic" in the main nav used to land on a standalone list/table page (agent.html, since
     * removed) before you could actually talk to an agent - one extra click for the common case.
     * Now it goes straight to a chat window; the sidebar there already covers everything that page
     * offered (grouped agent list, New Agent, chat/edit navigation) except Delete, which moved to
     * the edit page, and Settings/Projects links, which moved to the sidebar footer.
     */
    @GetMapping("/")
    public String index()
    {
        return redirectToFirstAgentOrNew();
    }

    /** The current project's first agent, or the new-agent form pre-set to the current project if it has none yet. */
    private String redirectToFirstAgentOrNew()
    {
        Project project = projectContextService.current();
        List<Agent> agents = project != null ? agentDAO.getAgentsForProject(project.getId()) : agentDAO.getAllAgents();

        if (agents.isEmpty()) {
            return project != null ? "redirect:/agentic/edit?projectId=" + project.getId() : "redirect:/agentic/edit";
        }

        return "redirect:/agentic/chat/" + agents.get(0).getId();
    }

    /**
     * {@code projectId} (optional, new agents only) pre-selects the project in the form - the
     * sidebar's "New Agent" button passes the project currently shown, so an agent created from
     * within a project lands in that project instead of "Ungrouped".
     */
    @GetMapping({"/edit", "/edit/{id}"})
    public String edit(@PathVariable(value = "id", required = false) Long agentId, Model model)
    {
        Agent agent = agentId != null ? agentDAO.getAgentForId(agentId) : new Agent();

        // A new agent is always created in the CURRENT project (KSFX issue #19) - no project
        // choice on the form, and no ?projectId= that could name a project the user only reads.
        if (agentId == null) {
            agent.setProject(projectContextService.current());
        }

        userScope.requireManage(agent.getProject()); // agents are project configuration (OWNER)

        model.addAttribute("agent", agent);
        model.addAttribute("autoAppendedSystemPrompt", agentTurnService.buildAutoAppendedSystemPrompt(agent));
        model.addAttribute("effectiveModel", effectiveModelService.effectiveModelFor(agent));
        model.addAttribute("lastActualModel", agent.getId() != null ? effectiveModelService.lastActualModelFor(agent) : null);
        addAccessChoices(agent, model);

        return "agentic/agent/agent_edit";
    }

    @PostMapping({"/edit", "/edit/{id}"})
    public String submit(@PathVariable(value = "id", required = false) Long agentId, @Valid @ModelAttribute Agent agent, BindingResult bindingResult,
                         @RequestParam(value = "agenticAccessId", required = false) Long agenticAccessId,
                         @RequestParam(value = "agentUnitId", required = false) String agentUnitId,
                         @RequestParam(value = "newUnitName", required = false) String newUnitName,
                         Model model, RedirectAttributes redirectAttributes, HttpServletRequest request)
    {
        if (bindingResult.hasErrors()) {
            model.addAttribute("autoAppendedSystemPrompt", agentTurnService.buildAutoAppendedSystemPrompt(agent));
            addAccessChoices(agent.getId() != null ? agentDAO.getAgentForId(agent.getId()) : agent, model);
            return "agentic/agent/agent_edit";
        }

        boolean isNew = agent.getId() == null;

        // agent is a freshly-bound object containing only the submitted form fields - workspacePath,
        // claudeSessionId and apiToken are read-only display values, not <input>s, so without this
        // they'd be silently wiped to null on every edit.
        Agent previousAgent = isNew ? null : agentDAO.getAgentForId(agent.getId());

        if (previousAgent != null) {
            userScope.requireManage(previousAgent.getProject());
        }

        // The form carries no project (KSFX issue #19): an existing agent keeps its project - moving
        // is the Assignments screen's job - and a new one lands in the current project, which the
        // user must OWN.
        if (previousAgent != null) {
            agent.setProject(previousAgent.getProject());
        } else {
            agent.setProject(projectContextService.current());
            userScope.requireManage(agent.getProject());
        }
        if (previousAgent != null) {
            agent.setWorkspacePath(previousAgent.getWorkspacePath());
            agent.setClaudeSessionId(previousAgent.getClaudeSessionId());
            agent.setApiToken(previousAgent.getApiToken());
            agent.setCreatedAt(previousAgent.getCreatedAt());
        }

        // Every agent names its access - there is no default (Kejo, 2026-11-17). Only an access of
        // the agent's own project counts; without one the form comes back with a clear message.
        AgenticAccess chosenAccess = agenticAccessId != null ? agenticAccessDAO.getAgenticAccessForId(agenticAccessId) : null;
        boolean accessValid = chosenAccess != null && agent.getProject() != null
                && agenticAccessService.accessesFor(agent.getProject()).stream().anyMatch(x -> x.getId().equals(chosenAccess.getId())); // own ones, plus KSFX's for an entitled account

        // The form offers the KSFX permission modes only; anything else would run silently as "default".
        boolean permissionValid = agent.getPermissionMode() == null || agent.getPermissionMode().trim().isEmpty()
                || AgenticProvider.isPermissionMode(agent.getPermissionMode().trim());

        if (!accessValid || !permissionValid) {
            if (!permissionValid) {
                model.addAttribute("permissionError", "Unknown permission mode '" + agent.getPermissionMode() + "' - choose one of the list.");
            }
            agent.setAgenticAccess(accessValid ? chosenAccess : null);
            model.addAttribute("agent", agent);
            model.addAttribute("autoAppendedSystemPrompt", agentTurnService.buildAutoAppendedSystemPrompt(agent));
            model.addAttribute("effectiveModel", effectiveModelService.effectiveModelFor(agent));
            model.addAttribute("lastActualModel", isNew ? null : effectiveModelService.lastActualModelFor(agent));
            addAccessChoices(agent, model);
            if (!accessValid) {
                model.addAttribute("accessError", agenticAccessService.accessesFor(agent.getProject()).isEmpty()
                        ? "This project has no access yet - add one on the project's Agentic Settings page first."
                        : "Please choose the access this agent runs on.");
            }

            return "agentic/agent/agent_edit";
        }

        agent.setAgenticAccess(chosenAccess);
        agent.setAgentUnit(chosenUnit(agent, agentUnitId, newUnitName));

        // A session belongs to one CLI: on an access of another provider the agent starts a new
        // conversation (its chat history in KSFX stays) - never hand a Claude session id to Codex.
        // Codex keeps its threads per access (shared CODEX_HOME, see CodexProvider), so another
        // Codex access cannot resume them either.
        if (previousAgent != null && previousAgent.getAgenticAccess() != null
                && (previousAgent.getAgenticAccess().getProvider() != chosenAccess.getProvider()
                    || (chosenAccess.getProvider() == AgenticProvider.CODEX && !previousAgent.getAgenticAccess().getId().equals(chosenAccess.getId())))) {
            agent.setClaudeSessionId(null);
        }

        if (isNew) {
            agent.setCreatedAt(new Date());
        }

        agentDAO.saveOrUpdateAgent(agent);

        if (isNew) {
            AgenticConfig config = agenticConfigDAO.getAgenticConfig();

            if (config != null && config.getWorkspaceRoot() != null && !config.getWorkspaceRoot().isEmpty()) {
                try {
                    agent.setWorkspacePath(agentWorkspaceService.ensureWorkspace(agent, config).toString());
                    agentDAO.saveOrUpdateAgent(agent);
                } catch (Exception e) {
                    redirectAttributes.addFlashAttribute("resultError", true);
                    redirectAttributes.addFlashAttribute("resultMessage", "Agent created, but workspace directory could not be created: " + e.getMessage() + StacktraceUtil.getStackTrace(e));
                }
            }
        } else if (previousAgent != null) {
            AgenticConfig config = agenticConfigDAO.getAgenticConfig();

            if (config != null) {
                try {
                    Path oldWorkspace = agentWorkspaceService.resolveWorkspace(previousAgent, config);
                    Path newWorkspace = agentWorkspaceService.resolveWorkspace(agent, config);

                    agentWorkspaceService.moveWorkspaceIfNeeded(oldWorkspace, newWorkspace);
                    // The CLI state (transcripts, memory) travels with the agent, same rule as the workspace.
                    agentWorkspaceService.moveWorkspaceIfNeeded(agentWorkspaceService.resolveProviderDir(previousAgent, config), agentWorkspaceService.resolveProviderDir(agent, config));
                    agent.setWorkspacePath(newWorkspace.toString());
                    agentDAO.saveOrUpdateAgent(agent);
                } catch (IOException e) {
                    redirectAttributes.addFlashAttribute("resultError", true);
                    redirectAttributes.addFlashAttribute("resultMessage", "Agent updated, but workspace could not be moved: " + e.getMessage());
                }
            }
        }

        // Simple level: saving is done, so go where one works with the teammate - and say that it worked
        // (the classic UI stays on the form, as before).
        if (ch.ksfx.services.DisplayModeInterceptor.newInterface(request) && !redirectAttributes.getFlashAttributes().containsKey("resultMessage")) {
            redirectAttributes.addFlashAttribute("resultMessage", serverTexts.tr("Saved."));
            return "redirect:/agentic/chat/" + agent.getId();
        }

        return "redirect:/agentic/edit/" + agent.getId();
    }

    /**
     * The unit picked on the edit form: "" = none, "new" = the typed name (found or created in the
     * agent's project), else the id of one of the project's units. Anything else counts as none.
     */
    private AgentUnit chosenUnit(Agent agent, String agentUnitId, String newUnitName)
    {
        if (agent.getProject() == null || agentUnitId == null || agentUnitId.isEmpty()) {
            return null;
        }

        if ("new".equals(agentUnitId)) {
            return newUnitName != null && !newUnitName.trim().isEmpty() ? agentUnitService.findOrCreate(agent.getProject(), newUnitName) : null;
        }

        try {
            AgentUnit unit = agentUnitDAO.getAgentUnitForId(Long.valueOf(agentUnitId));

            return unit != null && unit.getProject().getId().equals(agent.getProject().getId()) ? unit : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** The access part of the edit form: the project's accesses, the agent's effective access and its usage - plus the unit choices. */
    private void addAccessChoices(Agent agent, Model model)
    {
        model.addAttribute("units", agentUnitService.unitsFor(agent != null ? agent.getProject() : null));
        List<AgenticAccess> accesses = agenticAccessService.accessesFor(agent != null ? agent.getProject() : null);
        model.addAttribute("accesses", accesses);
        model.addAttribute("effectiveAccess", agenticAccessService.effectiveAccessFor(agent));
        model.addAttribute("agentUsage", agent != null && agent.getId() != null ? agenticUsageStatsService.usageForAgent(agent.getId()) : null);
    }

    @GetMapping("/delete/{id}")
    public String delete(@PathVariable(value = "id") Long agentId, RedirectAttributes redirectAttributes) throws SchedulerException
    {
        Agent agent = agentDAO.getAgentForId(agentId);
        userScope.requireManage(agent.getProject());
        // Remove any live Quartz jobs for this agent's schedules before the cascade delete removes
        // their rows, so nothing orphaned lingers in the in-memory scheduler until next restart.
        for (AgentSchedule schedule : agentScheduleDAO.getSchedulesForAgent(agentId)) {
            schedulerService.deleteJob("AgentSchedule" + schedule.getId(), "AgentSchedules");
        }

        agentDAO.deleteAgent(agent);

        redirectAttributes.addFlashAttribute("resultMessage", "Agent deleted.");

        // Not a plain "redirect:/agentic/" - that would cost a second hop through index()'s own
        // redirect, and flash attributes don't survive a redirect they weren't re-added for.
        return redirectToFirstAgentOrNew();
    }

    @GetMapping("/edit/{id}/reset-session")
    public String resetSession(@PathVariable(value = "id") Long agentId, RedirectAttributes redirectAttributes)
    {
        Agent agent = agentDAO.getAgentForId(agentId);
        userScope.requireManage(agent.getProject());
        if (agentTurnService.isRunning(agentId)) {
            redirectAttributes.addFlashAttribute("resultError", true);
            redirectAttributes.addFlashAttribute("resultMessage", "Agent is currently busy with a turn - try again once it finishes.");
        } else {
            agentTurnService.resetSession(agent);
            redirectAttributes.addFlashAttribute("resultMessage", "Session reset. The next message will start a new conversation; chat history is preserved.");
        }

        return "redirect:/agentic/edit/" + agentId;
    }

    /**
     * Also the "load older" page size (see {@link #olderMessages}) - both draw from the same
     * conversation, same page shape, no reason for them to differ.
     */
    private static final int MESSAGE_PAGE_SIZE = 25;

    @GetMapping("/chat/{id}")
    public String chat(@PathVariable(value = "id") Long agentId, Model model)
    {
        Agent agent = agentDAO.getAgentForId(agentId);
        List<AgentMessage> messages = agentMessageDAO.getRecentMessagesForAgent(agentId, MESSAGE_PAGE_SIZE);

        // The sidebar shows ONE project at a time - the one the open agent belongs to - with a
        // switcher on top, same pattern as the wiki and issue-tracker sidebars (one wiki/tracker at
        // a time instead of everything stacked). "Ungrouped" (agents without a project) is a
        // pseudo-project in that switcher, only offered while such agents exist.
        // Deep links win: opening an agent switches the session's project to the agent's (the
        // header switcher is the one visible place for that), and the sidebar lists that project.
        projectContextService.follow(agent.getProject());
        Project currentProject = projectContextService.current();
        List<Agent> sidebarAgents = currentProject != null ? agentDAO.getAgentsForProject(currentProject.getId()) : agentDAO.getAllAgents();

        boolean agentRunning = agentTurnService.isRunning(agentId);
        AgentTurnService.PartialTurn partialTurn = agentRunning ? agentTurnService.getPartialTurn(agentId) : null;

        model.addAttribute("agent", agent);
        model.addAttribute("effectiveModel", effectiveModelService.effectiveModelFor(agent));
        model.addAttribute("lastActualModel", effectiveModelService.lastActualModelFor(agent));
        model.addAttribute("effectiveAccess", agenticAccessService.effectiveAccessFor(agent));
        model.addAttribute("messages", messages);
        // A full page (exactly MESSAGE_PAGE_SIZE rows) doesn't *guarantee* there's an older message
        // still to load - the conversation could happen to have exactly that many - but it's the
        // cheap, no-extra-query heuristic: worst case, one "Load older" click comes back empty and
        // the button hides itself (see agentic-chat.js), instead of paying for a COUNT(*) up front
        // on every single chat-page load just to get that one edge case exactly right.
        model.addAttribute("hasMoreOlderMessages", messages.size() == MESSAGE_PAGE_SIZE);
        model.addAttribute("agentRunning", agentRunning);
        model.addAttribute("queuedMessages", agentTurnService.getQueuedMessages(agentId));
        // Both null (not just agentRunning itself) when nothing's actually running yet - executeTurn
        // registers the RunningTurnState a moment after runningStatus, so there's a brief window
        // where isRunning() is already true but getPartialTurn() is still null; the template/JS
        // treat that the same as "no output yet, but still show the busy indicator".
        model.addAttribute("partialText", partialTurn != null ? partialTurn.getText() : null);
        model.addAttribute("partialToolActivity", partialTurn != null ? partialTurn.getToolActivityJson() : null);
        model.addAttribute("sidebarAgents", sidebarAgents);
        model.addAttribute("sidebar", agentUnitService.sidebarFor(sidebarAgents));

        return "agentic/agent/agent_chat";
    }

    /**
     * AJAX "load older messages" page, triggered from the top of the transcript - see
     * agentic-chat.js, which infers whether to offer another page from the count of messages
     * that come back (a full {@link #MESSAGE_PAGE_SIZE} vs. fewer/none) rather than this endpoint
     * saying so explicitly - the response is pure rendered HTML, no side channel for a flag.
     * Renders only the {@code messagesList} Thymeleaf fragment (no surrounding page), i.e. the
     * exact same markup {@link #chat} uses for the initial batch, so there is exactly one place
     * that defines what a rendered message looks like.
     */
    @GetMapping("/chat/{id}/messages/older")
    public String olderMessages(@PathVariable(value = "id") Long agentId, @RequestParam Long beforeId, Model model)
    {
        Agent agent = agentDAO.getAgentForId(agentId);
        userScope.requireRead(agent.getProject());
        List<AgentMessage> messages = agentMessageDAO.getMessagesForAgentBefore(agentId, beforeId, MESSAGE_PAGE_SIZE);

        model.addAttribute("agent", agent);
        model.addAttribute("messages", messages);

        return "agentic/agent/agent_chat :: messagesList";
    }

    /**
     * Lets a freshly (re)loaded chat page catch up on a turn that's already running - see
     * AgentTurnService.attachToRunningTurn. GET, not POST like {@link #chatMessage}, since
     * this doesn't start anything, just subscribes to output a turn already in flight (started by
     * this same browser before navigating away, another tab, a schedule, or another agent
     * messaging this one) keeps producing - see agentic-chat.js's use of EventSource, which (unlike
     * the fetch()+ReadableStream the send flow needs for POST) works natively for a plain GET SSE
     * stream.
     */
    /** Polling fallback for buffering proxies - see AgentTurnService.getTurnSnapshot and agentic-chat.js pollTurn. */
    @GetMapping(value = "/chat/{id}/snapshot", produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseBody
    public Map<String, Object> turnSnapshot(@PathVariable(value = "id") Long agentId, jakarta.servlet.http.HttpServletResponse response)
    {
        userScope.requireRead(agentDAO.getAgentForId(agentId).getProject());
        response.setHeader("Cache-Control", "no-cache, no-store");

        return agentTurnService.getTurnSnapshot(agentId);
    }

    @GetMapping(value = "/chat/{id}/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @ResponseBody
    public SseEmitter attach(@PathVariable(value = "id") Long agentId, jakarta.servlet.http.HttpServletResponse response)
    {
        userScope.requireRead(agentDAO.getAgentForId(agentId).getProject());
        // The ONE live path of the chat (sending and reloading mid-turn): EventSource GET. Told not
        // to buffer or transform - proxies (web isolation, inspection, nginx) otherwise may hold the
        // stream back until it ends.
        response.setHeader("Cache-Control", "no-cache, no-transform");
        response.setHeader("X-Accel-Buffering", "no");
        SseEmitter emitter = new SseEmitter(0L);
        agentTurnService.attachToRunningTurn(agentId, emitter); // sends snapshot, or done/notRunning
        return emitter;
    }

    /**
     * Sends a chat message and answers right away (JSON): started / queued / error. The browser then
     * follows the turn over GET /chat/{id}/stream. (Until 2026-11-06 this POST's response WAS the
     * stream - buffered to the end by web isolation proxies.)
     */
    @PostMapping(value = "/chat/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseBody
    public Map<String, Object> chatMessage(@PathVariable(value = "id") Long agentId,
                                           @RequestParam("message") String message,
                                           @RequestParam(value = "files", required = false) MultipartFile[] files,
                                           @RequestParam(value = "voiceInput", defaultValue = "false") boolean voiceInput)
    {
        userScope.requireWrite(agentDAO.getAgentForId(agentId).getProject()); // a chat turn makes the agent act
        AgentTurnService.TurnStart start = agentTurnService.runTurn(agentId, message, files, voiceInput, userScope.currentUser());

        Map<String, Object> result = new java.util.LinkedHashMap<>();
        result.put("status", start.status);
        if (start.queueId != null) result.put("queueId", start.queueId);
        if (start.content != null) result.put("content", start.content);
        if (start.error != null) result.put("error", start.error);
        if (start.voiceCleaned != null) result.put("voiceCleaned", start.voiceCleaned);
        // The files as stored, with their paths - the page turns the just-sent chips into links
        // instead of waiting for the next reload.
        if (start.attachmentsJson != null) {
            try {
                result.put("attachments", new com.fasterxml.jackson.databind.ObjectMapper().readTree(start.attachmentsJson));
            } catch (java.io.IOException ignored) {
                // the chips just stay unlinked until the next reload
            }
        }

        return result;
    }

    /**
     * Polled by the sidebar (agentic-chat.js) so agents that are currently working show a live
     * status even when you're not looking at their chat. agentId -> status text, running agents only.
     */
    @GetMapping("/status")
    @ResponseBody
    public Map<Long, String> status()
    {
        return agentTurnService.getAllStatuses();
    }

    /**
     * Manually ends a running turn - see AgentTurnService.stopTurn. Called from the sidebar
     * (agentic-chat.js), not tied to the currently-open agent's chat page.
     */
    @PostMapping("/chat/{id}/stop")
    @ResponseBody
    public Map<String, Boolean> stop(@PathVariable(value = "id") Long agentId)
    {
        userScope.requireWrite(agentDAO.getAgentForId(agentId).getProject());

        return Collections.singletonMap("stopped", agentTurnService.stopTurn(agentId));
    }

    /**
     * Deletes a single turn (one row - a user message, an assistant reply, a system error, or an
     * incoming agent-to-agent message; see {@link AgentMessage}'s own Javadoc) from this agent's
     * transcript. Scoped to the {@code id} in the URL, not just {@code messageId}, so a message
     * can't be deleted by guessing its id while looking at a different agent's chat page.
     */
    /** Removes a message that is still waiting in the chat queue (it never reached the agent). */
    @PostMapping("/chat/{id}/queued/{queueId}/delete")
    @ResponseBody
    public Map<String, Boolean> deleteQueuedMessage(@PathVariable(value = "id") Long agentId, @PathVariable Long queueId)
    {
        userScope.requireWrite(agentDAO.getAgentForId(agentId).getProject());

        return Collections.singletonMap("deleted", agentTurnService.deleteQueuedMessage(agentId, queueId));
    }

    @PostMapping("/chat/{id}/message/{messageId}/delete")
    @ResponseBody
    public Map<String, Boolean> deleteMessage(@PathVariable(value = "id") Long agentId, @PathVariable Long messageId)
    {
        userScope.requireWrite(agentDAO.getAgentForId(agentId).getProject());

        AgentMessage message = agentMessageDAO.getAgentMessageForId(messageId);

        if (message == null || message.getAgent() == null || !message.getAgent().getId().equals(agentId)) {
            return Collections.singletonMap("deleted", false);
        }

        agentMessageDAO.deleteAgentMessage(message);

        return Collections.singletonMap("deleted", true);
    }

    /**
     * Serves a file from the agent's workspace - either a chat attachment the user uploaded (see
     * AgentTurnService.saveAttachmentsAndBuildNote, under uploads/) or a file the agent
     * itself produced during a turn (see AgentTurnService's workspace-diffing in
     * executeTurn). The relative path can contain subfolders (e.g. "uploads/172...-report.pdf" or
     * "output/deck.pptx"), so this uses a trailing "/**" mapping + manual extraction rather than a
     * {fileName:.+} path variable - confirmed by testing that the latter does NOT span multiple
     * path segments on this Spring version, only the last one. "inline" disposition lets the
     * browser render viewable types (images, PDFs) directly in a new tab instead of forcing a
     * download.
     */
    @GetMapping("/download/{agentId}/**")
    @ResponseBody
    public ResponseEntity<Resource> download(@PathVariable(value = "agentId") Long agentId, HttpServletRequest request) throws IOException
    {
        String bestMatchingPattern = (String) request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        String pathWithinHandlerMapping = (String) request.getAttribute(HandlerMapping.PATH_WITHIN_HANDLER_MAPPING_ATTRIBUTE);
        String fileName = new AntPathMatcher().extractPathWithinPattern(bestMatchingPattern, pathWithinHandlerMapping);

        Agent agent = agentDAO.getAgentForId(agentId);
        userScope.requireRead(agent.getProject());
        AgenticConfig config = agenticConfigDAO.getAgenticConfig();

        if (agent == null || config == null) {
            return ResponseEntity.notFound().build();
        }

        Path workspaceDir = agentWorkspaceService.resolveWorkspace(agent, config).normalize();
        Path target = workspaceDir.resolve(fileName).normalize();

        if (!target.startsWith(workspaceDir) || !Files.isRegularFile(target)) {
            return ResponseEntity.notFound().build();
        }

        Resource resource = new FileSystemResource(target);
        MediaType contentType = MediaTypeFactory.getMediaType(resource).orElse(MediaType.APPLICATION_OCTET_STREAM);
        String safeFileName = target.getFileName().toString().replaceAll("[\r\n\"]", "");

        // Uploads are written as-is from the browser's multipart body, which is UTF-8 for any
        // text typed/generated on the web - without this, browsers fall back to Latin-1 for
        // inline "text/*" display and mangle non-ASCII characters (e.g. German umlauts).
        if ("text".equals(contentType.getType())) {
            contentType = new MediaType(contentType.getType(), contentType.getSubtype(), java.nio.charset.StandardCharsets.UTF_8);
        }

        return ResponseEntity.ok()
                .contentType(contentType)
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + safeFileName + "\"")
                .body(resource);
    }
}
