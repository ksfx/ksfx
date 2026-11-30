package ch.ksfx.services.agentic;

import ch.ksfx.model.Agent;
import ch.ksfx.services.systemlogger.SystemLogger;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Makes a changed system prompt reach a resumed CLI session.
 *
 * The Claude CLI (verified with 2.1.312) stores the rendered system prompt of a session as a
 * {@code prompt_snapshot} row in the session transcript and, on {@code --resume}, replays that
 * snapshot - a changed {@code --append-system-prompt-file} is ignored until the CLI itself writes a
 * {@code prompt_render_point} row after the snapshot (it does so after a compaction, which is why
 * prompt edits used to show up "some day"). KSFX writes that row itself: before a turn, the
 * appended prompt is hashed and compared with the hash of the last turn (kept per agent in its
 * provider directory, next to the CLI state it belongs to); when it differs and the session is the
 * same one, a render point goes to the end of the transcript and the CLI re-renders the prompt on
 * this turn. A new session renders anyway, so only the hash is stored then.
 *
 * Defensive on purpose: the transcript is the CLI's internal format. If it cannot be found or read,
 * nothing is written and the turn runs as before - logged, never failed.
 */
@Service
public class PromptRenderPointService
{
    static final String HASH_FILE = "ksfx-prompt.sha256";

    private final ObjectMapper objectMapper;
    private final SystemLogger systemLogger;

    public PromptRenderPointService(ObjectMapper objectMapper, SystemLogger systemLogger)
    {
        this.objectMapper = objectMapper;
        this.systemLogger = systemLogger;
    }

    /** Called before every turn, after the appended prompt is final. Returns true when a render point was written. */
    public boolean renderPointIfPromptChanged(Path providerDir, Agent agent, String appendedSystemPrompt)
    {
        try {
            String hash = sha256(appendedSystemPrompt);
            String sessionId = agent.getClaudeSessionId();
            Path hashFile = providerDir.resolve(HASH_FILE);
            String[] stored = Files.exists(hashFile) ? new String(Files.readAllBytes(hashFile), StandardCharsets.UTF_8).trim().split("\\s+") : new String[0];
            String storedHash = stored.length > 0 ? stored[0] : null;
            String storedSession = stored.length > 1 ? stored[1] : null;
            boolean written = false;

            // Same session, different prompt (or no record yet - after this deploy every agent gets
            // its current prompt on the next turn, at the price of one prompt-cache miss).
            if (sessionId != null && !sessionId.isEmpty() && sessionId.equals(storedSession) && hash.equals(storedHash)) {
                return false;
            }

            if (sessionId != null && !sessionId.isEmpty() && (storedSession == null || sessionId.equals(storedSession))) {
                written = appendRenderPoint(providerDir, sessionId, agent);
            }

            Files.write(hashFile, (hash + " " + (sessionId != null ? sessionId : "") + "\n").getBytes(StandardCharsets.UTF_8));

            return written;
        } catch (Exception e) {
            systemLogger.logMessage("AGENTIC", "Prompt render point for agent " + agent.getId() + " skipped - the turn runs with the CLI's stored prompt", e);

            return false;
        }
    }

    /**
     * Appends {@code {"type":"attachment","attachment":{"type":"prompt_render_point",...}}} with the
     * envelope the CLI's own rows carry (copied from the last row), parentUuid = the last row.
     */
    private boolean appendRenderPoint(Path providerDir, String sessionId, Agent agent) throws IOException
    {
        Path transcript = findTranscript(providerDir, sessionId);

        if (transcript == null) {
            systemLogger.logMessage("AGENTIC", "Prompt changed for agent " + agent.getId() + ", but no transcript " + sessionId + ".jsonl under " + providerDir + " - the CLI keeps its stored prompt until the session is compacted or reset.");

            return false;
        }

        JsonNode last = lastRowWithUuid(transcript);

        if (last == null) {
            return false;
        }

        ObjectNode row = objectMapper.createObjectNode();
        row.put("parentUuid", last.get("uuid").asText());

        for (String key : new String[] {"isSidechain", "userType", "entrypoint", "cwd", "sessionId", "version", "gitBranch"}) {
            if (last.has(key)) {
                row.set(key, last.get(key));
            }
        }

        row.put("type", "attachment");
        ObjectNode attachment = row.putObject("attachment");
        attachment.put("type", "prompt_render_point");
        attachment.put("cause", "set_model_system_prompt");
        row.put("uuid", UUID.randomUUID().toString());
        row.put("timestamp", Instant.now().toString());

        Files.write(transcript, (objectMapper.writeValueAsString(row) + "\n").getBytes(StandardCharsets.UTF_8), StandardOpenOption.APPEND);

        return true;
    }

    /** The session's transcript: {@code <providerDir>/projects/<encoded cwd>/<sessionId>.jsonl} - found by name, the cwd encoding is the CLI's business. */
    static Path findTranscript(Path providerDir, String sessionId) throws IOException
    {
        Path projects = providerDir.resolve("projects");

        if (!Files.isDirectory(projects)) {
            return null;
        }

        try (Stream<Path> dirs = Files.list(projects)) {
            List<Path> candidates = dirs.filter(Files::isDirectory)
                    .map(dir -> dir.resolve(sessionId + ".jsonl"))
                    .filter(Files::isRegularFile)
                    .collect(Collectors.toList());

            return candidates.isEmpty() ? null : candidates.get(0);
        }
    }

    private JsonNode lastRowWithUuid(Path transcript) throws IOException
    {
        JsonNode last = null;

        // Transcripts grow to hundreds of MB - stream, keep only the last row with a uuid.
        try (Stream<String> lines = Files.lines(transcript, StandardCharsets.UTF_8)) {
            for (String line : (Iterable<String>) lines::iterator) {
                if (line.indexOf("\"uuid\"") < 0) {
                    continue;
                }

                try {
                    JsonNode node = objectMapper.readTree(line);

                    if (node != null && node.hasNonNull("uuid")) {
                        last = node;
                    }
                } catch (IOException ignored) {
                    // a half-written or foreign line - not a reason to give up on the transcript
                }
            }
        }

        return last;
    }

    private static String sha256(String text) throws Exception
    {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder();

        for (byte b : digest) {
            hex.append(String.format("%02x", b));
        }

        return hex.toString();
    }
}
