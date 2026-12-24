package ch.ksfx.controller.agentic;

import org.springframework.beans.factory.annotation.Autowired;
import ch.ksfx.services.project.UserScope;
import ch.ksfx.dao.AgentDAO;
import ch.ksfx.dao.AgentScheduleDAO;
import ch.ksfx.model.Agent;
import ch.ksfx.model.AgentSchedule;
import ch.ksfx.services.scheduler.SchedulerService;
import org.quartz.CronExpression;
import org.quartz.SchedulerException;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import ch.ksfx.services.agentic.CronDescription;

import jakarta.validation.Valid;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;

/**
 * Overlay (AJAX-fragment) counterpart of {@link AgentScheduleController} - same underlying
 * DAO/SchedulerService, same Quartz job-lifecycle rules, but rendered as swappable fragments into
 * the chat page's own overlay instead of navigating away to a separate full page. Deliberately a
 * new controller under a distinct path (/agentic/schedules/**, plural) rather than adding fragment
 * variants onto the existing /agentic/schedule/** routes - keeps this new surface isolated, same
 * reasoning as AgenticFileBrowserController. The old full-page controller/templates are left
 * completely untouched and still work if linked to directly.
 */
@Controller
@RequestMapping("/agentic/schedules")
public class AgenticScheduleOverlayController
{
    @Autowired
    private UserScope userScope;

    private final AgentScheduleDAO agentScheduleDAO;
    private final AgentDAO agentDAO;
    private final SchedulerService schedulerService;

    public AgenticScheduleOverlayController(AgentScheduleDAO agentScheduleDAO, AgentDAO agentDAO, SchedulerService schedulerService)
    {
        this.agentScheduleDAO = agentScheduleDAO;
        this.agentDAO = agentDAO;
        this.schedulerService = schedulerService;
    }

    /**
     * scope=agent (default): this agent's schedules; scope=project: those of every agent of its
     * project, by next run. Everyone who can read the project sees them; changing stays OWNER-only.
     */
    @GetMapping("/{agentId}/list")
    public String list(@PathVariable Long agentId, @RequestParam(value = "scope", defaultValue = "agent") String scope, Model model)
    {
        userScope.requireRead(agentDAO.getAgentForId(agentId).getProject());

        return renderList(agentId, scope, model);
    }

    @GetMapping("/{agentId}/edit")
    public String edit(@PathVariable Long agentId, @RequestParam(required = false) Long id, Model model)
    {
        userScope.requireManage(agentDAO.getAgentForId(agentId).getProject()); // schedules are agent configuration

        AgentSchedule schedule = id != null ? requireOwnSchedule(agentId, id) : new AgentSchedule();

        if (id == null) {
            schedule.setCronScheduleEnabled(true); // a new schedule is meant to run - "paused" has to be a choice, not the default
        }

        model.addAttribute("agent", agentDAO.getAgentForId(agentId));
        model.addAttribute("agentSchedule", schedule);

        return "agentic/schedule/agentic_schedule_overlay :: scheduleForm";
    }

    @PostMapping("/{agentId}/save")
    public String save(@PathVariable Long agentId,
                       @Valid @ModelAttribute("agentSchedule") AgentSchedule agentSchedule,
                       BindingResult bindingResult, @RequestParam(value = "scope", defaultValue = "agent") String scope,
                       Model model) throws SchedulerException
    {
        userScope.requireManage(agentDAO.getAgentForId(agentId).getProject()); // schedules are agent configuration

        if (agentSchedule.getId() != null) {
            requireOwnSchedule(agentId, agentSchedule.getId());
        }

        Agent agent = agentDAO.getAgentForId(agentId);
        agentSchedule.setAgent(agent);

        validateCron(agentSchedule, bindingResult);

        if (bindingResult.hasErrors()) {
            model.addAttribute("agent", agent);
            return "agentic/schedule/agentic_schedule_overlay :: scheduleForm";
        }

        if (agentSchedule.getId() == null) {
            agentSchedule.setCreatedAt(new Date());
        }

        agentScheduleDAO.saveOrUpdateAgentSchedule(agentSchedule);

        // Same delete-then-recreate rule as AgentScheduleController.submit(): job identity is
        // stable ("AgentSchedule"+id), so this one path covers enable, disable, and cron-expression
        // changes without needing to special-case any of them. deleteJob is a silent no-op if no
        // job with that key exists yet (new schedule, or was already disabled).
        schedulerService.deleteJob("AgentSchedule" + agentSchedule.getId(), "AgentSchedules");

        if (agentSchedule.getCronScheduleEnabled()) {
            schedulerService.scheduleAgentSchedule(agentSchedule);
        }

        return renderList(agentId, scope, model);
    }

