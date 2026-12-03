package ch.ksfx.services.agentic;

import ch.ksfx.dao.AgenticConfigDAO;
import ch.ksfx.dao.VoiceCleanupLogDAO;
import ch.ksfx.model.Agent;
import ch.ksfx.model.AgenticConfig;
import ch.ksfx.model.VoiceCleanupLog;
import ch.ksfx.model.user.User;
import ch.ksfx.services.systemlogger.SystemLogger;
import org.springframework.stereotype.Service;

import java.util.Date;

/**
 * Cleans up voice-dictated chat messages through the platform-wide voice access (Admin -> Agentic):
 * one Claude credential for the whole instance, independent of the agents' own accesses and
 * providers (decided 2026-12-02).
 *
 * Fault-tolerant by design: not enabled, no key, wrong key, no credit, rate limit, timeout, network
 * trouble, empty answer - in every case the dictated text goes to the agent as the browser
 * delivered it. Each attempt while enabled is logged (VoiceCleanupLog) for the statistics; nothing
 * is logged while disabled.
 */
@Service
public class VoiceCleanupService
{
    /** Small and fast - punctuation and obvious mishearings need no bigger model. API keys. */
    public static final String DEFAULT_MODEL = "claude-haiku-5-5";
    /**
     * Setup tokens: the model the voice cleanup ran on in production until 2026-12-02. With
     * claude-haiku-5-5 (and thinking/effort fields) every call on a setup token failed with
     * "429 rate_limit_error: Error" - see ClaudeApiCompletionClient.
     */
    public static final String DEFAULT_MODEL_SETUP_TOKEN = "claude-haiku-4-5-20251001";
    /** The user is waiting for their message to be sent - never longer than this. */
    static final int TIMEOUT_MS = 8_000;

    private final AgenticConfigDAO agenticConfigDAO;
    private final VoiceCleanupLogDAO voiceCleanupLogDAO;
    private final ClaudeApiCompletionClient completionClient;
    private final SystemLogger systemLogger;

    public VoiceCleanupService(AgenticConfigDAO agenticConfigDAO, VoiceCleanupLogDAO voiceCleanupLogDAO,
                               ClaudeApiCompletionClient completionClient, SystemLogger systemLogger)
    {
        this.agenticConfigDAO = agenticConfigDAO;
        this.voiceCleanupLogDAO = voiceCleanupLogDAO;
        this.completionClient = completionClient;
        this.systemLogger = systemLogger;
    }

    /** What happened to a dictated message: the text to send and whether it was cleaned up. */
    public static final class Result
    {
        public final String text;
        public final boolean cleaned;

        Result(String text, boolean cleaned)
        {
            this.text = text;
            this.cleaned = cleaned;
        }
    }

    public Result cleanup(String rawText, Agent agent, User user)
    {
        if (rawText == null || rawText.trim().isEmpty()) {
            return new Result(rawText, false);
        }

        AgenticConfig config;

        try {
            config = agenticConfigDAO.getAgenticConfig();
        } catch (RuntimeException e) {
            return new Result(rawText, false);
        }

        if (config == null || !config.getVoiceEnabled()) {
            return new Result(rawText, false); // switched off: pass through, leave no trace
        }

        String model = config.getVoiceModel() != null && !config.getVoiceModel().trim().isEmpty()
                ? config.getVoiceModel().trim()
                : config.getVoiceAuthMode() == ch.ksfx.model.AgenticAuthMode.SETUP_TOKEN ? DEFAULT_MODEL_SETUP_TOKEN : DEFAULT_MODEL;
        VoiceCleanupLog entry = new VoiceCleanupLog();
        entry.setCreatedAt(new Date());
        entry.setAgent(agent);
        entry.setUser(user);
        entry.setModel(model);
        entry.setTextLength(rawText.length());

        long startedAt = System.currentTimeMillis();
        Result result;

        try {
            VoiceCompletionResult completion = completionClient.complete(prompt(rawText), config.getVoiceAuthMode(), config.getVoiceApiKey(), model, TIMEOUT_MS);
            entry.setOutcome(VoiceCleanupLog.Outcome.CLEANED);
            entry.setInputTokens(completion.getInputTokens());
            entry.setOutputTokens(completion.getOutputTokens());
            entry.setDurationMs(completion.getDurationMs());
            result = new Result(completion.getText().trim(), true);
        } catch (Exception e) { // IOException and anything unexpected alike: never block the message
            entry.setOutcome(VoiceCleanupLog.Outcome.FAILED);
            entry.setError(truncate(e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName(), 500));
            entry.setDurationMs((int) (System.currentTimeMillis() - startedAt));
            result = new Result(rawText, false);
        }

        try {
            voiceCleanupLogDAO.save(entry);
        } catch (RuntimeException e) {
            systemLogger.logMessage("AGENTIC", "Could not log a voice cleanup attempt", e);
        }

        return result;
    }

    private static String prompt(String rawText)
    {
        return "Der folgende Text stammt aus einer Spracheingabe (Diktat) und enthaelt daher "
                + "keine Satzzeichen und moeglicherweise falsch erkannte Woerter. Gib AUSSCHLIESSLICH "
                + "die bereinigte Version zurueck: korrigiere Gross-/Kleinschreibung und Zeichensetzung, "
                + "und korrigiere eindeutig falsch erkannte Woerter, wenn aus dem Kontext klar ist was "
                + "gemeint war. Erklaere nichts, gib keine Anfuehrungszeichen und keinen einleitenden "
                + "Text aus - antworte NUR mit dem bereinigten Text selbst, in derselben Sprache wie "
                + "der Originaltext.\n\n" + rawText;
    }

    private static String truncate(String text, int max)
    {
        return text.length() <= max ? text : text.substring(0, max - 1) + "…";
    }
}
