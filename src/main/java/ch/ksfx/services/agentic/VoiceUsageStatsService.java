package ch.ksfx.services.agentic;

import ch.ksfx.dao.VoiceCleanupLogDAO;
import ch.ksfx.model.VoiceCleanupLog;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Statistics of the platform-wide voice access (VoiceCleanupLog) for Admin -> Agentic. */
@Service
public class VoiceUsageStatsService
{
    private final VoiceCleanupLogDAO voiceCleanupLogDAO;

    public VoiceUsageStatsService(VoiceCleanupLogDAO voiceCleanupLogDAO)
    {
        this.voiceCleanupLogDAO = voiceCleanupLogDAO;
    }

    public static class Figures
    {
        public int attempts;
        public int cleaned;
        public int failed;
        public long inputTokens;
        public long outputTokens;
        private long cleanedDurationMs;

        void add(VoiceCleanupLog entry)
        {
            attempts++;

            if (entry.getOutcome() == VoiceCleanupLog.Outcome.CLEANED) {
                cleaned++;
                cleanedDurationMs += entry.getDurationMs() != null ? entry.getDurationMs() : 0;
            } else {
                failed++;
            }

            inputTokens += entry.getInputTokens() != null ? entry.getInputTokens() : 0;
            outputTokens += entry.getOutputTokens() != null ? entry.getOutputTokens() : 0;
        }

        /** Average duration of a successful cleanup in seconds, one decimal; null without any. */
        public String getAverageSeconds()
        {
            return cleaned == 0 ? null : String.format(java.util.Locale.ROOT, "%.1f", cleanedDurationMs / 1000.0 / cleaned);
        }

        public long getTokens()
        {
            return inputTokens + outputTokens;
        }
    }

    public static class AgentFigures extends Figures
    {
        public String agentName;
    }

    public static class Stats
    {
        public Figures today = new Figures();
        public Figures week = new Figures();
        public Figures allTime = new Figures();
        public List<AgentFigures> byAgent = new ArrayList<>();
        public List<VoiceCleanupLog> recentFailures = new ArrayList<>();
    }

    public Stats stats()
    {
        Stats stats = new Stats();
        LocalDate today = LocalDate.now();
        LocalDate weekStart = today.minusDays(6);
        Map<String, AgentFigures> byAgent = new LinkedHashMap<>();

        for (VoiceCleanupLog entry : voiceCleanupLogDAO.getSince(null)) {
            LocalDate day = toLocalDate(entry.getCreatedAt());
            stats.allTime.add(entry);

            if (!day.isBefore(weekStart)) {
                stats.week.add(entry);
            }

            if (day.equals(today)) {
                stats.today.add(entry);
            }

            String agentName = entry.getAgent() != null ? entry.getAgent().getName() : "(deleted agent)";
            byAgent.computeIfAbsent(agentName, name -> {
                AgentFigures figures = new AgentFigures();
                figures.agentName = name;
                return figures;
            }).add(entry);

            if (entry.getOutcome() == VoiceCleanupLog.Outcome.FAILED && stats.recentFailures.size() < 5) {
                stats.recentFailures.add(entry); // newest first - the DAO sorts
            }
        }

        stats.byAgent.addAll(byAgent.values());
        stats.byAgent.sort((a, b) -> Integer.compare(b.attempts, a.attempts));

        return stats;
    }

    private static LocalDate toLocalDate(Date date)
    {
        return date.toInstant().atZone(ZoneId.systemDefault()).toLocalDate();
    }
}
