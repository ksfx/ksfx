package ch.ksfx.services.program;

import ch.ksfx.model.activity.Activity;
import ch.ksfx.model.activity.ActivityExecution;
import ch.ksfx.model.activity.ActivityInstanceParameter;
import ch.ksfx.model.activity.ActivityInstancePersistentData;
import ch.ksfx.util.Console;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One run of an activity whose work is a program in the workspace's container. Takes the place of
 * the compiled Groovy class in ActivityInstanceRun: same interface, same console, same results
 * (the entries of the program's result.json become the run's stored data).
 */
public class ContainerActivityExecution implements ActivityExecution
{
    private final ContainerProgramService containerProgramService;
    private final Activity activity;
    private volatile String runKey;

    public ContainerActivityExecution(ContainerProgramService containerProgramService, Activity activity)
    {
        this.containerProgramService = containerProgramService;
        this.activity = activity;
    }

    public static String runKeyFor(Long activityInstanceId)
    {
        return "activity-" + activityInstanceId;
    }

    @Override
    public List<ActivityInstancePersistentData> executeActivity(List<ActivityInstanceParameter> activityInstanceParameters)
    {
        Long instanceId = Console.currentActivityInstanceId();
        runKey = instanceId != null ? runKeyFor(instanceId) : "activity-x" + System.nanoTime();

        ProgramSpec spec = ProgramSpec.stored(activity.getProgramSpec());
        Map<String, String> inputs = new LinkedHashMap<>();

        // Declared inputs first (with their defaults), then whatever the run was started with.
        for (ProgramSpec.Input input : spec.inputs) {
            inputs.put(input.key, input.defaultValue != null ? input.defaultValue : "");
        }

        if (activityInstanceParameters != null) {
            for (ActivityInstanceParameter parameter : activityInstanceParameters) {
                if (parameter.getDataKey() != null && !parameter.getDataKey().trim().isEmpty()) {
                    inputs.put(parameter.getDataKey().trim(), parameter.getDataValue());
                }
            }
        }

        // A run that nobody filled a form for (timetable, API) has only the defaults. If something
        // required is still empty, the program is not started at all - it would work on nothing.
        java.util.List<String> missing = new ArrayList<>();

        for (ProgramSpec.Input input : spec.inputs) {
            String value = inputs.get(input.key);

            if (input.required && (value == null || value.trim().isEmpty())) {
                missing.add(input.label != null ? input.label : input.key);
            }
        }

        if (!missing.isEmpty()) {
            String message = "Not started: it needs " + String.join(", ", missing) + ", and this run has no value for it. Start it by hand and fill in the form.";
            Console.writeln("[KSFX] " + message);
            throw new IllegalStateException(message);
        }

        ContainerProgramService.Outcome outcome;

        try (ConsoleBuffer console = new ConsoleBuffer()) {
            outcome = containerProgramService.run(activity.getProject(), ContainerProgramService.Type.ACTIVITY, activity.getProgramSlug(),
                    activity.getGitPath(), spec, inputs, null, runKey, console);

            if (outcome.ok()) {
                containerProgramService.sendMail(activity.getProject(), ContainerProgramService.Type.ACTIVITY, activity.getProgramSlug(), runKey, console);
            }
        } catch (Exception e) {
            throw new IllegalStateException(e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName(), e);
        }

        List<ActivityInstancePersistentData> results = new ArrayList<>();

        for (Map.Entry<String, String> value : containerProgramService.resultValues(activity.getProject(), runKey).entrySet()) {
            ActivityInstancePersistentData data = new ActivityInstancePersistentData();
            data.setDataKey(value.getKey());
            data.setDataValue(value.getValue());
            results.add(data);
        }

        if (!outcome.ok()) {
            // The stored data of a failed run is lost with the exception - the console and the
            // result files stay.
            throw new IllegalStateException(outcome.timedOut ? "The program was stopped before it finished." : "The program ended with an error (exit code " + outcome.exitCode + ").");
        }

        return results;
    }

    @Override
    public void terminateActivity()
    {
        if (runKey != null) {
            containerProgramService.stop(activity.getProject(), runKey);
        }
    }
}
