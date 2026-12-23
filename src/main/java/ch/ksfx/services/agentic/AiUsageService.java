package ch.ksfx.services.agentic;

import ch.ksfx.model.Agent;
import ch.ksfx.model.AgenticAccess;
import ch.ksfx.model.Project;
import io.ebean.DB;
import io.ebean.SqlRow;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * The usage journal (ai_usage): one row per turn, for every access - whoever's it is - so the
 * platform knows the consumption across all workspaces. Rows carry names as well as ids and no
 * foreign keys, so they outlive the agent, workspace or account they belong to.
 */
@Service
public class AiUsageService
{
    @org.springframework.beans.factory.annotation.Autowired
    private AiBillingService aiBillingService;

    /** Writes one turn. Never throws - a journal problem must not break the turn that just ran. */
    public void record(Agent agent, AgenticAccess access, String model, Integer inputTokens, Integer outputTokens,
                       Integer cacheCreationTokens, Integer cacheReadTokens, Integer durationMs, boolean failed)
    {
        try {
            Project project = agent.getProject();

            boolean ksfxAccess = access != null && access.isKsfxProvided();
            long in = zero(inputTokens), out = zero(outputTokens), cw = zero(cacheCreationTokens), cr = zero(cacheReadTokens);
            ch.ksfx.model.user.User billingUser = aiBillingService.billingUserOf(project);
            // Units are KSFX's own price and only exist for what KSFX provides.
            java.math.BigDecimal units = ksfxAccess
                    ? aiBillingService.unitsFor(access.getProvider() == null ? null : access.getProvider().name(), model, in, out, cw, cr) : null;

            DB.sqlUpdate("INSERT INTO ai_usage (created_at, billing_user_id, billing_user_name, ksfx_access, units, project_id, project_name, agent_id, agent_name, access_id, access_name, provider, model,"
                            + " input_tokens, output_tokens, cache_creation_tokens, cache_read_tokens, duration_ms, failed)"
                            + " VALUES (:now, :billingUserId, :billingUserName, :ksfxAccess, :units, :projectId, :projectName, :agentId, :agentName, :accessId, :accessName, :provider, :model, :in, :out, :cw, :cr, :duration, :failed)")
                    .setParameter("now", new Date())
                    .setParameter("billingUserId", billingUser == null ? null : billingUser.getId())
                    .setParameter("billingUserName", billingUser == null ? null : billingUser.getUsername())
                    .setParameter("ksfxAccess", ksfxAccess)
                    .setParameter("units", units)
                    .setParameter("projectId", project == null ? null : project.getId())
                    .setParameter("projectName", project == null ? null : project.getName())
                    .setParameter("agentId", agent.getId())
                    .setParameter("agentName", agent.getName())
                    .setParameter("accessId", access == null ? null : access.getId())
                    .setParameter("accessName", access == null ? null : access.getName())
                    .setParameter("provider", access == null || access.getProvider() == null ? null : access.getProvider().name())
                    .setParameter("model", model)
                    .setParameter("in", in)
                    .setParameter("out", out)
                    .setParameter("cw", cw)
                    .setParameter("cr", cr)
                    .setParameter("duration", durationMs)
                    .setParameter("failed", failed)
                    .execute();
        } catch (RuntimeException e) {
            org.slf4j.LoggerFactory.getLogger(AiUsageService.class).error("Could not write the usage journal", e);
        }
    }

    private static final String SUMS = "COALESCE(SUM(units), 0) AS units, COUNT(*) AS turns, SUM(failed) AS failed_turns, SUM(input_tokens) AS input_tokens, SUM(output_tokens) AS output_tokens,"
            + " SUM(cache_creation_tokens) AS cache_creation_tokens, SUM(cache_read_tokens) AS cache_read_tokens,"
            + " SUM(input_tokens + output_tokens + cache_creation_tokens + cache_read_tokens) AS total_tokens";

    /** One line per workspace for the month ("2026-12"), biggest consumer first. */
    public List<SqlRow> byProject(String month)
    {
        return monthQuery("SELECT project_id, MAX(project_name) AS project_name, " + SUMS + " FROM ai_usage WHERE created_at >= :from AND created_at < :to"
                + " GROUP BY project_id ORDER BY total_tokens DESC", month);
    }

    /** One line per workspace, access and model. */
    public List<SqlRow> byModel(String month)
    {
        return monthQuery("SELECT project_id, MAX(project_name) AS project_name, access_id, MAX(access_name) AS access_name, provider, model, " + SUMS
                + " FROM ai_usage WHERE created_at >= :from AND created_at < :to"
                + " GROUP BY project_id, access_id, provider, model ORDER BY project_name, total_tokens DESC", month);
    }

    /** One line per paying account: what it used of the AI KSFX provides, and everything else. */
    public List<SqlRow> byAccount(String month)
    {
        return monthQuery("SELECT billing_user_id, MAX(billing_user_name) AS billing_user_name, COUNT(DISTINCT project_id) AS workspaces, " + SUMS
                + " FROM ai_usage WHERE created_at >= :from AND created_at < :to GROUP BY billing_user_id ORDER BY units DESC, total_tokens DESC", month);
    }

    public SqlRow total(String month)
    {
        return monthQuery("SELECT " + SUMS + " FROM ai_usage WHERE created_at >= :from AND created_at < :to", month).get(0);
    }

    /** Every journal row of the month, oldest first - for the export. */
    public List<SqlRow> rows(String month)
    {
        return monthQuery("SELECT * FROM ai_usage WHERE created_at >= :from AND created_at < :to ORDER BY created_at, id", month);
    }

    /** The months that have journal rows plus the current one, newest first. */
    public List<String> months()
    {
        List<String> months = new ArrayList<>();
        months.add(currentMonth());

        for (SqlRow row : DB.sqlQuery("SELECT DISTINCT DATE_FORMAT(created_at, '%Y-%m') AS m FROM ai_usage ORDER BY m DESC").findList()) {
            if (!months.contains(row.getString("m"))) {
                months.add(row.getString("m"));
            }
        }

        return months;
    }

    public static String currentMonth()
    {
        return YearMonth.now().toString();
    }

    /** A valid "yyyy-MM", or the current month for anything else. */
    public static String monthOrCurrent(String month)
    {
        try {
            return month == null ? currentMonth() : YearMonth.parse(month.trim()).toString();
        } catch (RuntimeException e) {
            return currentMonth();
        }
    }

    static Date monthStart(String month)
    {
        return Date.from(YearMonth.parse(month).atDay(1).atStartOfDay(ZoneId.systemDefault()).toInstant());
    }

    static Date monthEnd(String month)
    {
        LocalDate next = YearMonth.parse(month).plusMonths(1).atDay(1);

        return Date.from(next.atStartOfDay(ZoneId.systemDefault()).toInstant());
    }

    private List<SqlRow> monthQuery(String sql, String month)
    {
        return DB.sqlQuery(sql).setParameter("from", monthStart(month)).setParameter("to", monthEnd(month)).findList();
    }

    private static long zero(Integer value)
    {
        return value == null ? 0L : value;
    }
}
