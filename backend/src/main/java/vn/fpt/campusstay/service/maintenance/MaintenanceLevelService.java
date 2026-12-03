package vn.fpt.campusstay.service.maintenance;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import vn.fpt.campusstay.common.audit.AuditLog;
import vn.fpt.campusstay.exception.FieldErrors;
import vn.fpt.campusstay.repository.maintenance.RequestStore;
import vn.fpt.campusstay.security.AuthenticatedUser;
import vn.fpt.campusstay.security.CurrentUser;
import vn.fpt.campusstay.security.Permission;
import vn.fpt.campusstay.security.Role;
import vn.fpt.campusstay.service.inventory.Inventory;
import vn.fpt.campusstay.service.setting.Lookups;

/**
 * Admin › Maintenance levels (V161, V163): the priority levels of a Maintenance Request, the severity levels of an
 * inspection checklist item, the rules giving a request its priority and the signs of each furniture condition. Each
 * list is saved whole, like the furniture condition levels: a level sent with its code is changed, one without a code
 * is added and one left out is removed. A level still in use cannot be removed (it can be turned off); codes never
 * change, so requests and published checklist versions keep theirs.
 *
 * <p>The levels alone decide a request's priority (user decision 02/12/2026): Staff and Managers do not change it, and
 * saving the severity levels or the rules re-applies them to the requests still open. Staff, Managers and Admins read
 * everything on one page ({@link #guide()}).
 */
@Service
public class MaintenanceLevelService {

    /** Colours a priority level may show with (web Tag tones). */
    public static final List<String> TONES = List.of("Danger", "Warning", "Info", "Success", "Neutral");

    /** Conditions of a furniture item that open a request, with their handover keys. */
    static final List<String> CONDITIONS = List.of("WORN", "DAMAGED", "MISSING");

    /** Statuses of a request whose priority still follows the rules. */
    private static final String OPEN = "m.status IN ('SUBMITTED', 'ASSIGNED', 'IN_PROGRESS')";

    private static final int MAX_LEVELS = 10;
    private static final int NAME_MAX = 40;
    private static final int DESCRIPTION_MAX = 500;
    private static final int SIGN_MAX = 300;

    /**
     * @param requests    Maintenance Requests with this level
     * @param removable   no request, severity level or rule uses it
     * @param description when to use the level, shown to Staff and Managers
     */
    public record PriorityItem(String code, String name, String nameVi, String tone, boolean urgent, boolean active,
            long requests, boolean removable, String description) {
    }

    /** @param items checklist items (of any version) with this level */
    public record SeverityItem(String code, String name, String nameVi, String priority, boolean active, long items,
            boolean removable, String description) {
    }

    /** @param furnitureTypeId null = any type */
    public record FurnitureRule(String furnitureTypeId, String condition, String priority) {
    }

    /** A repair category's own rule for students' requests; a null priority = as for any category. */
    public record CategoryRule(String category, String normal, String urgent) {
    }

    /**
     * @param studentNormal, studentUrgent the student's request for any category
     * @param categories                   rules of a repair category, which win over any category
     */
    public record Rules(String studentNormal, String studentUrgent, List<FurnitureRule> furniture,
            List<CategoryRule> categories) {
    }

    /** What a condition looks like for a furniture type (null = any type). */
    public record Sign(String furnitureTypeId, String condition, String description) {
    }

    public record FurnitureTypeOption(String id, String code, String name, String nameVi, boolean active) {
    }

    /** @param code {@code WORN}, {@code DAMAGED} or {@code MISSING} */
    public record ConditionOption(String code, String name, String nameVi, int remainingPercent) {
    }

    /** A repair category (cfg_lookup MAINTENANCE_CATEGORY); {@code label} is English, the web translates it. */
    public record CategoryOption(String code, String label) {
    }

    public record Page(List<PriorityItem> priorities, List<SeverityItem> severities, Rules rules,
            List<FurnitureTypeOption> furnitureTypes, List<ConditionOption> conditions, List<String> tones,
            List<CategoryOption> categories, List<Sign> signs) {
    }

    /** {@code code}: an existing level's, or empty for a new one. */
    public record PriorityValue(String code, String name, String nameVi, String tone, Boolean urgent, Boolean active,
            String description) {
    }

    /** {@code priority}: the code of a priority level. */
    public record SeverityValue(String code, String name, String nameVi, String priority, Boolean active,
            String description) {
    }

    /** What every screen needs to show the levels (labels in both languages, colours, criteria). */
    public record LevelLabel(String code, String name, String nameVi, String tone, boolean urgent, boolean active,
            String description) {
    }

    public record Labels(List<LevelLabel> priorities, List<LevelLabel> severities) {
    }

    // ---------------------------------------------------------------- the guide (Staff, Managers, Admins)

    public record GuidePriority(String code, String name, String nameVi, String tone, boolean urgent,
            String description) {
    }

