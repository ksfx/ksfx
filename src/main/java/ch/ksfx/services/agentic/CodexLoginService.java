package ch.ksfx.services.agentic;

import ch.ksfx.dao.AgenticConfigDAO;
import ch.ksfx.model.AgenticAccess;
import ch.ksfx.model.AgenticConfig;
import ch.ksfx.model.Project;
import ch.ksfx.services.agentic.provider.CodexProvider;
import ch.ksfx.services.systemlogger.SystemLogger;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The ChatGPT login of a Codex access (auth mode OAUTH), done from the access's edit page - no
 * shell on the server needed. Runs {@code codex login --device-auth} with the access's CODEX_HOME
 * (see CodexProvider): the CLI prints a link and a one-time code, the user enters the code at
 * OpenAI, the CLI waits for that (up to 15 minutes) and writes auth.json. Verified 2026-12-04 with
 * the real Codex CLI 0.173.0 up to the link/code output (no ChatGPT account to finish it with).
 *
 * Docker-isolated projects log in inside the project's container (the host may not have codex at
 * all, and the file then belongs to the container user that later refreshes it); other projects
 * use the host CLI. One login attempt per access at a time, kept in memory - a restart of KSFX
 * simply ends it (start again).
 */
@Service
public class CodexLoginService
{
    private static final Pattern ANSI = Pattern.compile("\u001B\\[[0-9;]*[A-Za-z]");
    private static final Pattern URL = Pattern.compile("https://\\S+");
    private static final Pattern CODE = Pattern.compile("\\b[A-Z0-9]{4}-[A-Z0-9]{4,8}\\b");
    private static final int LOGIN_TIMEOUT_MINUTES = 16; // the code is valid for 15

    private final AgenticConfigDAO agenticConfigDAO;
    private final AgentWorkspaceService agentWorkspaceService;
    private final AgenticDockerService agenticDockerService;
    private final CodexProvider codexProvider;
    private final ObjectMapper objectMapper;
    private final SystemLogger systemLogger;

    private final Map<Long, Attempt> attempts = new ConcurrentHashMap<>();

    public CodexLoginService(AgenticConfigDAO agenticConfigDAO, AgentWorkspaceService agentWorkspaceService, AgenticDockerService agenticDockerService,
                             CodexProvider codexProvider, ObjectMapper objectMapper, SystemLogger systemLogger)
    {
        this.agenticConfigDAO = agenticConfigDAO;
        this.agentWorkspaceService = agentWorkspaceService;
        this.agenticDockerService = agenticDockerService;
        this.codexProvider = codexProvider;
        this.objectMapper = objectMapper;
        this.systemLogger = systemLogger;
    }

    /** A login in progress or just finished - what the edit page shows. */
    public static class Attempt
    {
        private volatile String status = "STARTING"; // STARTING, WAITING (link + code shown), SUCCEEDED, FAILED, CANCELLED
        private volatile String url;
        private volatile String code;
        private volatile String message;
        private volatile Process process;
        private final LinkedList<String> lastLines = new LinkedList<>();

        public String getStatus() { return status; }
        public String getUrl() { return url; }
        public String getCode() { return code; }
        public String getMessage() { return message; }
    }

    /** The access's CODEX_HOME on the host. */
    public Path codexHome(AgenticAccess access)
    {
        return agentWorkspaceService.resolveProjectProviderDir(access.getProject(), agenticConfigDAO.getAgenticConfig()).resolve(CodexProvider.homeDirectoryName(access));
    }

    /**
     * Starts the device login (ending one still running for this access) and returns as soon as
     * the CLI has printed link and code - or failed - at most after 60 seconds.
     */
    public Attempt start(AgenticAccess access) throws IOException
    {
        cancel(access);

        AgenticConfig config = agenticConfigDAO.getAgenticConfig();
        Project project = access.getProject();
        Path home = codexHome(access);
        Files.createDirectories(home);

        List<String> command = new ArrayList<>();

        if (project.getDockerIsolationEnabled()) {
            agenticDockerService.ensureContainer(project, config);
            agenticDockerService.ensureCli(project, codexProvider);
            command.addAll(Arrays.asList("docker", "exec", "-u", agenticDockerService.containerUser(),
                    "-e", "CODEX_HOME=" + AgentWorkspaceService.CONTAINER_PROVIDER_DIR + "/" + CodexProvider.homeDirectoryName(access),
                    agenticDockerService.containerNameFor(project.getId()), codexProvider.containerExecutable()));
        } else {
            command.add(codexProvider.hostExecutable(config));
        }

        command.add("login");
        command.add("--device-auth");

        ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true);
        builder.redirectInput(ProcessBuilder.Redirect.from(new File(System.getProperty("os.name").toLowerCase().contains("win") ? "NUL" : "/dev/null")));
        builder.environment().put("CODEX_HOME", home.toAbsolutePath().toString()); // host CLI; docker exec gets it via -e

