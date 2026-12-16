package ch.ksfx.util;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The HTTP request a publishing strategy is answering, for strategies that want it: a form that
 * was posted to the publication viewer, query parameters, the visitor's address. Read it from the
 * strategy with {@code PublishingRequest.current()}; {@code null} when the strategy does not run
 * for a request (background generation, scheduled runs).
 *
 * Since 2026-11-30 the viewer accepts POST on every publication (no CSRF token needed - the
 * viewer is public): the strategy runs live, and the answer is NOT written to the publication's
 * cache, so a form's "thank you" page never replaces the cached page itself. See
 * PublicationViewerController, example in groovy/DemoPublishingStrategy.groovy.
 */
public final class PublishingRequest
{
    private static final ThreadLocal<PublishingRequest> CURRENT = new ThreadLocal<>();

    private final String method;
    private final Map<String, String[]> parameters;
    private final String remoteAddress;
    private final String path;

    private PublishingRequest(HttpServletRequest request)
    {
        this.method = request.getMethod();
        this.parameters = Collections.unmodifiableMap(new LinkedHashMap<>(request.getParameterMap()));
        String forwardedFor = request.getHeader("X-Forwarded-For");
        this.remoteAddress = forwardedFor != null && !forwardedFor.isEmpty() ? forwardedFor.split(",")[0].trim() : request.getRemoteAddr();
        this.path = request.getRequestURI();
    }

    /** The request the current thread's strategy answers, or null outside the viewer. */
    public static PublishingRequest current()
    {
        return CURRENT.get();
    }

    public static void start(HttpServletRequest request)
    {
        CURRENT.set(new PublishingRequest(request));
    }

    public static void end()
    {
        CURRENT.remove();
    }

    /** True while answering a POST - the strategy's answer is then not cached. */
    public static boolean isPost()
    {
        PublishingRequest current = CURRENT.get();

        return current != null && current.isPostRequest();
    }

    public boolean isPostRequest()
    {
        return "POST".equalsIgnoreCase(method);
    }

    public String getMethod()
    {
        return method;
    }

    /** First value of a form field or query parameter, null when absent. */
    public String getParameter(String name)
    {
        String[] values = parameters.get(name);

        return values != null && values.length > 0 ? values[0] : null;
    }

    /** All form fields and query parameters, as the servlet container hands them over. */
    public Map<String, String[]> getParameters()
    {
        return parameters;
    }

    /** The visitor's address - the first X-Forwarded-For entry behind a proxy, else the socket address. */
    public String getRemoteAddress()
    {
        return remoteAddress;
    }

    /** The request path as the visitor sent it (behind a proxy that may differ from the viewer path). */
    public String getPath()
    {
        return path;
    }
}