    /** @param priority the code of the priority a failed item gets */
    public record GuideSeverity(String code, String name, String nameVi, String priority, String description) {
    }

    /** @param sign what the condition looks like on any furniture type */
    public record GuideCondition(String code, String name, String nameVi, int remainingPercent, String sign) {
    }

    /** @param own the category has its own rule (otherwise it follows "any category") */
    public record GuideCategory(String code, String label, String normal, String urgent, boolean own) {
    }

    /** @param ownRule, ownSign the type has its own rule or signs (otherwise those of any type) */
    public record GuideCell(String condition, String priority, String sign, boolean ownRule, boolean ownSign) {
    }

    public record GuideFurniture(String id, String code, String name, String nameVi, List<GuideCell> cells) {
    }

    /** An item of a published checklist: what a Fail in an inspection opens. */
    public record GuideChecklistItem(String checklist, String label, String category, String severity,
            String priority) {
    }

    public record Guide(List<GuidePriority> priorities, List<GuideSeverity> severities,
            List<GuideCondition> conditions, String studentNormal, String studentUrgent,
            List<GuideCategory> categories, List<GuideFurniture> furniture, List<GuideChecklistItem> checklistItems) {
    }

    private final JdbcClient jdbc;
    private final MaintenanceLevels levels;
    private final Inventory inventory;
    private final Lookups lookups;
    private final RequestStore requests;
    private final CurrentUser currentUser;
    private final AuditLog audit;
    private final Clock clock;

    MaintenanceLevelService(JdbcClient jdbc, MaintenanceLevels levels, Inventory inventory, Lookups lookups,
            RequestStore requests, CurrentUser currentUser, AuditLog audit, Clock clock) {
        this.jdbc = jdbc;
        this.levels = levels;
        this.inventory = inventory;
        this.lookups = lookups;
        this.requests = requests;
        this.currentUser = currentUser;
        this.audit = audit;
        this.clock = clock;
    }

    // ---------------------------------------------------------------- read

    /** Any signed-in user: the levels' names and colours, inactive ones too (old requests still show them). */
    @Transactional(readOnly = true)
    public Labels labels() {
        return new Labels(
                levels.priorities().stream().map(p -> new LevelLabel(p.code(), p.name(), p.nameVi(), tone(p.tone()),
                        p.urgent(), p.active(), p.description())).toList(),
                levels.severities().stream().map(s -> new LevelLabel(s.code(), s.name(), s.nameVi(),
                        priorityTone(s.priorityCode()), levels.isUrgent(s.priorityCode()), s.active(),
                        s.description())).toList());
    }

    @Transactional(readOnly = true)
    public Page page() {
        currentUser.require(Permission.CONFIGURE);
        Map<String, Long> requestCounts = counts("SELECT priority AS code, count(*) AS n FROM mnt_request GROUP BY 1");
        Map<String, Long> itemCounts = counts(
                "SELECT severity AS code, count(*) AS n FROM mnt_checklist_item GROUP BY 1");
        Set<String> usedByOthers = usedPriorityCodes();
        List<PriorityItem> priorities = levels.priorities().stream().map(p -> {
            long n = requestCounts.getOrDefault(p.code(), 0L);
            return new PriorityItem(p.code(), p.name(), p.nameVi(), tone(p.tone()), p.urgent(), p.active(), n,
                    n == 0 && !usedByOthers.contains(p.code()), p.description());
        }).toList();
        List<SeverityItem> severities = levels.severities().stream().map(s -> {
            long n = itemCounts.getOrDefault(s.code(), 0L);
            return new SeverityItem(s.code(), s.name(), s.nameVi(), s.priorityCode(), s.active(), n, n == 0,
                    s.description());
        }).toList();
        return new Page(priorities, severities, rules(),
                inventory.furnitureTypes().stream().map(t -> new FurnitureTypeOption(String.valueOf(t.id()), t.code(),
                        t.name(), t.nameVi(), t.active())).toList(),
                conditions(), TONES, categories(), signs());
    }

    private List<ConditionOption> conditions() {
        Map<String, Inventory.ConditionLevel> byKey = new HashMap<>();
        for (Inventory.ConditionLevel c : inventory.conditionLevels()) {
            if (c.handoverKey() != null) {
                byKey.putIfAbsent(c.handoverKey().toUpperCase(Locale.ROOT), c);
            }
        }
        return CONDITIONS.stream().map(code -> {
            Inventory.ConditionLevel c = byKey.get(code);
            String fallback = code.charAt(0) + code.substring(1).toLowerCase(Locale.ROOT);
            return new ConditionOption(code, c == null ? fallback : c.name(), c == null ? fallback : c.nameVi(),
                    c == null ? 0 : c.remainingPercent());
        }).toList();
    }

    private List<CategoryOption> categories() {
        return lookups.list("MAINTENANCE_CATEGORY").stream().map(l -> new CategoryOption(l.code(), l.label()))
                .toList();
    }

