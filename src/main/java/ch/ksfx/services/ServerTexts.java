package ch.ksfx.services;

import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Component;

/**
 * Translates fixed server-side sentences (flash messages, reasons) into the user's language
 * without rewriting the services that produce them: the English sentence stays in the code, its key
 * in messages*.properties is "srv." + the sentence's words ({@link #key}). A sentence without an
 * entry - e.g. one that contains a name - is shown as it is, in English.
 */
@Component
public class ServerTexts
{
    private final MessageSource messageSource;

    public ServerTexts(MessageSource messageSource)
    {
        this.messageSource = messageSource;
    }

    public String tr(String english)
    {
        if (english == null || english.isBlank()) {
            return english;
        }

        return messageSource.getMessage(key(english), null, english, LocaleContextHolder.getLocale());
    }

    /** "Step done." -> "srv.step.done"; at most eight words. */
    public static String key(String english)
    {
        String[] words = english.toLowerCase().replaceAll("[^a-z0-9]+", " ").trim().split(" ");
        StringBuilder key = new StringBuilder("srv");

        for (int i = 0; i < words.length && i < 8; i++) {
            key.append('.').append(words[i]);
        }

        return key.toString();
    }
}