    @PostMapping("/{agentId}/delete/{id}")
    public String delete(@PathVariable Long agentId, @PathVariable Long id, @RequestParam(value = "scope", defaultValue = "agent") String scope,
                         Model model) throws SchedulerException
    {
        userScope.requireManage(agentDAO.getAgentForId(agentId).getProject()); // schedules are agent configuration

        AgentSchedule schedule = requireOwnSchedule(agentId, id);
        schedulerService.deleteJob("AgentSchedule" + id, "AgentSchedules");
        agentScheduleDAO.deleteAgentSchedule(schedule);

        return renderList(agentId, scope, model);
    }

    /** The schedule, if it belongs to this agent - the path's agent decides whose rights are checked. */
    private AgentSchedule requireOwnSchedule(Long agentId, Long scheduleId)
    {
        AgentSchedule schedule = agentScheduleDAO.getAgentScheduleForId(scheduleId);

        if (schedule == null || schedule.getAgent() == null || !schedule.getAgent().getId().equals(agentId)) {
            throw new IllegalArgumentException("No schedule " + scheduleId + " of agent " + agentId);
        }

        return schedule;
    }

    private void validateCron(AgentSchedule agentSchedule, BindingResult bindingResult)
    {
        boolean blank = agentSchedule.getCronSchedule() == null || agentSchedule.getCronSchedule().trim().isEmpty();

        if (!blank) {
            try {
                new CronExpression(agentSchedule.getCronSchedule());
            } catch (Exception e) {
                bindingResult.rejectValue("cronSchedule", "agentSchedule.cronSchedule", "Cron Schedule not valid");
            }
        } else if (agentSchedule.getCronScheduleEnabled()) {
            bindingResult.rejectValue("cronSchedule", "agentSchedule.cronSchedule", "Cron Schedule required when enabled");
        }
    }

    private String renderList(Long agentId, String scope, Model model)
    {
        Agent agent = agentDAO.getAgentForId(agentId);
        boolean projectScope = "project".equals(scope) && agent.getProject() != null;
        List<Agent> agents = projectScope ? agentDAO.getAgentsForProject(agent.getProject().getId()) : Collections.singletonList(agent);
        List<ScheduleRow> rows = new ArrayList<>();

        for (Agent owner : agents) {
            for (AgentSchedule schedule : agentScheduleDAO.getSchedulesForAgent(owner.getId())) {
                rows.add(new ScheduleRow(schedule, nextRun(schedule)));
            }
        }

        // Project view: what runs next first, inactive ones last; agent view: by name as before.
        if (projectScope) {
            rows.sort(Comparator.comparing((ScheduleRow row) -> row.nextRun == null ? Long.MAX_VALUE : row.nextRun.getTime())
                    .thenComparing(row -> row.schedule.getName()));
        }

        model.addAttribute("agent", agent);
        model.addAttribute("rows", rows);
        model.addAttribute("projectScope", projectScope);
        model.addAttribute("canManage", userScope.canManage(userScope.currentUser(), agent.getProject()));

        return "agentic/schedule/agentic_schedule_overlay :: scheduleList";
    }

    private Date nextRun(AgentSchedule schedule)
    {
        if (!schedule.getCronScheduleEnabled()) {
            return null;
        }

        try {
            return schedulerService.getNextFireTime("AgentSchedule" + schedule.getId() + "Trigger");
        } catch (Exception e) {
            return null; // not scheduled (yet) - shown as "-"
        }
    }

    /** A schedule with its next run and the cron in words, for the overlay's list. */
    public static class ScheduleRow
    {
        private final AgentSchedule schedule;
        private final Date nextRun;

        ScheduleRow(AgentSchedule schedule, Date nextRun)
        {
            this.schedule = schedule;
            this.nextRun = nextRun;
        }

        public AgentSchedule getSchedule() { return schedule; }
        public Date getNextRun() { return nextRun; }
        public String getRhythm() { return CronDescription.describe(schedule.getCronSchedule()); }
    }
}