    private List<Sign> signs() {
        return jdbc.sql("""
                SELECT furniture_type_id, condition, description FROM mnt_condition_sign
                ORDER BY furniture_type_id NULLS FIRST, condition
                """).query((rs, i) -> {
                    long type = rs.getLong("furniture_type_id");
                    return new Sign(rs.wasNull() ? null : String.valueOf(type), rs.getString("condition"),
                            rs.getString("description"));
                }).list();
    }

    private Rules rules() {
        Map<String, String> student = new HashMap<>();
        Map<String, String[]> byCategory = new LinkedHashMap<>();
        List<FurnitureRule> furniture = new ArrayList<>();
        jdbc.sql("""
                SELECT kind, category, urgency, furniture_type_id, condition, priority_code FROM mnt_priority_rule
                ORDER BY kind, category NULLS FIRST, furniture_type_id NULLS FIRST, condition
                """).query(rs -> {
                    if (rs.getString("kind").equals("STUDENT")) {
                        String category = rs.getString("category");
                        if (category == null) {
                            student.put(rs.getString("urgency"), rs.getString("priority_code"));
                        } else {
                            String[] pair = byCategory.computeIfAbsent(category, c -> new String[2]);
                            pair["URGENT".equals(rs.getString("urgency")) ? 1 : 0] = rs.getString("priority_code");
                        }
                    } else {
                        long type = rs.getLong("furniture_type_id");
                        furniture.add(new FurnitureRule(rs.wasNull() ? null : String.valueOf(type),
                                rs.getString("condition"), rs.getString("priority_code")));
                    }
                });
        List<CategoryRule> categories = byCategory.entrySet().stream()
                .map(e -> new CategoryRule(e.getKey(), e.getValue()[0], e.getValue()[1])).toList();
        return new Rules(student.get("NORMAL"), student.get("URGENT"), furniture, categories);
    }

    /**
     * Staff, Managers and Admins: every level with its criteria and what gives a request each one — students' requests
     * by category, failed items of the published checklists, furniture by type and condition with its signs.
     */
    @Transactional(readOnly = true)
    public Guide guide() {
        currentUser.require(Role.STAFF, Role.MANAGER, Role.ADMIN);
        List<GuidePriority> priorities = levels.priorities().stream().filter(MaintenanceLevels.Priority::active)
                .map(p -> new GuidePriority(p.code(), p.name(), p.nameVi(), tone(p.tone()), p.urgent(),
                        p.description()))
                .toList();
        List<GuideSeverity> severities = levels.severities().stream().filter(MaintenanceLevels.Severity::active)
                .map(s -> new GuideSeverity(s.code(), s.name(), s.nameVi(), s.priorityCode(), s.description()))
                .toList();
        List<Sign> signs = signs();
        Map<String, String> signByKey = new HashMap<>();
        for (Sign s : signs) {
            signByKey.put((s.furnitureTypeId() == null ? "" : s.furnitureTypeId()) + ":" + s.condition(),
                    s.description());
        }
        List<GuideCondition> conditions = conditions().stream().map(c -> new GuideCondition(c.code(), c.name(),
                c.nameVi(), c.remainingPercent(), signByKey.get(":" + c.code()))).toList();
        Rules rules = rules();
        Map<String, CategoryRule> own = rules.categories().stream()
                .collect(Collectors.toMap(CategoryRule::category, Function.identity(), (a, b) -> a));
        List<GuideCategory> categories = categories().stream().map(c -> {
            CategoryRule r = own.get(c.code());
            return new GuideCategory(c.code(), c.label(),
                    r != null && r.normal() != null ? r.normal() : rules.studentNormal(),
                    r != null && r.urgent() != null ? r.urgent() : rules.studentUrgent(), r != null);
        }).toList();
        Map<String, String> ruleByKey = new HashMap<>();
        for (FurnitureRule r : rules.furniture()) {
            ruleByKey.put((r.furnitureTypeId() == null ? "" : r.furnitureTypeId()) + ":" + r.condition(),
                    r.priority());
        }
        List<GuideFurniture> furniture = inventory.furnitureTypes().stream().filter(Inventory.FurnitureType::active)
                .map(t -> new GuideFurniture(String.valueOf(t.id()), t.code(), t.name(), t.nameVi(),
                        CONDITIONS.stream().map(c -> {
                            String key = t.id() + ":" + c;
                            String rule = ruleByKey.get(key);
                            String sign = signByKey.get(key);
                            return new GuideCell(c, rule != null ? rule : ruleByKey.get(":" + c),
                                    sign != null ? sign : signByKey.get(":" + c), rule != null, sign != null);
                        }).toList()))
                .toList();
        List<GuideChecklistItem> items = jdbc.sql("""
                SELECT c.name, i.label, i.category, i.severity FROM mnt_checklist c
                JOIN mnt_checklist_item i ON i.checklist_id = c.id
                WHERE c.status = 'PUBLISHED'
                ORDER BY c.name, i.sort_order, i.id
                """).query((rs, i) -> new GuideChecklistItem(rs.getString("name"), rs.getString("label"),
                        lookups.find("MAINTENANCE_CATEGORY", rs.getString("category")).map(Lookups.Lookup::label)
                                .orElse(rs.getString("category")),
                        rs.getString("severity"), levels.priorityForSeverity(rs.getString("severity"))))
                .list();
        return new Guide(priorities, severities, conditions, rules.studentNormal(), rules.studentUrgent(), categories,
                furniture, items);
    }

