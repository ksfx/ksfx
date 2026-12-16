package ch.ksfx.services.agentic;

import ch.ksfx.dao.ProjectSecretDAO;
import ch.ksfx.model.Agent;
import ch.ksfx.model.ProjectSecret;
import org.springframework.stereotype.Service;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The project secret store (concept "Secret-Store", KSFX chat 2026-12-16): which secrets an agent
 * gets, as environment variables of its turn and as a list (names, no values) in its prompt, plus
 * the rules for names. Rights of humans are checked by the controllers (UserScope), the agents'
 * by AgentSecretApiController.
 */
@Service
public class ProjectSecretService
{
    /** Upper case, digits, underscore; starts with a letter - a valid environment variable name. */
    private static final Pattern NAME = Pattern.compile("[A-Z][A-Z0-9_]{1,63}");

    /**
     * Variables KSFX or the agent CLIs set or read themselves - a secret of that name would replace
     * the agent's token, a CLI's credential or its state directory (or switch its billing).
     */
    private static final List<String> RESERVED_NAMES = Arrays.asList(
            "PATH", "HOME", "USER", "SHELL", "PWD", "LANG", "TERM", "TMPDIR", "NO_BROWSER", "CI",
            "OPENAI_API_KEY", "OPENAI_BASE_URL", "GOOGLE_API_KEY", "GOOGLE_GEMINI_BASE_URL",
            "GOOGLE_GENAI_USE_VERTEXAI", "GOOGLE_GENAI_USE_GCA", "GOOGLE_CLOUD_PROJECT", "GOOGLE_CLOUD_LOCATION",
            "GOOGLE_CLOUD_ACCESS_TOKEN", "GOOGLE_APPLICATION_CREDENTIALS");
    private static final List<String> RESERVED_PREFIXES = Arrays.asList("KSFX_", "CLAUDE_", "ANTHROPIC_", "CODEX_", "GEMINI_");

    private final ProjectSecretDAO projectSecretDAO;

    public ProjectSecretService(ProjectSecretDAO projectSecretDAO)
    {
        this.projectSecretDAO = projectSecretDAO;
    }

    /** Why a name cannot be used for a new or renamed secret of the project, or null. */
    public String nameProblem(Long projectId, String name, Long ownId)
    {
        if (name == null || !NAME.matcher(name).matches()) {
            return "The name must be 2-64 characters: capital letters, digits and _ , starting with a letter (e.g. GITHUB_DEPLOY_TOKEN) - it is also the environment variable.";
        }

        if (RESERVED_NAMES.contains(name) || RESERVED_PREFIXES.stream().anyMatch(name::startsWith)) {
            return "'" + name + "' is reserved for KSFX or the agent CLIs (names starting with " + String.join(", ", RESERVED_PREFIXES)
                    + " and a few others) - please choose another, e.g. APP_" + name + ".";
        }

        ProjectSecret existing = projectSecretDAO.getProjectSecretForName(projectId, name);

        if (existing != null && !existing.getId().equals(ownId)) {
            return "This project already has a secret '" + name + "'.";
        }

        return null;
    }

    /** The secrets an agent gets, by name. */
    public List<ProjectSecret> secretsFor(Agent agent)
    {
        if (agent == null || agent.getProject() == null) {
            return Collections.emptyList();
        }

        return projectSecretDAO.getSecretsForProject(agent.getProject().getId()).stream()
                .filter(secret -> secret.isAvailableTo(agent))
                .collect(Collectors.toList());
    }

    /** name -> value of the agent's secrets, for the environment of its turn. */
    public Map<String, String> environmentFor(Agent agent)
    {
        Map<String, String> environment = new LinkedHashMap<>();

        for (ProjectSecret secret : secretsFor(agent)) {
            environment.put(secret.getName(), secret.getValue() != null ? secret.getValue() : "");
        }

        return environment;
    }

    /** The prompt section: what the agent has (names and descriptions, never values) and the API. */
    public String promptSection(Agent agent, String agentApiBaseUrl)
    {
        StringBuilder prompt = new StringBuilder("\nDas Projekt hat einen Secret-Store für Tokens, Passwörter und Schlüssel. "
                + "Die Secrets, auf die du Zugriff hast, sind in jedem Turn als Umgebungsvariablen gesetzt (Name = Variable). "
                + "Benutze sie über die Variable (z.B. \"$GITHUB_DEPLOY_TOKEN\"), gib ihre Werte nie in Antworten aus "
                + "und schreib sie nicht in Dateien im Workspace. Bittet dich jemand, ein Secret aufzubewahren, oder erzeugst "
                + "du selbst eines (z.B. ein Datenbank-Passwort), lege es im Store an statt es im Chat oder Workspace zu lassen. "
                + "API (per curl mit $KSFX_AGENT_TOKEN), Basis-URL " + agentApiBaseUrl + "/agentic/api/secrets:\n"
                + "- GET    /agentic/api/secrets         -> deine Secrets (ohne Werte)\n"
                + "- GET    /agentic/api/secrets/{name}  -> ein Secret mit Wert\n"
                + "- POST   /agentic/api/secrets         -> anlegen, JSON-Body: {\"name\":\"DB_PASSWORD\",\"value\":\"...\","
                + "\"description\":\"wofür\",\"service\":\"optional, z.B. mysql://db\",\"expiresAt\":\"optional, YYYY-MM-DD\"} - "
                + "nur für dich freigegeben, Menschen können es weiteren Agenten freigeben\n"
                + "- PUT    /agentic/api/secrets/{name}  -> eigenes Secret ändern (nur gesendete Felder)\n"
                + "- DELETE /agentic/api/secrets/{name}  -> eigenes Secret löschen\n"
                + "Den Wert beim Anlegen nicht in den Befehl tippen, sondern aus einer Variable oder Datei nehmen, z.B. "
                + "(z.B. mit jq, falls vorhanden) jq -n --arg v \"$PW\" '{name:\"DB_PASSWORD\",value:$v}' | curl ... -d @-. Neue Secrets sind ab deinem nächsten "
                + "Turn als Variable gesetzt, im laufenden Turn holst du sie per GET.\n");

        List<ProjectSecret> secrets = secretsFor(agent);

        if (secrets.isEmpty()) {
            prompt.append("Zur Zeit hast du keine Secrets.\n");
        } else {
            prompt.append("Deine Secrets (Variable: Beschreibung):\n");

            for (ProjectSecret secret : secrets) {
                prompt.append("- $").append(secret.getName());

                String description = secret.getDescription() != null ? secret.getDescription().trim().replaceAll("\\s+", " ") : "";
                if (!description.isEmpty()) {
                    prompt.append(": ").append(description);
                }
                if (secret.getService() != null && !secret.getService().trim().isEmpty()) {
                    prompt.append(" (").append(secret.getService().trim()).append(")");
                }
                if (secret.isExpired()) {
                    prompt.append(" [abgelaufen]");
                }
                prompt.append("\n");
            }
        }

        return prompt.toString();
    }
}
