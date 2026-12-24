package ch.ksfx.services.agentic;

import ch.ksfx.dao.AgentDAO;
import ch.ksfx.model.Agent;
import ch.ksfx.services.process.ProcessEngine;
import io.ebean.DB;
import io.ebean.SqlRow;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Date;
import java.util.HexFormat;

/**
 * The one place that decides which agent is calling /agentic/api/** - every agent API controller
 * asks here instead of parsing the Authorization header itself.
 *
 * The key is no longer a permanent value stored with the agent (Agent.apiToken, never rotated and
 * shown on the agent page). A fresh one is issued for every turn (see AgentTurnService.executeTurn),
 * handed to the CLI process as $KSFX_AGENT_TOKEN exactly as before, and only its SHA-256 is stored
 * (agent_turn_token). It works while the turn runs and for {@link #GRACE_AFTER_TURN_MILLIS} after
 * it ended - long enough for a script the agent left running in the background - and never longer
 * than {@link #MAX_LIFETIME_MILLIS}, which also covers a turn that ended without KSFX noticing
 * (restart, crash).
 */
@Service
public class AgentApiAuth
{
    public static final long MAX_LIFETIME_MILLIS = 24L * 60 * 60 * 1000;
    /** Ten hours (Kejo, 2026-12-24); -Dksfx.agentKeyGraceMinutes=N changes it for an installation whose agents leave longer-running scripts behind. */
    public static final long GRACE_AFTER_TURN_MILLIS = Long.getLong("ksfx.agentKeyGraceMinutes", 600L) * 60 * 1000;

    private static final SecureRandom RANDOM = new SecureRandom();

    private final AgentDAO agentDAO;

    public AgentApiAuth(AgentDAO agentDAO)
    {
        this.agentDAO = agentDAO;
    }

    /** A new key for one turn of this agent. The returned value exists only here and in the CLI process's environment. */
    public String issueForTurn(Agent agent)
    {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        Date now = new Date();

        DB.sqlUpdate("DELETE FROM agent_turn_token WHERE expires_at < :now").setParameter("now", now).execute();
        DB.sqlUpdate("INSERT INTO agent_turn_token (agent_id, token_hash, created_at, expires_at) VALUES (:agent, :hash, :now, :expires)")
                .setParameter("agent", agent.getId())
                .setParameter("hash", hash(token))
                .setParameter("now", now)
                .setParameter("expires", new Date(now.getTime() + MAX_LIFETIME_MILLIS))
                .execute();

        return token;
    }

    /** The turn is over: the key stays good for the grace period only (never extends it). */
    public void turnEnded(String token)
    {
        if (token == null) {
            return;
        }

        DB.sqlUpdate("UPDATE agent_turn_token SET expires_at = :until WHERE token_hash = :hash AND expires_at > :until")
                .setParameter("until", new Date(System.currentTimeMillis() + GRACE_AFTER_TURN_MILLIS))
                .setParameter("hash", hash(token))
                .execute();
    }

    /**
     * The enabled agent behind the request's "Authorization: Bearer ..." header, or null. Also
     * notes the agent as the acting party for the process engine (who closed a process step).
     */
    public Agent authenticate(HttpServletRequest request)
    {
        String header = request.getHeader("Authorization");

        if (header == null || !header.startsWith("Bearer ")) {
            return null;
        }

        Agent agent = agentForToken(header.substring("Bearer ".length()));

        if (agent != null) {
            request.setAttribute(ProcessEngine.AGENT_ACTOR_ATTRIBUTE, agent.getId());
        }

        return agent;
    }

    /** The enabled agent a valid turn key belongs to, or null. */
    public Agent agentForToken(String rawToken)
    {
        String token = rawToken == null ? "" : rawToken.trim();

        if (token.isEmpty()) {
            return null;
        }

        SqlRow row = DB.sqlQuery("SELECT agent_id FROM agent_turn_token WHERE token_hash = :hash AND expires_at > :now")
                .setParameter("hash", hash(token))
                .setParameter("now", new Date())
                .findOne();

        if (row == null) {
            return null;
        }

        Agent agent = agentDAO.getAgentForId(row.getLong("agent_id"));

        return agent != null && agent.getEnabled() ? agent : null;
    }

    private static String hash(String token)
    {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