    // ---------------------------------------------------------------- priorities

    /** Replaces the priority levels; their order is their rank (the most pressing first). */
    @Transactional
    public void setPriorities(List<PriorityValue> values) {
        currentUser.require(Permission.CONFIGURE);
        Map<String, MaintenanceLevels.Priority> before = levels.priorities().stream()
                .collect(Collectors.toMap(MaintenanceLevels.Priority::code, Function.identity(), (a, b) -> a,
                        LinkedHashMap::new));
        List<PriorityValue> list = values == null ? List.of() : values.stream().filter(Objects::nonNull).toList();
        FieldErrors errors = new FieldErrors();
        errors.check(!list.isEmpty(), "items", "Keep at least one priority level.");
        errors.check(list.size() <= MAX_LEVELS, "items", "Use at most " + MAX_LEVELS + " levels.");
        errors.throwIfAny();
        Set<String> codes = new HashSet<>();
        Names names = new Names();
        List<PriorityValue> clean = new ArrayList<>();
        for (PriorityValue v : list) {
            String code = code(v.code());
            if (code != null && (!before.containsKey(code) || !codes.add(code))) {
                throw FieldErrors.single("items", "This level does not exist.");
            }
            String nameVi = trim(v.nameVi());
            String name = trim(v.name()).isEmpty() ? nameVi : trim(v.name());
            names.check(name, nameVi);
            String tone = TONES.stream().filter(t -> t.equalsIgnoreCase(trim(v.tone()))).findFirst().orElse(null);
            if (tone == null) {
                throw FieldErrors.single("items", "Choose a colour from the list.");
            }
            clean.add(new PriorityValue(code, name, nameVi, tone.toUpperCase(Locale.ROOT),
                    Boolean.TRUE.equals(v.urgent()), v.active() == null || v.active(), description(v.description())));
        }
        if (clean.stream().noneMatch(v -> v.active())) {
            throw FieldErrors.single("items", "Keep at least one level on.");
        }
        Set<String> used = usedPriorityCodes();
        used.addAll(jdbc.sql("SELECT DISTINCT priority FROM mnt_request").query(String.class).list());
        Set<String> inRules = new HashSet<>(jdbc.sql("SELECT DISTINCT priority_code FROM mnt_priority_rule")
                .query(String.class).list());
        inRules.addAll(jdbc.sql("SELECT DISTINCT priority_code FROM mnt_severity_level WHERE active")
                .query(String.class).list());
        for (MaintenanceLevels.Priority old : before.values()) {
            if (!codes.contains(old.code()) && used.contains(old.code())) {
                throw FieldErrors.single("items", "\"" + old.name()
                        + "\" is still used by requests, severity levels or rules: turn it off instead.");
            }
        }
        for (PriorityValue v : clean) {
            if (v.code() != null && !v.active() && inRules.contains(v.code())) {
                throw FieldErrors.single("items", "\"" + v.name()
                        + "\" gives requests their priority in a severity level or a rule: choose another level there first.");
            }
        }
        Map<String, Object> change = new LinkedHashMap<>();
        for (MaintenanceLevels.Priority old : before.values()) {
            if (!codes.contains(old.code())) {
                jdbc.sql("DELETE FROM mnt_priority_level WHERE code = :c").param("c", old.code()).update();
                change.put(old.name(), List.of(old.name(), "removed"));
            }
        }
        // Ranks are unique only by convention; a new code is taken after the deletes.
        int rank = 1;
        for (PriorityValue v : clean) {
            if (v.code() == null) {
                String code = newCode("P", "SELECT code FROM mnt_priority_level");
                jdbc.sql("""
                        INSERT INTO mnt_priority_level (code, name, name_vi, tone, urgent, active, rank, description)
                        VALUES (:code, :name, :nameVi, :tone, :urgent, :active, :rank, :description)
                        """).param("code", code).param("name", v.name()).param("nameVi", v.nameVi())
                        .param("tone", v.tone()).param("urgent", v.urgent()).param("active", v.active())
                        .param("rank", rank).param("description", v.description()).update();
                change.put(v.name(), List.of("added", describe(v)));
            } else {
                MaintenanceLevels.Priority old = before.get(v.code());
                jdbc.sql("""
                        UPDATE mnt_priority_level SET name = :name, name_vi = :nameVi, tone = :tone, urgent = :urgent,
                               active = :active, rank = :rank, description = :description, updated_at = app_now()
                        WHERE code = :code
                        """).param("name", v.name()).param("nameVi", v.nameVi()).param("tone", v.tone())
                        .param("urgent", v.urgent()).param("active", v.active()).param("rank", rank)
                        .param("description", v.description()).param("code", v.code()).update();
                String was = describe(new PriorityValue(old.code(), old.name(), old.nameVi(), old.tone(), old.urgent(),
                        old.active(), old.description())) + " #" + old.rank();
                String now = describe(v) + " #" + rank;
                if (!was.equals(now)) {
                    change.put(v.name(), List.of(was, now));
                }
            }
            rank++;
        }
        levels.changed();
        if (!change.isEmpty()) {
            audit.record("MAINTENANCE_PRIORITIES_SET", AuditLog.Tone.INFO, "Maintenance level", null,
                    "Priority levels", change);
        }
    }

