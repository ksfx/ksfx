package ch.ksfx.services.program;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.quartz.CronExpression;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The description of a container program - the content of the {@code ksfx.json} that sits next to
 * its code. It is all KSFX knows about the program: what to call, what to ask the person who starts
 * it, and (for a report) which file to show afterwards. Parsed and checked on publish, stored as
 * JSON on the activity/report entry so forms render without touching the workspace.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ProgramSpec
{
    public static final String FILE_NAME = "ksfx.json";

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Pattern INPUT_KEY = Pattern.compile("[A-Za-z][A-Za-z0-9_]{0,39}");
    private static final Pattern OUTPUT_NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,99}");
    private static final Set<String> INPUT_TYPES = new HashSet<>(Arrays.asList("text", "longtext", "number", "date", "checkbox", "select"));

    public String name;
    public String description;
    public String command;
    public String setup;
    public String output;
    public String schedule;
    public Integer timeoutMinutes;
    public List<Input> inputs = new ArrayList<>();

    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class Input
    {
        public String key;
        public String label;
        public String type;
        public String help;
        public boolean required;
        public String defaultValue;
        public List<String> options;

        public String getKey() { return key; }
        public String getLabel() { return label; }
        public String getType() { return type; }
        public String getHelp() { return help; }
        public boolean isRequired() { return required; }
        public String getDefaultValue() { return defaultValue; }
        public List<String> getOptions() { return options; }
    }

    public String getName() { return name; }
    public String getDescription() { return description; }
    public String getCommand() { return command; }
    public String getSetup() { return setup; }
    public String getOutput() { return output; }
    public List<Input> getInputs() { return inputs; }

    /** Reads a stored spec; an entry whose spec cannot be read any more gets an empty one (no inputs) rather than a broken page. */
    public static ProgramSpec stored(String json)
    {
        if (json == null || json.trim().isEmpty()) {
            return new ProgramSpec();
        }

        try {
            ProgramSpec spec = MAPPER.readValue(json, ProgramSpec.class);

            if (spec.inputs == null) {
                spec.inputs = new ArrayList<>();
            }

            return spec;
        } catch (Exception e) {
            return new ProgramSpec();
        }
    }

    public String toJson()
    {
        try {
            return MAPPER.writeValueAsString(this);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Parses and checks a ksfx.json. Every message is written for the agent that published it: it
     * says what is wrong and what a correct value looks like.
     */
    public static ProgramSpec parse(String json, boolean report)
    {
        ProgramSpec spec;

        try {
            spec = MAPPER.readValue(json, ProgramSpec.class);
        } catch (Exception e) {
            throw new IllegalArgumentException(FILE_NAME + " is not valid JSON: " + firstLine(e.getMessage()));
        }

        if (spec == null) {
            throw new IllegalArgumentException(FILE_NAME + " is empty");
        }

        spec.name = trimToNull(spec.name);
        spec.description = trimToNull(spec.description);
        spec.command = trimToNull(spec.command);
        spec.setup = trimToNull(spec.setup);
        spec.output = trimToNull(spec.output);
        spec.schedule = trimToNull(spec.schedule);

        require(spec.name != null, "\"name\" is required - the name people see, e.g. \"Monthly sales\"");
        require(spec.name.length() <= 100, "\"name\" must not be longer than 100 characters");
        require(spec.description == null || spec.description.length() <= 500, "\"description\" must not be longer than 500 characters");
        require(spec.command != null, "\"command\" is required - what to run inside the program folder, e.g. \"python3 main.py\"");
        require(spec.command.length() <= 1000, "\"command\" must not be longer than 1000 characters");
        require(spec.setup == null || spec.setup.length() <= 1000, "\"setup\" must not be longer than 1000 characters");

        int maxMinutes = report ? 30 : 240;

        if (spec.timeoutMinutes == null) {
            spec.timeoutMinutes = report ? 2 : 15;
        }

        require(spec.timeoutMinutes >= 1 && spec.timeoutMinutes <= maxMinutes, "\"timeoutMinutes\" must be between 1 and " + maxMinutes);

        if (report) {
            if (spec.output == null) {
                spec.output = "index.html";
            }

            require(OUTPUT_NAME.matcher(spec.output).matches(), "\"output\" must be a plain file name inside the result folder, e.g. \"index.html\" or \"report.pdf\"");
            spec.schedule = null; // a report's timetable refreshes its stored copy and is set by people on the report itself
            spec.inputs = new ArrayList<>();
        } else {
            spec.output = null;
        }

        if (spec.schedule != null) {
            require(CronExpression.isValidExpression(spec.schedule), "\"schedule\" must be a Quartz cron expression with seconds first, e.g. \"0 0 7 * * ?\" for every day at 07:00");
        }

        if (spec.inputs == null) {
            spec.inputs = new ArrayList<>();
        }

        require(spec.inputs.size() <= 20, "at most 20 \"inputs\"");

        Set<String> keys = new HashSet<>();

        for (Input input : spec.inputs) {
            require(input != null, "\"inputs\" must not contain empty entries");
            input.key = trimToNull(input.key);
            input.label = trimToNull(input.label);
            input.help = trimToNull(input.help);
            input.type = input.type == null ? "text" : input.type.trim().toLowerCase();

            require(input.key != null && INPUT_KEY.matcher(input.key).matches(), "every input needs a \"key\" of letters, digits and _ starting with a letter, e.g. \"month\"");
            require(keys.add(input.key.toUpperCase()), "input key \"" + input.key + "\" is used twice");
            require(INPUT_TYPES.contains(input.type), "input \"" + input.key + "\": \"type\" must be one of text, longtext, number, date, checkbox, select");
            require(input.label == null || input.label.length() <= 100, "input \"" + input.key + "\": \"label\" must not be longer than 100 characters");
            require(input.help == null || input.help.length() <= 300, "input \"" + input.key + "\": \"help\" must not be longer than 300 characters");
            require(input.defaultValue == null || input.defaultValue.length() <= 1000, "input \"" + input.key + "\": \"defaultValue\" must not be longer than 1000 characters");

            if (input.label == null) {
                input.label = input.key;
            }

            if ("select".equals(input.type)) {
                require(input.options != null && !input.options.isEmpty() && input.options.size() <= 50, "input \"" + input.key + "\": a select needs 1 to 50 \"options\"");

                for (String option : input.options) {
                    require(option != null && !option.trim().isEmpty() && option.length() <= 100, "input \"" + input.key + "\": options must be non-empty texts of at most 100 characters");
                }
            } else {
                input.options = null;
            }
        }

        // A timetable starts the program without anybody filling in the form.
        if (spec.schedule != null) {
            for (Input input : spec.inputs) {
                require(!input.required || (input.defaultValue != null && !input.defaultValue.trim().isEmpty()),
                        "with a \"schedule\", the required input \"" + input.key + "\" needs a \"defaultValue\" - a scheduled run has nobody to fill in the form");
            }
        }

        return spec;
    }

    private static void require(boolean condition, String message)
    {
        if (!condition) {
            throw new IllegalArgumentException(FILE_NAME + ": " + message);
        }
    }

    private static String trimToNull(String value)
    {
        if (value == null) {
            return null;
        }

        String trimmed = value.trim();

        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String firstLine(String message)
    {
        return message == null ? "" : message.split("\\R", 2)[0].replaceAll("\\s*\\(start marker.*$|\\s*at \\[Source.*$|\\s*\\[Source.*$", "");
    }
}
