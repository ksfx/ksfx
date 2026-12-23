package ch.ksfx.services.agentic;

import ch.ksfx.dao.user.UserDAO;
import ch.ksfx.model.Agent;
import ch.ksfx.model.AgenticAccess;
import ch.ksfx.model.Project;
import ch.ksfx.model.user.User;
import io.ebean.DB;
import io.ebean.SqlRow;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * AI that KSFX itself provides and bills (Kejo, 2026-12-23): prepaid, a fixed quota per month,
 * KSFX's own prices in units, and when the quota is used up the agents stop.
 *
 * <ul>
 *     <li>A KSFX access is an {@link AgenticAccess} with ksfxProvided set - only the platform
 *     administrator can do that, and only in an admin workspace.</li>
 *     <li>A workspace is billed to one account ({@link Project#getBillingUserId()}); several
 *     workspaces of the same account share its budget.</li>
 *     <li>Only an account the administrator has entitled may use KSFX accesses. Its budget for a
 *     month is the monthly quota plus that month's top-ups, minus what the usage journal
 *     (ai_usage, see {@link AiUsageService}) shows for KSFX accesses.</li>
 * </ul>
 */
@Service
public class AiBillingService
{
    private static final BigDecimal MILLION = BigDecimal.valueOf(1_000_000L);

    private final UserDAO userDAO;
    private final MessageSource messageSource;

    public AiBillingService(UserDAO userDAO, MessageSource messageSource)
    {
        this.userDAO = userDAO;
        this.messageSource = messageSource;
    }

    // What the pass-through (AiProxyController) has seen an agent use in its running turn. The
    // journal row is only written when the turn ends, so until then this is what counts in between.
    private final java.util.concurrent.ConcurrentHashMap<Long, BigDecimal> pendingUnits = new java.util.concurrent.ConcurrentHashMap<>();

    public void addPending(Long agentId, BigDecimal units)
    {
        pendingUnits.merge(agentId, units, BigDecimal::add);
    }

    /** The turn's journal row is written (or the turn never got that far) - nothing is pending any more. */
    public void clearPending(Long agentId)
    {
        pendingUnits.remove(agentId);
    }

    /** An account's AI budget in one month. */
    public static class Budget
    {
        private Long userId;
        private String userName;
        private boolean entitled;
        private BigDecimal quota = BigDecimal.ZERO;
        private BigDecimal toppedUp = BigDecimal.ZERO;
        private BigDecimal used = BigDecimal.ZERO;
        private final List<String> workspaces = new ArrayList<>();

        public Long getUserId() { return userId; }
        public String getUserName() { return userName; }
        public boolean isEntitled() { return entitled; }
        public BigDecimal getQuota() { return quota; }
        public BigDecimal getToppedUp() { return toppedUp; }
        public BigDecimal getUsed() { return used; }
        public List<String> getWorkspaces() { return workspaces; }
        public BigDecimal getAvailable() { return quota.add(toppedUp); }
        public BigDecimal getRemaining() { return getAvailable().subtract(used).max(BigDecimal.ZERO); }
        public boolean isExhausted() { return getAvailable().subtract(used).signum() <= 0; }

        /** 0-100, for the bar. */
        public int getPercent()
        {
            if (getAvailable().signum() <= 0) {
                return used.signum() > 0 ? 100 : 0;
            }

            return used.multiply(BigDecimal.valueOf(100)).divide(getAvailable(), 0, RoundingMode.HALF_UP).min(BigDecimal.valueOf(100)).intValue();
        }
    }

    public User billingUserOf(Project project)
    {
        return project == null || project.getBillingUserId() == null ? null : userDAO.getUser(project.getBillingUserId());
    }

    /** The budget of the account this workspace is billed to in the current month; null without such an account. */
    public Budget budgetFor(Project project)
    {
        User user = billingUserOf(project);

        return user == null ? null : budgetFor(user, AiUsageService.currentMonth());
    }

    public Budget budgetFor(User user, String month)
    {
        Budget budget = new Budget();
        budget.userId = user.getId();
        budget.userName = user.getUsername();

        SqlRow account = DB.sqlQuery("SELECT entitled, monthly_quota FROM ai_billing_account WHERE user_id = :u").setParameter("u", user.getId()).findOne();

        if (account != null) {
            budget.entitled = Boolean.TRUE.equals(account.getBoolean("entitled"));
            budget.quota = nz(account.getBigDecimal("monthly_quota"));
        }

        budget.toppedUp = nz(DB.sqlQuery("SELECT SUM(units) AS s FROM ai_topup WHERE user_id = :u AND month = :m")
                .setParameter("u", user.getId()).setParameter("m", month).findOne().getBigDecimal("s"));
        budget.used = nz(DB.sqlQuery("SELECT SUM(units) AS s FROM ai_usage WHERE billing_user_id = :u AND ksfx_access = 1 AND created_at >= :from AND created_at < :to")
                .setParameter("u", user.getId()).setParameter("from", AiUsageService.monthStart(month)).setParameter("to", AiUsageService.monthEnd(month))
                .findOne().getBigDecimal("s"));

        for (SqlRow row : DB.sqlQuery("SELECT name FROM project WHERE billing_user_id = :u ORDER BY name").setParameter("u", user.getId()).findList()) {
            budget.workspaces.add(row.getString("name"));
        }

        return budget;
    }

    /** Every account with its budget of the current month - for the platform page. */
    public List<Budget> overview()
    {
        List<Budget> budgets = new ArrayList<>();

        for (User user : userDAO.getAllUsers()) {
            budgets.add(budgetFor(user, AiUsageService.currentMonth()));
        }

        return budgets;
    }

    /** May this workspace use the accesses KSFX provides? Only when it is billed to an entitled account. */
    public boolean offered(Project project)
    {
        Budget budget = budgetFor(project);

        return budget != null && budget.isEntitled();
    }

    /**
     * Why this agent may not start a turn on {@code access} right now, in the user's language - or
     * null when it may. Accesses a workspace brought along are never refused here.
     */
    public String refusal(Agent agent, AgenticAccess access)
    {
        if (access == null || !access.isKsfxProvided()) {
            return null;
        }

        Budget budget = budgetFor(agent.getProject());

        if (budget == null) {
            return text("ai.stop.nobilling", "This workspace is not billed to an account yet, so it cannot use the AI that KSFX provides. Please ask the platform administrator.");
        }

        if (!budget.isEntitled()) {
            return text("ai.stop.notentitled", "The account this workspace is billed to is not cleared for the AI that KSFX provides. Please ask the platform administrator.");
        }

        if (budget.getAvailable().subtract(budget.getUsed()).subtract(pendingUnits.getOrDefault(agent.getId(), BigDecimal.ZERO)).signum() <= 0) {
            String next = YearMonth.now().plusMonths(1).atDay(1).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(LocaleContextHolder.getLocale()));

            return messageSource.getMessage("ai.stop.exhausted", new Object[]{next},
                    "The AI quota for this month is used up. It is available again from " + next + ", or right away after a top-up.", LocaleContextHolder.getLocale());
        }

        return null;
    }

    /** KSFX's price for a turn, in units; zero when no price row fits. */
    public BigDecimal unitsFor(String provider, String model, long inputTokens, long outputTokens, long cacheWriteTokens, long cacheReadTokens)
    {
        SqlRow price = priceFor(provider, model);

        if (price == null) {
            return BigDecimal.ZERO;
        }

        return nz(price.getBigDecimal("input_per_million")).multiply(BigDecimal.valueOf(inputTokens))
                .add(nz(price.getBigDecimal("output_per_million")).multiply(BigDecimal.valueOf(outputTokens)))
                .add(nz(price.getBigDecimal("cache_write_per_million")).multiply(BigDecimal.valueOf(cacheWriteTokens)))
                .add(nz(price.getBigDecimal("cache_read_per_million")).multiply(BigDecimal.valueOf(cacheReadTokens)))
                .divide(MILLION, 4, RoundingMode.HALF_UP);
    }

    private SqlRow priceFor(String provider, String model)
    {
        String modelName = model == null ? "" : model.toLowerCase();
        SqlRow best = null;
        int bestScore = -1;

        for (SqlRow row : prices()) {
            String rowProvider = row.getString("provider");
            String prefix = row.getString("model_prefix") == null ? "" : row.getString("model_prefix").trim().toLowerCase();
            boolean anyProvider = rowProvider == null || rowProvider.isBlank();

            if ((!anyProvider && !rowProvider.equalsIgnoreCase(provider)) || !modelName.startsWith(prefix)) {
                continue;
            }

            int score = prefix.length() * 2 + (anyProvider ? 0 : 1);

            if (score > bestScore) {
                best = row;
                bestScore = score;
            }
        }

        return best;
    }

    public List<SqlRow> prices()
    {
        return DB.sqlQuery("SELECT * FROM ai_price ORDER BY COALESCE(provider, ''), model_prefix").findList();
    }

    public void savePrice(Long id, String provider, String modelPrefix, BigDecimal input, BigDecimal output, BigDecimal cacheWrite, BigDecimal cacheRead)
    {
        String sql = id == null
                ? "INSERT INTO ai_price (provider, model_prefix, input_per_million, output_per_million, cache_write_per_million, cache_read_per_million) VALUES (:p, :m, :i, :o, :cw, :cr)"
                : "UPDATE ai_price SET provider = :p, model_prefix = :m, input_per_million = :i, output_per_million = :o, cache_write_per_million = :cw, cache_read_per_million = :cr WHERE id = :id";
        var update = DB.sqlUpdate(sql)
                .setParameter("p", provider == null || provider.isBlank() ? null : provider.trim().toUpperCase())
                .setParameter("m", modelPrefix == null ? "" : modelPrefix.trim())
                .setParameter("i", nn(input)).setParameter("o", nn(output)).setParameter("cw", nn(cacheWrite)).setParameter("cr", nn(cacheRead));

        if (id != null) {
            update.setParameter("id", id);
        }

        update.execute();
    }

    public void deletePrice(Long id)
    {
        DB.sqlUpdate("DELETE FROM ai_price WHERE id = :id").setParameter("id", id).execute();
    }

    public void saveAccount(Long userId, boolean entitled, BigDecimal monthlyQuota)
    {
        DB.sqlUpdate("INSERT INTO ai_billing_account (user_id, entitled, monthly_quota, updated_at) VALUES (:u, :e, :q, :now)"
                        + " ON DUPLICATE KEY UPDATE entitled = :e, monthly_quota = :q, updated_at = :now")
                .setParameter("u", userId).setParameter("e", entitled).setParameter("q", nn(monthlyQuota)).setParameter("now", new Date()).execute();
    }

    /** More units for the current month, usable right away. */
    public void topUp(Long userId, BigDecimal units, String by)
    {
        DB.sqlUpdate("INSERT INTO ai_topup (user_id, month, units, created_at, created_by) VALUES (:u, :m, :units, :now, :by)")
                .setParameter("u", userId).setParameter("m", AiUsageService.currentMonth()).setParameter("units", units).setParameter("now", new Date()).setParameter("by", by)
                .execute();
    }

    private String text(String key, String english)
    {
        return messageSource.getMessage(key, null, english, LocaleContextHolder.getLocale());
    }

    private static BigDecimal nz(BigDecimal value)
    {
        return value == null ? BigDecimal.ZERO : value;
    }

    /** Not null and not negative. */
    private static BigDecimal nn(BigDecimal value)
    {
        return value == null || value.signum() < 0 ? BigDecimal.ZERO : value;
    }
}