    // ---------------------------------------------------------------- severities

    /**
     * Replaces the severity levels; their order is their rank (the most serious first). Open requests opened by a
     * failed checklist item take the priority their severity now gives.
     *
     * @return the open requests whose priority changed
     */
    @Transactional
    public int setSeverities(List<SeverityValue> values) {
        AuthenticatedUser user = currentUser.require(Permission.CONFIGURE);
        Map<String, MaintenanceLevels.Severity> before = levels.severities().stream()
                .collect(Collectors.toMap(MaintenanceLevels.Severity::code, Function.identity(), (a, b) -> a,
                        LinkedHashMap::new));
        Set<String> activePriorities = levels.priorities().stream().filter(MaintenanceLevels.Priority::active)
                .map(MaintenanceLevels.Priority::code).collect(Collectors.toSet());
        List<SeverityValue> list = values == null ? List.of() : values.stream().filter(Objects::nonNull).toList();
        FieldErrors errors = new FieldErrors();
        errors.check(!list.isEmpty(), "items", "Keep at least one severity level.");
        errors.check(list.size() <= MAX_LEVELS, "items", "Use at most " + MAX_LEVELS + " levels.");
        errors.throwIfAny();
        Set<String> codes = new HashSet<>();
        Names names = new Names();
        List<SeverityValue> clean = new ArrayList<>();
        for (SeverityValue v : list) {
            String code = code(v.code());
            if (code != null && (!before.containsKey(code) || !codes.add(code))) {
                throw FieldErrors.single("items", "This level does not exist.");
            }
            String nameVi = trim(v.nameVi());
            String name = trim(v.name()).isEmpty() ? nameVi : trim(v.name());
            names.check(name, nameVi);
            String priority = levels.activePriorityCode(v.priority()).orElse(null);
            if (priority == null || !activePriorities.contains(priority)) {
                throw FieldErrors.single("items", "Choose the priority of the request for \"" + name + "\".");
            }
            clean.add(new SeverityValue(code, name, nameVi, priority, v.active() == null || v.active(),
                    description(v.description())));
        }
        if (clean.stream().noneMatch(SeverityValue::active)) {
            throw FieldErrors.single("items", "Keep at least one level on.");
        }
        Set<String> used = new HashSet<>(jdbc.sql("SELECT DISTINCT severity FROM mnt_checklist_item")
                .query(String.class).list());
        used.addAll(jdbc.sql("SELECT DISTINCT rule_severity FROM mnt_request WHERE rule_severity IS NOT NULL")
                .query(String.class).list());
        for (MaintenanceLevels.Severity old : before.values()) {
            if (!codes.contains(old.code()) && used.contains(old.code())) {
                throw FieldErrors.single("items", "\"" + old.name()
                        + "\" is used by checklist items: turn it off instead.");
            }
        }
        Map<String, Object> change = new LinkedHashMap<>();
        for (MaintenanceLevels.Severity old : before.values()) {
            if (!codes.contains(old.code())) {
                jdbc.sql("DELETE FROM mnt_severity_level WHERE code = :c").param("c", old.code()).update();
                change.put(old.name(), List.of(old.name(), "removed"));
            }
        }
        int rank = 1;
        for (SeverityValue v : clean) {
            if (v.code() == null) {
                jdbc.sql("""
                        INSERT INTO mnt_severity_level (code, name, name_vi, priority_code, active, rank, description)
                        VALUES (:code, :name, :nameVi, :priority, :active, :rank, :description)
                        """).param("code", newCode("S", "SELECT code FROM mnt_severity_level"))
                        .param("name", v.name()).param("nameVi", v.nameVi()).param("priority", v.priority())
                        .param("active", v.active()).param("rank", rank).param("description", v.description())
                        .update();
                change.put(v.name(), List.of("added", v.nameVi() + " → " + levels.priorityLabel(v.priority())));
            } else {
                MaintenanceLevels.Severity old = before.get(v.code());
                jdbc.sql("""
                        UPDATE mnt_severity_level SET name = :name, name_vi = :nameVi, priority_code = :priority,
                               active = :active, rank = :rank, description = :description, updated_at = app_now()
                        WHERE code = :code
                        """).param("name", v.name()).param("nameVi", v.nameVi()).param("priority", v.priority())
                        .param("active", v.active()).param("rank", rank).param("description", v.description())
                        .param("code", v.code()).update();
                String was = old.name() + " / " + old.nameVi() + " → " + old.priorityCode()
                        + (old.active() ? "" : " (off)") + " #" + old.rank() + " · " + old.description();
                String now = v.name() + " / " + v.nameVi() + " → " + v.priority() + (v.active() ? "" : " (off)")
                        + " #" + rank + " · " + v.description();
                if (!was.equals(now)) {
                    change.put(v.name(), List.of(was, now));
                }
            }
            rank++;
        }
        levels.changed();
        int updated = reapply(user);
        if (!change.isEmpty()) {
            change.put("openRequestsUpdated", updated);
            audit.record("MAINTENANCE_SEVERITIES_SET", AuditLog.Tone.INFO, "Maintenance level", null,
                    "Severity levels", change);
        }
        return updated;
    }

