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

    private static final String[][] RHYTHMS = {
            {"^every (\\d+) min$", "rhythm.minutes"},
            {"^hourly at :00$", "rhythm.hourly.full"},
            {"^hourly at :(\\d+)$", "rhythm.hourly"},
            {"^every (\\d+) h at :(\\d+)$", "rhythm.hours"},
            {"^daily (.+)$", "rhythm.daily"},
            {"^weekdays (.+)$", "rhythm.weekdays"},
            {"^weekends (.+)$", "rhythm.weekends"},
            {"^Mondays (.+)$", "rhythm.mon"}, {"^Tuesdays (.+)$", "rhythm.tue"}, {"^Wednesdays (.+)$", "rhythm.wed"},
            {"^Thursdays (.+)$", "rhythm.thu"}, {"^Fridays (.+)$", "rhythm.fri"}, {"^Saturdays (.+)$", "rhythm.sat"}, {"^Sundays (.+)$", "rhythm.sun"},
            {"^monthly on the (\\d+)\\. (.+)$", "rhythm.monthly"}};

    /**
     * A cron expression as a sentence in the user's language ("Every day at 09:00"). Built on
     * {@link ch.ksfx.services.agentic.CronDescription}: shapes it does not know stay the expression.
     */
    public String rhythm(String cron)
    {
        String english = ch.ksfx.services.agentic.CronDescription.describe(cron);

        for (String[] r : RHYTHMS) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile(r[0]).matcher(english);

            if (m.matches()) {
                Object[] args = new Object[m.groupCount()];
                for (int i = 0; i < args.length; i++) {
                    args[i] = m.group(i + 1);
                }

                return messageSource.getMessage(r[1], args, english, LocaleContextHolder.getLocale());
            }
        }

        return english;
    }

    /** A point in time the way people say it: "today 09:12", "yesterday 17:40", otherwise the date. */
    public String when(java.util.Date date)
    {
        if (date == null) {
            return "";
        }

        java.util.Locale locale = LocaleContextHolder.getLocale();
        java.time.LocalDateTime t = java.time.LocalDateTime.ofInstant(date.toInstant(), java.time.ZoneId.systemDefault());
        java.time.LocalDate today = java.time.LocalDate.now();
        String time = t.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"));

        if (t.toLocalDate().equals(today)) {
            return messageSource.getMessage("when.today", new Object[]{time}, "today " + time, locale);
        }

        if (t.toLocalDate().equals(today.minusDays(1))) {
            return messageSource.getMessage("when.yesterday", new Object[]{time}, "yesterday " + time, locale);
        }

        return t.format(java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy")) + " " + time;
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
