package ch.ksfx.services;

import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.util.WebUtils;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

/**
 * The display mode (bright/dark) lives in the cookie {@value #NAME}; the templates read it from
 * the session. This interceptor keeps the session in line with the cookie on every page, so the
 * mode no longer depends on having visited the start page first (which used to be the only place
 * the cookie was copied - a fresh session showed bright until "/" switched it to dark).
 *
 * It also hands the layout the request path ({@value #REQUEST_URI}, for the active menu entry):
 * Thymeleaf 3.1 no longer exposes #request/#session/#httpServletRequest to templates, so both
 * values travel as request attributes, which templates see as plain variables.
 */
@Component
public class DisplayModeInterceptor implements HandlerInterceptor
{
    public static final String NAME = "ksfxdisplaymode";
    public static final String DARK = "dark";
    public static final String BRIGHT = "bright";
    public static final String REQUEST_URI = "ksfxRequestUri";
    /**
     * UI level (UX redesign, decision E5): "simple" shows the left sidebar with the plain-language
     * menu, anything else the classic top bar. Lives in a cookie like the display mode; a per-account
     * default (simple for new accounts) is the next step and needs a user column.
     */
    public static final String UI_LEVEL = "ksfxuilevel";
    public static final String SIMPLE = "simple";
    /** One month: 30*24*60*60. */
    public static final int MAX_AGE = 2592000;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
    {
        String mode = cookieMode(request);
        request.setAttribute(NAME, mode);
        request.setAttribute(REQUEST_URI, request.getRequestURI());
        request.setAttribute(UI_LEVEL, isSimple(request) ? SIMPLE : "pro");
        HttpSession session = request.getSession(mode != null);

        if (session == null) {
            return true;
        }

        if (mode == null) {
            session.removeAttribute(NAME);
        } else if (!mode.equals(session.getAttribute(NAME))) {
            // First page of a session (or the cookie changed): take the mode over and renew the
            // cookie, so a regular user does not silently fall back to bright after 30 days.
            session.setAttribute(NAME, mode);
            writeCookie(response, mode);
        }

        return true;
    }

    /** The mode from the cookie, or null if there is none (or it holds something unknown). */
    public static String cookieMode(HttpServletRequest request)
    {
        Cookie cookie = WebUtils.getCookie(request, NAME);

        if (cookie == null) {
            return null;
        }

        if (DARK.equals(cookie.getValue()) || BRIGHT.equals(cookie.getValue())) {
            return cookie.getValue();
        }

        return null;
    }

    public static boolean isSimple(HttpServletRequest request)
    {
        Cookie cookie = WebUtils.getCookie(request, UI_LEVEL);
        return cookie != null && SIMPLE.equals(cookie.getValue());
    }

    public static void writeUiLevelCookie(HttpServletResponse response, boolean simple)
    {
        Cookie cookie = new Cookie(UI_LEVEL, simple ? SIMPLE : "pro");
        cookie.setPath("/");
        cookie.setMaxAge(MAX_AGE * 12);
        response.addCookie(cookie);
    }

    public static void writeCookie(HttpServletResponse response, String mode)
    {
        Cookie cookie = new Cookie(NAME, mode);
        cookie.setPath("/");
        cookie.setMaxAge(MAX_AGE);
        response.addCookie(cookie);
    }
}