    // ---------------------------------------------------------------- rules

    /**
     * Replaces the rules. The student's two rules for any category and one rule per condition for any furniture type
     * are required; a rule for a repair category or a furniture type overrides the one for any. Open requests take the
     * priority the rules now give.
     *
     * @return the open requests whose priority changed
     */
    @Transactional
    public int setRules(Rules rules) {
        AuthenticatedUser user = currentUser.require(Permission.CONFIGURE);
        if (rules == null) {
            throw FieldErrors.single("rules", "Send the rules.");
        }
        String normal = activePriority(rules.studentNormal(), "studentNormal");
        String urgent = activePriority(rules.studentUrgent(), "studentUrgent");
        Set<String> categoryCodes = categories().stream().map(CategoryOption::code).collect(Collectors.toSet());
        Map<String, CategoryRule> categories = new LinkedHashMap<>();
        for (CategoryRule r : rules.categories() == null ? List.<CategoryRule>of() : rules.categories()) {
            if (r == null) {
                continue;
            }
            String category = lookups.find("MAINTENANCE_CATEGORY", trim(r.category())).map(Lookups.Lookup::code)
                    .orElse(null);
            if (category == null || !categoryCodes.contains(category)) {
                throw FieldErrors.single("categories", "Choose a repair category from the list.");
            }
            String n = blank(r.normal()) ? null : activePriority(r.normal(), "categories");
            String u = blank(r.urgent()) ? null : activePriority(r.urgent(), "categories");
            if (n == null && u == null) {
                continue;
            }
            if (categories.putIfAbsent(category, new CategoryRule(category, n, u)) != null) {
                throw FieldErrors.single("categories", "Give each repair category one rule.");
            }
        }
        Set<Long> types = inventory.furnitureTypes().stream().map(Inventory.FurnitureType::id)
                .collect(Collectors.toSet());
        Map<String, FurnitureRule> clean = new LinkedHashMap<>();
        for (FurnitureRule r : rules.furniture() == null ? List.<FurnitureRule>of() : rules.furniture()) {
            if (r == null) {
                continue;
            }
            String condition = trim(r.condition()).toUpperCase(Locale.ROOT);
            if (!CONDITIONS.contains(condition)) {
                throw FieldErrors.single("furniture", "Choose Worn, Damaged or Missing.");
            }
            Long type = furnitureType(r.furnitureTypeId(), types);
            String priority = activePriority(r.priority(), "furniture");
            String key = (type == null ? "" : type) + ":" + condition;
            if (clean.putIfAbsent(key, new FurnitureRule(type == null ? null : String.valueOf(type), condition,
                    priority)) != null) {
                throw FieldErrors.single("furniture", "Give each furniture type and condition one rule.");
            }
        }
        for (String condition : CONDITIONS) {
            if (!clean.containsKey(":" + condition)) {
                throw FieldErrors.single("furniture", "Keep a rule for any furniture type in each condition.");
            }
        }
        Rules before = rules();
        jdbc.sql("DELETE FROM mnt_priority_rule").update();
        jdbc.sql("""
                INSERT INTO mnt_priority_rule (kind, urgency, priority_code) VALUES
                  ('STUDENT', 'NORMAL', :normal), ('STUDENT', 'URGENT', :urgent)
                """).param("normal", normal).param("urgent", urgent).update();
        for (CategoryRule r : categories.values()) {
            for (String[] pair : new String[][] { { "NORMAL", r.normal() }, { "URGENT", r.urgent() } }) {
                if (pair[1] != null) {
                    jdbc.sql("""
                            INSERT INTO mnt_priority_rule (kind, category, urgency, priority_code)
                            VALUES ('STUDENT', :category, :urgency, :priority)
                            """).param("category", r.category()).param("urgency", pair[0]).param("priority", pair[1])
                            .update();
                }
            }
        }
        for (FurnitureRule r : clean.values()) {
            jdbc.sql("""
                    INSERT INTO mnt_priority_rule (kind, furniture_type_id, condition, priority_code)
                    VALUES ('FURNITURE', :type::bigint, :condition, :priority)
                    """).param("type", r.furnitureTypeId() == null ? null : Long.parseLong(r.furnitureTypeId()))
                    .param("condition", r.condition()).param("priority", r.priority()).update();
        }
        int updated = reapply(user);
        Rules after = new Rules(normal, urgent, List.copyOf(clean.values()), List.copyOf(categories.values()));
        if (!summary(before).equals(summary(after))) {
            Map<String, Object> change = new LinkedHashMap<>();
            change.put("rules", List.of(summary(before), summary(after)));
            change.put("openRequestsUpdated", updated);
            audit.record("MAINTENANCE_PRIORITY_RULES_SET", AuditLog.Tone.INFO, "Maintenance level", null,
                    "Priority rules", change);
        }
        return updated;
    }

