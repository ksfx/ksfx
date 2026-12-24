package ch.ksfx.controller.agentic;

import ch.ksfx.model.Agent;
import ch.ksfx.model.AgenticAccess;
import ch.ksfx.model.AgenticAuthMode;
import ch.ksfx.model.AgenticProvider;
import ch.ksfx.services.agentic.AgentApiAuth;
import ch.ksfx.services.agentic.AgenticAccessService;
import ch.ksfx.services.agentic.AiBillingService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pass-through for the AI KSFX provides (always on for accesses KSFX provides; -Dksfx.aiProxy=false switches it off):
 * the agent's CLI talks to this address with its turn key (see AgentApiAuth) instead of to the
 * provider with the real key. KSFX puts the real key in on the way out, so it never reaches the
 * agent's process, and sees every single request - which is what makes stopping in the middle of
 * a turn possible when the quota runs out.
 *
 * Anthropic's API only so far (the Claude CLI honours ANTHROPIC_BASE_URL). Under /agentic/api/**,
 * so the same security rules as the other agent APIs apply (no session, no CSRF, own key check).
 */
@RestController
public class AiProxyController
{
    public static final String PATH = "/agentic/api/llm/anthropic";

    private static final Set<String> NOT_FORWARDED = Set.of("host", "content-length", "x-api-key", "authorization", "accept-encoding", "connection",
            "transfer-encoding", "expect", "upgrade", "keep-alive", "proxy-authorization", "te", "trailer", "cookie");
    private static final int USAGE_BUFFER_LIMIT = 4 * 1024 * 1024;

