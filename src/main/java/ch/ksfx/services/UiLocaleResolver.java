package ch.ksfx.services;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.LocaleResolver;

import java.util.Locale;

/**
 * Language of the UI texts in messages*.properties: German in the simple UI level, English in the
 * classic one. A language choice of its own (UX roadmap 2.6) would replace this rule; until then the
 * level decides, so the simple UI is not half German and half English.
 */
@Component("localeResolver")
public class UiLocaleResolver implements LocaleResolver
{
    @Override
    public Locale resolveLocale(HttpServletRequest request)
    {
        return DisplayModeInterceptor.isSimple(request) ? Locale.GERMAN : Locale.ENGLISH;
    }

    @Override
    public void setLocale(HttpServletRequest request, HttpServletResponse response, Locale locale)
    {
        // decided by the UI level, see resolveLocale
    }
}
