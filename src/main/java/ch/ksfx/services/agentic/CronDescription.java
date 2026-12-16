package ch.ksfx.services.agentic;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Quartz cron expressions in words for the schedule lists ("daily 09:00", "weekdays 07:30",
 * "every 15 min") - the common shapes only; anything else is shown as the expression itself.
 */
public final class CronDescription
{
    private static final Map<String, String> DAYS = new HashMap<>();

    static {
        List<String> short3 = Arrays.asList("MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN");
        List<String> names = Arrays.asList("Mondays", "Tuesdays", "Wednesdays", "Thursdays", "Fridays", "Saturdays", "Sundays");
        for (int i = 0; i < short3.size(); i++) {
            DAYS.put(short3.get(i), names.get(i));
        }
        DAYS.put("MON-FRI", "weekdays");
        DAYS.put("SAT,SUN", "weekends");
    }

    private CronDescription()
    {
    }

    public static String describe(String cron)
    {
        if (cron == null || cron.trim().isEmpty()) {
            return "-";
        }

        String[] f = cron.trim().split("\\s+");

        if (f.length < 6 || !"0".equals(f[0]) || !"*".equals(f[4]) || (f.length == 7 && !"*".equals(f[6]))) {
            return cron.trim();
        }

        String minute = f[1], hour = f[2], dayOfMonth = f[3], dayOfWeek = f[5];
        boolean everyDay = ("*".equals(dayOfMonth) || "?".equals(dayOfMonth)) && ("*".equals(dayOfWeek) || "?".equals(dayOfWeek));

        if (everyDay && "*".equals(hour) && minute.startsWith("0/")) {
            return "every " + minute.substring(2) + " min";
        }

        if (everyDay && "*".equals(hour) && minute.matches("\\d{1,2}")) {
            return "hourly at :" + pad(minute);
        }

        if (everyDay && hour.startsWith("0/") && minute.matches("\\d{1,2}")) {
            return "every " + hour.substring(2) + " h at :" + pad(minute);
        }

        if (!minute.matches("\\d{1,2}") || !hour.matches("\\d{1,2}(,\\d{1,2})*")) {
            return cron.trim();
        }

        StringBuilder times = new StringBuilder();
        for (String h : hour.split(",")) {
            times.append(times.length() > 0 ? ", " : "").append(pad(h)).append(":").append(pad(minute));
        }

        if (everyDay) {
            return "daily " + times;
        }

        if ("?".equals(dayOfMonth) && DAYS.containsKey(dayOfWeek.toUpperCase())) {
            return DAYS.get(dayOfWeek.toUpperCase()) + " " + times;
        }

        if (dayOfMonth.matches("\\d{1,2}") && ("?".equals(dayOfWeek) || "*".equals(dayOfWeek))) {
            return "monthly on the " + dayOfMonth + ". " + times;
        }

        return cron.trim();
    }

    private static String pad(String number)
    {
        return number.length() == 1 ? "0" + number : number;
    }
}