    private final AgentApiAuth agentApiAuth;
    private final AgenticAccessService agenticAccessService;
    private final AiBillingService aiBillingService;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(20)).build();

    public AiProxyController(AgentApiAuth agentApiAuth, AgenticAccessService agenticAccessService, AiBillingService aiBillingService, ObjectMapper objectMapper)
    {
        this.agentApiAuth = agentApiAuth;
        this.agenticAccessService = agenticAccessService;
        this.aiBillingService = aiBillingService;
        this.objectMapper = objectMapper;
    }

    /** Does a turn on this access go through the pass-through? */
    public static boolean appliesTo(AgenticAccess access)
    {
        return !"false".equalsIgnoreCase(System.getProperty("ksfx.aiProxy")) && access != null && access.isKsfxProvided()
                && access.getProvider() == AgenticProvider.CLAUDE && access.getAuthMode() == AgenticAuthMode.API_KEY;
    }

    private static String upstream()
    {
        return System.getProperty("ksfx.anthropicUpstream", "https://api.anthropic.com");
    }

    @RequestMapping(PATH + "/**")
    public void forward(HttpServletRequest request, HttpServletResponse response) throws IOException, InterruptedException
    {
        String token = request.getHeader("x-api-key");

        if (token == null && request.getHeader("Authorization") != null && request.getHeader("Authorization").startsWith("Bearer ")) {
            token = request.getHeader("Authorization").substring(7);
        }

        Agent agent = agentApiAuth.agentForToken(token);

        if (agent == null) {
            error(response, 401, "authentication_error", "Unknown or expired key.");
            return;
        }

        AgenticAccess access = agenticAccessService.effectiveAccessFor(agent);

        if (!appliesTo(access) || !access.getEnabled() || !access.isUsable()) {
            error(response, 403, "permission_error", "This agent does not run on an AI access that KSFX provides.");
            return;
        }

        // The same rule as before a turn, asked again before every request: that is the stop in mid-turn.
        String refusal = aiBillingService.refusal(agent, access);

        if (refusal != null) {
            error(response, 400, "invalid_request_error", refusal);
            return;
        }

        String path = request.getRequestURI().substring(request.getRequestURI().indexOf(PATH) + PATH.length());
        HttpRequest.Builder upstreamRequest = HttpRequest.newBuilder(URI.create(upstream() + path + (request.getQueryString() == null ? "" : "?" + request.getQueryString())))
                .timeout(Duration.ofMinutes(15));

        for (String name : Collections.list(request.getHeaderNames())) {
            if (!NOT_FORWARDED.contains(name.toLowerCase())) {
                for (String value : Collections.list(request.getHeaders(name))) {
                    upstreamRequest.header(name, value);
                }
            }
        }

        upstreamRequest.header("x-api-key", access.getApiKey().trim()); // the real key exists only here
        boolean hasBody = !"GET".equals(request.getMethod()) && !"HEAD".equals(request.getMethod()) && !"DELETE".equals(request.getMethod());
        InputStream requestBody = request.getInputStream();
        upstreamRequest.method(request.getMethod(), hasBody ? HttpRequest.BodyPublishers.ofInputStream(() -> requestBody) : HttpRequest.BodyPublishers.noBody());

        HttpResponse<InputStream> upstreamResponse;

        try {
            upstreamResponse = httpClient.send(upstreamRequest.build(), HttpResponse.BodyHandlers.ofInputStream());
        } catch (IOException e) {
            error(response, 502, "api_error", "KSFX could not reach the AI provider: " + e.getMessage());
            return;
        }

        response.setStatus(upstreamResponse.statusCode());

        for (Map.Entry<String, List<String>> header : upstreamResponse.headers().map().entrySet()) {
            String name = header.getKey().toLowerCase();

            if (!name.startsWith(":") && !name.equals("content-length") && !name.equals("transfer-encoding") && !name.equals("connection")) {
                for (String value : header.getValue()) {
                    response.addHeader(header.getKey(), value);
                }
            }
        }

        boolean countable = upstreamResponse.statusCode() == 200 && path.startsWith("/v1/messages") && !path.contains("count_tokens");
        ByteArrayOutputStream seen = new ByteArrayOutputStream();

        try (InputStream in = upstreamResponse.body(); OutputStream out = response.getOutputStream()) {
            byte[] buffer = new byte[8192];
            int read;

            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
                out.flush(); // a streamed answer must reach the CLI as it comes

                if (countable && seen.size() < USAGE_BUFFER_LIMIT) {
                    seen.write(buffer, 0, read);
                }
            }
        } finally {
            if (countable) {
                count(agent, access, seen.toString(StandardCharsets.UTF_8));
            }
        }
    }

    /** Reads the usage out of an answer (streamed events or one JSON document) and holds it against the account until the turn's journal row is written. */
    private void count(Agent agent, AgenticAccess access, String body)
    {
        long input = 0, output = 0, cacheWrite = 0, cacheRead = 0;
        String model = null;

        try {
            if (body.trim().startsWith("{")) {
                JsonNode message = objectMapper.readTree(body);
                JsonNode usage = message.path("usage");
                model = message.path("model").asText(null);
                input = usage.path("input_tokens").asLong(0);
                output = usage.path("output_tokens").asLong(0);
                cacheWrite = usage.path("cache_creation_input_tokens").asLong(0);
                cacheRead = usage.path("cache_read_input_tokens").asLong(0);
            } else {
                for (String line : body.split("\n")) {
                    if (!line.startsWith("data:")) {
                        continue;
                    }

                    JsonNode event = objectMapper.readTree(line.substring(5).trim());
                    String type = event.path("type").asText("");

                    if ("message_start".equals(type)) {
                        JsonNode usage = event.path("message").path("usage");
                        model = event.path("message").path("model").asText(null);
                        input = usage.path("input_tokens").asLong(0);
                        cacheWrite = usage.path("cache_creation_input_tokens").asLong(0);
                        cacheRead = usage.path("cache_read_input_tokens").asLong(0);
                        output = usage.path("output_tokens").asLong(0);
                    } else if ("message_delta".equals(type) && event.path("usage").has("output_tokens")) {
                        output = event.path("usage").path("output_tokens").asLong(output);
                    }
                }
            }
        } catch (IOException | RuntimeException e) {
            return; // an answer KSFX cannot read is not counted here - the turn's journal row still is
        }

        aiBillingService.addPending(agent.getId(), aiBillingService.unitsFor(access.getProvider().name(), model, input, output, cacheWrite, cacheRead));
    }

    private void error(HttpServletResponse response, int status, String type, String message) throws IOException
    {
        response.setStatus(status);
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write(objectMapper.writeValueAsString(Map.of("type", "error", "error", Map.of("type", type, "message", message))));
    }
}
