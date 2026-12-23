package ch.ksfx.services;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.LocaleResolver;
import org.springframework.web.util.WebUtils;

import java.util.List;
import java.util.Locale;

/**
 * Language of the UI texts in messages*.properties. English is the default; the user picks
 * another one in the user menu (cookie {@value #COOKIE}, see HomeController#setLanguage). The
 * language is independent of the UI level (simple/classic). To add a language: a
 * messages_xx.properties file and its code in {@link #SUPPORTED}.
 */
@Component("localeResolver")
public class UiLocaleResolver implements LocaleResolver
{
    public static final String COOKIE = "ksfxlang";
    public static final List<String> SUPPORTED = List.of("en", "de");

    @Override
    public Locale resolveLocale(HttpServletRequest request)
    {
        Object account = request.getAttribute(DisplayModeInterceptor.ACCOUNT_UI_LANGUAGE);

        if (account != null && SUPPORTED.contains(account)) {
            return Locale.forLanguageTag((String) account);
        }

        Cookie cookie = WebUtils.getCookie(request, COOKIE);
        return cookie != null && SUPPORTED.contains(cookie.getValue()) ? Locale.forLanguageTag(cookie.getValue()) : Locale.ENGLISH;
    }

    @Override
    public void setLocale(HttpServletRequest request, HttpServletResponse response, Locale locale)
    {
        String language = locale != null && SUPPORTED.contains(locale.getLanguage()) ? locale.getLanguage() : "en";
        Cookie cookie = new Cookie(COOKIE, language);
        cookie.setPath("/");
        cookie.setMaxAge(DisplayModeInterceptor.MAX_AGE * 12);
        response.addCookie(cookie);
    }
}
