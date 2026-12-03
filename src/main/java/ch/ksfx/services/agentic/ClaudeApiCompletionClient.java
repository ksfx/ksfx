package ch.ksfx.services.agentic;

import ch.ksfx.model.AgenticAuthMode;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * One plain completion over the Anthropic Messages API - the voice cleanup of the platform-wide
 * voice access (VoiceCleanupService). Direct HTTPS instead of the claude CLI: the CLI's own system
 * prompt and tool definitions cost thousands of tokens per call (measured 2026-09-15), pure waste for
 * a text cleanup that never uses a tool.
 *
 * Works with a reusable credential only: API_KEY (`x-api-key`) or SETUP_TOKEN (an OAuth-style token:
 * `Authorization: Bearer` plus `anthropic-beta: oauth-2025-04-20`). Every failure is an
 * {@link IOException} with a readable reason - the caller keeps the dictated text as it is.
 */
@Service
public class ClaudeApiCompletionClient
{
    /** Overridable with -Dksfx.anthropic.messagesUrl=... - only for testing against a local stub. */
    private static final String API_URL = System.getProperty("ksfx.anthropic.messagesUrl", "https://api.anthropic.com/v1/messages");
    private static final String ANTHROPIC_VERSION = "2023-06-01";
    private static final String OAUTH_BETA_HEADER_VALUE = "oauth-2025-04-20";

    private final ObjectMapper objectMapper;

    public ClaudeApiCompletionClient(ObjectMapper objectMapper)
    {
        this.objectMapper = objectMapper;
    }

    public VoiceCompletionResult complete(String prompt, AgenticAuthMode authMode, String credential, String model, int timeoutMs) throws IOException
    {
        if (authMode != AgenticAuthMode.API_KEY && authMode != AgenticAuthMode.SETUP_TOKEN) {
            throw new IOException("auth mode " + authMode + " has no reusable credential - use an API key or a setup token");
        }

        if (credential == null || credential.trim().isEmpty()) {
            throw new IOException("no key configured");
        }

        long startedAt = System.currentTimeMillis();

        ObjectNode requestBody = objectMapper.createObjectNode();
        requestBody.put("model", model);
        requestBody.put("max_tokens", 1024);

        // API keys: punctuation and obvious mishearings need no reasoning - thinking off and, on
        // models that take an effort level (Haiku 5.5 and the other current ones), the lowest one;
        // older ids (4.5 and before) reject `effort`.
        // Setup tokens get exactly the request that worked in production from 2026-09-15 to
        // 2026-12-02 - model, max_tokens and messages only. The first voice-access version added
        // these fields and a newer model, and every call on a setup token came back as
        // "429 rate_limit_error: Error" (2026-12-03).
        if (authMode == AgenticAuthMode.API_KEY) {
            requestBody.putObject("thinking").put("type", "disabled");

            if (!model.matches(".*-(4-5|4|3-[57]|3)(-.*)?$")) {
                requestBody.putObject("output_config").put("effort", "low");
            }
        }

        ObjectNode message = requestBody.putArray("messages").addObject();
        message.put("role", "user");
        message.put("content", prompt);

        HttpURLConnection connection = (HttpURLConnection) new URL(API_URL).openConnection();
        connection.setRequestMethod("POST");
        connection.setConnectTimeout(timeoutMs);
        connection.setReadTimeout(timeoutMs);
        connection.setDoOutput(true);
        connection.setRequestProperty("content-type", "application/json");
        connection.setRequestProperty("anthropic-version", ANTHROPIC_VERSION);

        if (authMode == AgenticAuthMode.SETUP_TOKEN) {
            connection.setRequestProperty("Authorization", "Bearer " + credential.trim());
            connection.setRequestProperty("anthropic-beta", OAUTH_BETA_HEADER_VALUE);
        } else {
            connection.setRequestProperty("x-api-key", credential.trim());
        }

        try (OutputStream out = connection.getOutputStream()) {
            out.write(objectMapper.writeValueAsBytes(requestBody));
        }

        int status = connection.getResponseCode();
        String body = readFully(status >= 200 && status < 300 ? connection.getInputStream() : connection.getErrorStream());

        if (status < 200 || status >= 300) {
            String detail = body;

            try {
                JsonNode error = objectMapper.readTree(body).path("error");
                if (error.hasNonNull("message")) {
                    detail = error.path("type").asText("") + ": " + error.path("message").asText();
                }
            } catch (IOException ignored) {
                // not JSON - keep the raw body
            }

            throw new IOException("HTTP " + status + " " + detail.trim());
        }

        JsonNode responseJson = objectMapper.readTree(body);

        if ("refusal".equals(responseJson.path("stop_reason").asText(""))) {
            throw new IOException("the model declined the request");
        }

        StringBuilder text = new StringBuilder();

        for (JsonNode block : responseJson.path("content")) {
            if ("text".equals(block.path("type").asText(""))) {
                text.append(block.path("text").asText(""));
            }
        }

        String cleaned = text.toString().trim();

        if (cleaned.isEmpty()) {
            throw new IOException("empty answer");
        }

        JsonNode usage = responseJson.path("usage");

        return new VoiceCompletionResult(
                cleaned,
                usage.hasNonNull("input_tokens") ? usage.path("input_tokens").asInt() : null,
                usage.hasNonNull("output_tokens") ? usage.path("output_tokens").asInt() : null,
                usage.hasNonNull("cache_creation_input_tokens") ? usage.path("cache_creation_input_tokens").asInt() : null,
                usage.hasNonNull("cache_read_input_tokens") ? usage.path("cache_read_input_tokens").asInt() : null,
                (int) (System.currentTimeMillis() - startedAt),
                "api");
    }

    private String readFully(java.io.InputStream inputStream) throws IOException
    {
        if (inputStream == null) {
            return "";
        }

        StringBuilder result = new StringBuilder();

        try (BufferedReader reader = new BufferedReader(new InputStreamReader(inputStream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                result.append(line).append("\n");
            }
        }

        return result.toString();
    }
}
