package ch.ksfx.services.process;

import ch.ksfx.model.Agent;
import ch.ksfx.model.Project;
import ch.ksfx.model.issues.IssueTracker;
import ch.ksfx.model.process.*;
import ch.ksfx.model.user.User;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.ebean.DB;
import org.springframework.stereotype.Service;

import java.text.Normalizer;
import java.util.*;

/**
 * Roles (responsibilities) and process templates: lookup, validation and saving. Running cases are
 * ProcessEngine's business. Templates are only ever copied into cases, so editing or deleting one
 * never changes a running case.
 */
@Service
public class ProcessService
{
    public static final int MAX_DURATION_DAYS = 365;
    public static final List<String> FIELD_TYPES = List.of("text", "longtext", "number", "date");

    static final ObjectMapper JSON = new ObjectMapper().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    /** A field a case asks for when it is started (template.fields JSON). */
    public static class ProcessField
    {
        public String key;
        public String label;
        public String type = "text";
        public boolean required;

        public String getKey() { return key; }
        public String getLabel() { return label; }
        public String getType() { return type; }
        public boolean getRequired() { return required; }
    }

    /** One step as the template editor sends it. */
    public static class StepDef
    {
        public String name;
        public String type = "TASK";
        public Long roleId;
        public Integer durationDays = 1;
        public boolean parallel;
        public String approvalsRequired = "ONE";
        public boolean fourEyes = true;
        public Integer rejectToPosition;
        public boolean agentsMayApprove;
        public String instructions;
    }

    // ---- roles ----

    public List<ProcessRole> rolesOf(Project project)
    {
        return DB.find(ProcessRole.class).where().eq("project.id", project.getId()).orderBy("name, id").findList();
    }

    public ProcessRole roleForId(Long id)
    {
        return id == null ? null : DB.find(ProcessRole.class, id);
    }

    public ProcessRoleMember memberForId(Long id)
    {
        return id == null ? null : DB.find(ProcessRoleMember.class, id);
    }

    public List<ProcessRoleMember> membersOf(ProcessRole role)
    {
        return DB.find(ProcessRoleMember.class).where().eq("role.id", role.getId()).orderBy("position, id").findList();
    }

    public String saveRole(ProcessRole role, String name, String description)
    {
        if (name == null || name.isBlank()) {
            return "A role needs a name.";
        }

        for (ProcessRole other : rolesOf(role.getProject())) {
            if (!other.getId().equals(role.getId()) && other.getName().equalsIgnoreCase(name.trim())) {
                return "There already is a role \"" + other.getName() + "\".";
            }
        }

        role.setName(limit(name.trim()));
        role.setDescription(description == null || description.isBlank() ? null : description.trim());

        if (role.getCreatedAt() == null) {
            role.setCreatedAt(new Date());
        }

        DB.save(role);

        return null;
    }

    public void deleteRole(ProcessRole role)
    {
        DB.delete(role); // members cascade, template/case steps keep the role name (role_id SET NULL)
    }

    public String addMember(ProcessRole role, User user, Agent agent)
    {
        for (ProcessRoleMember member : membersOf(role)) {
            if ((user != null && member.getUser() != null && member.getUser().getId().equals(user.getId()))
                    || (agent != null && member.getAgent() != null && member.getAgent().getId().equals(agent.getId()))) {
                return "Already a member of this role.";
            }
        }

        ProcessRoleMember member = new ProcessRoleMember();
        member.setRole(role);
        member.setUser(user);
        member.setAgent(agent);
        member.setPosition(membersOf(role).size());
        DB.save(member);

        return null;
    }

    public void saveMember(ProcessRoleMember member)
    {
        DB.save(member);
    }

    public void removeMember(ProcessRoleMember member)
    {
        DB.delete(member);
    }

    /** Swaps a member with its neighbour (up = earlier = asked first) and renumbers the role. */
    public void moveMember(ProcessRoleMember member, boolean up)
    {
        List<ProcessRoleMember> members = membersOf(member.getRole());
        int index = -1;

        for (int i = 0; i < members.size(); i++) {
            if (members.get(i).getId().equals(member.getId())) {
                index = i;
            }
        }

        int other = up ? index - 1 : index + 1;

        if (index >= 0 && other >= 0 && other < members.size()) {
            Collections.swap(members, index, other);
        }

        for (int i = 0; i < members.size(); i++) {
            members.get(i).setPosition(i);
            DB.save(members.get(i));
        }
    }