        Attempt attempt = new Attempt();
        attempt.process = builder.start();
        attempts.put(access.getId(), attempt);

        Thread reader = new Thread(() -> follow(attempt, home), "codex-login-" + access.getId());
        reader.setDaemon(true);
        reader.start();

        long until = System.currentTimeMillis() + 60_000;
        while ("STARTING".equals(attempt.status) && System.currentTimeMillis() < until) {
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }

        return attempt;
    }

    private void follow(Attempt attempt, Path home)
    {
        Process process = attempt.process;

        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            boolean codeExpected = false;

            while ((line = reader.readLine()) != null) {
                String plain = ANSI.matcher(line).replaceAll("").trim();

                if (plain.isEmpty()) {
                    continue;
                }

                synchronized (attempt.lastLines) {
                    attempt.lastLines.add(plain);
                    if (attempt.lastLines.size() > 8) {
                        attempt.lastLines.removeFirst();
                    }
                }

                Matcher url = URL.matcher(plain);
                if (attempt.url == null && url.find()) {
                    attempt.url = url.group();
                }

                if (plain.toLowerCase().contains("one-time code")) {
                    codeExpected = true;
                }

                Matcher code = CODE.matcher(plain);
                if (attempt.code == null && (codeExpected || plain.toLowerCase().contains("code")) && code.find()) {
                    attempt.code = code.group();
                }

                if (attempt.url != null && attempt.code != null && "STARTING".equals(attempt.status)) {
                    attempt.status = "WAITING";
                }
            }

            boolean finished = process.waitFor(LOGIN_TIMEOUT_MINUTES, TimeUnit.MINUTES);

            if ("CANCELLED".equals(attempt.status)) {
                return;
            }

            if (finished && process.exitValue() == 0 && Files.isRegularFile(home.resolve(CodexProvider.AUTH_FILE))) {
                attempt.status = "SUCCEEDED";
                attempt.message = "Signed in.";
            } else {
                if (!finished) {
                    process.destroyForcibly();
                }
                attempt.status = "FAILED";
                attempt.message = lastLines(attempt);
            }
        } catch (Exception e) {
            if (!"CANCELLED".equals(attempt.status)) {
                attempt.status = "FAILED";
                attempt.message = e.getMessage();
                systemLogger.logMessage("AGENTIC", "Codex: ChatGPT login failed", e);
            }
        }
    }

    private static String lastLines(Attempt attempt)
    {
        synchronized (attempt.lastLines) {
            return attempt.lastLines.isEmpty() ? "The Codex CLI ended without signing in." : String.join("\n", attempt.lastLines);
        }
    }

    public Attempt status(AgenticAccess access)
    {
        return attempts.get(access.getId());
    }

    /**
     * Ends a running login. In a Docker project the CLI runs inside the container, where ending the
     * docker exec client does not end it - it is ended there explicitly (best effort, and it would
     * also end another access's login running in the same container at that moment; it would time
     * out on its own after 15 minutes anyway).
     */
    public void cancel(AgenticAccess access)
    {
        Attempt attempt = attempts.remove(access.getId());

        if (attempt == null || attempt.process == null || !attempt.process.isAlive()) {
            return;
        }

        attempt.status = "CANCELLED";
        attempt.process.destroyForcibly();

        if (access.getProject().getDockerIsolationEnabled()) {
            try {
                new ProcessBuilder("docker", "exec", agenticDockerService.containerNameFor(access.getProject().getId()),
                        "pkill", "-f", "codex login --device-auth")
                        .redirectErrorStream(true).start().waitFor(20, TimeUnit.SECONDS);
            } catch (Exception e) {
                // best effort, see above
            }
        }
    }

    /** Signs the access out: its agents stop working until someone signs in again. */
    public void logout(AgenticAccess access) throws IOException
    {
        cancel(access);
        Files.deleteIfExists(codexHome(access).resolve(CodexProvider.AUTH_FILE));
    }

    /**
     * Who the access is signed in as, from the id token in auth.json ("name@example.com (plus)"),
     * "signed in" if that cannot be read, or null if not signed in.
     */
    public String signedInAs(AgenticAccess access)
    {
        Path authFile = codexHome(access).resolve(CodexProvider.AUTH_FILE);

        if (!Files.isRegularFile(authFile)) {
            return null;
        }

        try {
            JsonNode auth = objectMapper.readTree(authFile.toFile());
            String idToken = auth.path("tokens").path("id_token").asText("");
            String[] parts = idToken.split("\\.");

            if (parts.length >= 2) {
                JsonNode claims = objectMapper.readTree(Base64.getUrlDecoder().decode(parts[1]));
                String email = claims.path("email").asText("");
                String plan = claims.path("https://api.openai.com/auth").path("chatgpt_plan_type").asText("");

                if (!email.isEmpty()) {
                    return email + (plan.isEmpty() ? "" : " (" + plan + ")");
                }
            }
        } catch (Exception e) {
            // unreadable or another format - still signed in as far as the file goes
        }

        return "signed in";
    }
}