    // ---------------------------------------------------------------- signs

    /** Replaces the signs of each condition, for any furniture type and for each type; a blank sign is removed. */
    @Transactional
    public void setSigns(List<Sign> values) {
        currentUser.require(Permission.CONFIGURE);
        Set<Long> types = inventory.furnitureTypes().stream().map(Inventory.FurnitureType::id)
                .collect(Collectors.toSet());
        Map<String, Sign> clean = new LinkedHashMap<>();
        for (Sign s : values == null ? List.<Sign>of() : values) {
            if (s == null || blank(s.description())) {
                continue;
            }
            String condition = trim(s.condition()).toUpperCase(Locale.ROOT);
            if (!CONDITIONS.contains(condition)) {
                throw FieldErrors.single("signs", "Choose Worn, Damaged or Missing.");
            }
            String description = trim(s.description());
            if (description.length() > SIGN_MAX) {
                throw FieldErrors.single("signs", "Describe each sign in at most " + SIGN_MAX + " characters.");
            }
            Long type = furnitureType(s.furnitureTypeId(), types);
            String key = (type == null ? "" : type) + ":" + condition;
            if (clean.putIfAbsent(key, new Sign(type == null ? null : String.valueOf(type), condition,
                    description)) != null) {
                throw FieldErrors.single("signs", "Give each furniture type and condition one description.");
            }
        }
        String before = signs().stream().map(MaintenanceLevelService::signKey).sorted()
                .collect(Collectors.joining("; "));
        jdbc.sql("DELETE FROM mnt_condition_sign").update();
        for (Sign s : clean.values()) {
            jdbc.sql("""
                    INSERT INTO mnt_condition_sign (furniture_type_id, condition, description)
                    VALUES (:type::bigint, :condition, :description)
                    """).param("type", s.furnitureTypeId() == null ? null : Long.parseLong(s.furnitureTypeId()))
                    .param("condition", s.condition()).param("description", s.description()).update();
        }
        String after = clean.values().stream().map(MaintenanceLevelService::signKey).sorted()
                .collect(Collectors.joining("; "));
        if (!before.equals(after)) {
            Map<String, Object> change = new LinkedHashMap<>();
            change.put("signs", List.of(before, after));
            audit.record("MAINTENANCE_CONDITION_SIGNS_SET", AuditLog.Tone.INFO, "Maintenance level", null,
                    "Condition signs", change);
        }
    }

    // ---------------------------------------------------------------- re-applying the rules

    /**
     * Gives every open request the priority the levels now give it, with an internal line in its history; then the
     * finished requests follow too, without one (V166, {@code mnt_apply_priority_rules}), so every screen and report
     * shows the levels Admin configured.
     */
    private int reapply(AuthenticatedUser user) {
        int updated = reapplyOpen(user);
        jdbc.sql("SELECT mnt_apply_priority_rules()").query(Integer.class).single();
        return updated;
    }

    private int reapplyOpen(AuthenticatedUser user) {
        Map<Long, MaintenanceLevels.Basis> bases = levels.bases(OPEN, Map.of());
        if (bases.isEmpty()) {
            return 0;
        }
        Map<Long, String> current = new HashMap<>();
        jdbc.sql("SELECT m.id, m.priority FROM mnt_request m WHERE " + OPEN).query(rs -> {
            current.put(rs.getLong("id"), rs.getString("priority"));
        });
        Instant now = Instant.now(clock);
        int updated = 0;
        for (Map.Entry<Long, MaintenanceLevels.Basis> e : bases.entrySet()) {
            String priority = levels.priorityFor(e.getValue());
            if (priority.equals(current.get(e.getKey()))) {
                continue;
            }
            jdbc.sql("UPDATE mnt_request SET priority = :p WHERE id = :id").param("p", priority)
                    .param("id", e.getKey()).update();
            requests.event(e.getKey(), user.userId(), user.role().name(),
                    "Priority set to " + levels.priorityLabel(priority), null, true,
                    now);
            updated++;
        }
        return updated;
    }