    /** Which roles does this user / agent hold in the project? */
    public List<ProcessRole> rolesHeldBy(Project project, User user)
    {
        List<ProcessRole> roles = new ArrayList<>();

        for (ProcessRole role : rolesOf(project)) {
            for (ProcessRoleMember member : membersOf(role)) {
                if (user != null && member.getUser() != null && member.getUser().getId().equals(user.getId())) {
                    roles.add(role);
                    break;
                }
            }
        }

        return roles;
    }

    // ---- templates ----

    public List<ProcessTemplate> templatesOf(Project project)
    {
        return DB.find(ProcessTemplate.class).where().eq("project.id", project.getId()).orderBy("name, id").findList();
    }

    public ProcessTemplate templateForId(Long id)
    {
        return id == null ? null : DB.find(ProcessTemplate.class, id);
    }

    public List<ProcessTemplateStep> stepsOf(ProcessTemplate template)
    {
        return DB.find(ProcessTemplateStep.class).where().eq("template.id", template.getId()).orderBy("position").findList();
    }

    public List<ProcessField> fieldsOf(ProcessTemplate template)
    {
        return parseFields(template.getFields());
    }

    static List<ProcessField> parseFields(String json)
    {
        if (json == null || json.isBlank()) {
            return new ArrayList<>();
        }

        try {
            return JSON.readValue(json, new TypeReference<List<ProcessField>>() {});
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    public ProcessTemplate createTemplate(Project project, String name, IssueTracker tracker, String createdBy)
    {
        ProcessTemplate template = new ProcessTemplate();
        template.setProject(project);
        template.setName(limit(name.trim()));
        template.setTracker(tracker);
        template.setFields("[]");
        template.setCreatedBy(createdBy);
        template.setCreatedAt(new Date());
        template.setUpdatedAt(template.getCreatedAt());
        DB.save(template);

        return template;
    }

    public void deleteTemplate(ProcessTemplate template)
    {
        DB.delete(template); // steps cascade, cases keep their copy (template_id SET NULL)
    }

    /**
     * Validates and saves a template edit (all or nothing). steps/fields come from the editor as
     * JSON. Returns an error message, or null when saved.
     */
    public String saveTemplate(ProcessTemplate template, String name, String description, IssueTracker tracker, String fieldsJson, String stepsJson)
    {
        Project project = template.getProject();

        if (name == null || name.isBlank()) {
            return "A process needs a name.";
        }

        if (tracker == null || tracker.getProject() == null || !tracker.getProject().getId().equals(project.getId())) {
            return "Choose the tracker the step issues go to.";
        }

        List<ProcessField> fields;
        List<StepDef> steps;

        try {
            fields = fieldsJson == null || fieldsJson.isBlank() ? new ArrayList<>() : JSON.readValue(fieldsJson, new TypeReference<List<ProcessField>>() {});
            steps = stepsJson == null || stepsJson.isBlank() ? new ArrayList<>() : JSON.readValue(stepsJson, new TypeReference<List<StepDef>>() {});
        } catch (Exception e) {
            return "The process definition could not be read.";
        }

        // fields
        Set<String> keys = new HashSet<>();

        for (ProcessField field : fields) {
            if (field.label == null || field.label.isBlank()) {
                return "Every field needs a label.";
            }

            field.label = limit(field.label.trim());
            field.key = keyOf(field.label);

            if (!keys.add(field.key)) {
                return "Two fields are called \"" + field.label + "\".";
            }

            if (!FIELD_TYPES.contains(field.type)) {
                field.type = "text";
            }
        }

        // steps
        if (steps.isEmpty()) {
            return "A process needs at least one step.";
        }

        Map<Long, ProcessRole> roles = new HashMap<>();

        for (ProcessRole role : rolesOf(project)) {
            roles.put(role.getId(), role);
        }

        int[] stage = new int[steps.size()];

        for (int i = 0; i < steps.size(); i++) {
            StepDef step = steps.get(i);
            String label = "Step " + (i + 1);

            if (step.name == null || step.name.isBlank()) {
                return label + " needs a name.";
            }

            step.name = limit(step.name.trim());
            label = "Step " + (i + 1) + " (" + step.name + ")";

            if (!"TASK".equals(step.type) && !"APPROVAL".equals(step.type)) {
                return label + ": unknown step type.";
            }

            if (step.roleId != null && !roles.containsKey(step.roleId)) {
                return label + ": unknown role.";
            }

            if ("APPROVAL".equals(step.type) && step.roleId == null) {
                return label + ": an approval needs a role that approves.";
            }

            if (step.durationDays == null || step.durationDays < 1 || step.durationDays > MAX_DURATION_DAYS) {
                return label + ": the duration must be between 1 and " + MAX_DURATION_DAYS + " days.";
            }

            if (i == 0) {
                step.parallel = false;
            }

            stage[i] = i == 0 ? 0 : step.parallel ? stage[i - 1] : stage[i - 1] + 1;

            if (!"ALL".equals(step.approvalsRequired)) {
                step.approvalsRequired = "ONE";
            }

            if ("APPROVAL".equals(step.type)) {
                if (step.rejectToPosition != null) {
                    int target = step.rejectToPosition - 1;

                    if (target < 0 || target >= i || stage[target] >= stage[i]) {
                        return label + ": a rejection can only send the case back to an earlier step (not a parallel one).";
                    }
                }
            } else {
                step.rejectToPosition = null;
                step.approvalsRequired = "ONE";
                step.agentsMayApprove = false;
            }
        }

        try {
            template.setFields(JSON.writeValueAsString(fields));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }

        template.setName(limit(name.trim()));
        template.setDescription(description == null || description.isBlank() ? null : description.trim());
        template.setTracker(tracker);
        template.setUpdatedAt(new Date());

        try (io.ebean.Transaction transaction = DB.beginTransaction()) {
            DB.save(template);

            for (ProcessTemplateStep old : stepsOf(template)) {
                DB.delete(old);
            }

            for (int i = 0; i < steps.size(); i++) {
                StepDef def = steps.get(i);
                ProcessTemplateStep step = new ProcessTemplateStep();
                step.setTemplate(template);
                step.setPosition(i + 1);
                step.setName(def.name);
                step.setStepType(ProcessStepType.valueOf(def.type));
                step.setRole(def.roleId == null ? null : roles.get(def.roleId));
                step.setDurationDays(def.durationDays);
                step.setParallel(def.parallel);
                step.setApprovalsRequired(def.approvalsRequired);
                step.setFourEyes(def.fourEyes);
                step.setRejectToPosition(def.rejectToPosition);
                step.setAgentsMayApprove(def.agentsMayApprove);
                step.setInstructions(def.instructions == null || def.instructions.isBlank() ? null : def.instructions.trim());
                DB.save(step);
            }

            transaction.commit();
        }

        return null;
    }

    /** The steps as the editor's JSON (for loading the editor). */
    public String stepsJson(ProcessTemplate template)
    {
        List<StepDef> defs = new ArrayList<>();

        for (ProcessTemplateStep step : stepsOf(template)) {
            StepDef def = new StepDef();
            def.name = step.getName();
            def.type = step.getStepType().name();
            def.roleId = step.getRole() == null ? null : step.getRole().getId();
            def.durationDays = step.getDurationDays();
            def.parallel = step.getParallel();
            def.approvalsRequired = step.getApprovalsRequired();
            def.fourEyes = step.getFourEyes();
            def.rejectToPosition = step.getRejectToPosition();
            def.agentsMayApprove = step.getAgentsMayApprove();
            def.instructions = step.getInstructions();
            defs.add(def);
        }

        try {
            return JSON.writeValueAsString(defs);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static String keyOf(String label)
    {
        String key = Normalizer.normalize(label.toLowerCase(Locale.ROOT), Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .replaceAll("[^a-z0-9]+", "_").replaceAll("^_|_$", "");

        return key.isEmpty() ? "field" : key;
    }

    static String limit(String value)
    {
        return value.length() > 255 ? value.substring(0, 255) : value;
    }
}