    // ---------------------------------------------------------------- helpers

    /** Priority codes a severity level or a rule refers to. */
    private Set<String> usedPriorityCodes() {
        Set<String> used = new HashSet<>(jdbc.sql("SELECT DISTINCT priority_code FROM mnt_priority_rule")
                .query(String.class).list());
        used.addAll(jdbc.sql("SELECT DISTINCT priority_code FROM mnt_severity_level").query(String.class).list());
        return used;
    }

    private String activePriority(String value, String field) {
        return levels.activePriorityCode(value)
                .orElseThrow(() -> FieldErrors.single(field, "Choose a priority from the list."));
    }

    /** A furniture type id from the list, or null for "any type". */
    private static Long furnitureType(String value, Set<Long> types) {
        if (value == null || value.isBlank()) {
            return null;
        }
        long type;
        try {
            type = Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            type = -1L;
        }
        if (!types.contains(type)) {
            throw FieldErrors.single("furniture", "Choose a furniture type from the list.");
        }
        return type;
    }

    private Map<String, Long> counts(String sql) {
        Map<String, Long> counts = new HashMap<>();
        jdbc.sql(sql).query(rs -> {
            counts.put(rs.getString("code"), rs.getLong("n"));
        });
        return counts;
    }

    /** P1, P2, … (or S1, …): the first code no level has; at most 8 characters. */
    private String newCode(String prefix, String sql) {
        Set<String> taken = new HashSet<>(jdbc.sql(sql).query(String.class).list());
        for (int i = 1; ; i++) {
            if (!taken.contains(prefix + i)) {
                return prefix + i;
            }
        }
    }

    private String priorityTone(String priorityCode) {
        return levels.priorities().stream().filter(p -> p.code().equals(priorityCode)).map(p -> tone(p.tone()))
                .findFirst().orElse("Neutral");
    }

    private static String tone(String dbTone) {
        return TONES.stream().filter(t -> t.equalsIgnoreCase(dbTone)).findFirst().orElse("Neutral");
    }

    private static String describe(PriorityValue v) {
        return v.name() + " / " + v.nameVi() + " · " + v.tone().toLowerCase(Locale.ROOT)
                + (Boolean.TRUE.equals(v.urgent()) ? " · urgent" : "") + (Boolean.FALSE.equals(v.active()) ? " (off)" : "")
                + (v.description() == null || v.description().isEmpty() ? "" : " · " + v.description());
    }

    private static String summary(Rules r) {
        return "student " + r.studentNormal() + "/" + r.studentUrgent() + "; categories "
                + (r.categories() == null ? "" : r.categories().stream()
                        .map(c -> c.category() + "=" + c.normal() + "/" + c.urgent()).sorted()
                        .collect(Collectors.joining(", ")))
                + "; furniture " + r.furniture().stream()
                .map(f -> (f.furnitureTypeId() == null ? "any" : f.furnitureTypeId()) + ":" + f.condition() + "="
                        + f.priority())
                .sorted().collect(Collectors.joining(", "));
    }

    private static String signKey(Sign s) {
        return (s.furnitureTypeId() == null ? "any" : s.furnitureTypeId()) + ":" + s.condition() + "="
                + s.description();
    }

    private static String description(String value) {
        String d = trim(value);
        if (d.length() > DESCRIPTION_MAX) {
            throw FieldErrors.single("items", "Describe each level in at most " + DESCRIPTION_MAX + " characters.");
        }
        return d;
    }

    private static String code(String value) {
        return value == null || value.isBlank() ? null : value.trim().toUpperCase(Locale.ROOT);
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static String trim(String value) {
        return value == null ? "" : value.trim();
    }

    /** Each level needs its own names, at most 40 characters. */
    private static final class Names {
        private final Set<String> en = new HashSet<>();
        private final Set<String> vi = new HashSet<>();

        void check(String name, String nameVi) {
            if (name.isEmpty() || nameVi.isEmpty() || name.length() > NAME_MAX || nameVi.length() > NAME_MAX) {
                throw FieldErrors.single("items", "Enter a name of at most " + NAME_MAX + " characters.");
            }
            if (!en.add(name.toLowerCase(Locale.ROOT)) || !vi.add(nameVi.toLowerCase(Locale.ROOT))) {
                throw FieldErrors.single("items", "Give each level its own name.");
            }
        }
    }
}
