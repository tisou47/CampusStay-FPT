package vn.fpt.campusstay.service.maintenance;

import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * The maintenance levels Admin configures (V161, Admin › Maintenance levels): priority levels of a Maintenance
 * Request, severity levels of an inspection checklist item and the rules that give a new request its priority. Every
 * flow that opens or shows a request reads them here instead of fixed lists. The API shows a level by its English
 * name (the web translates it with the Vietnamese name from {@code GET /maintenance/levels}) and accepts its code,
 * English or Vietnamese name.
 */
@Component
public class MaintenanceLevels {

    /** Used when no level or rule answers (the levels table is never empty, see {@code MaintenanceLevelService}). */
    static final String FALLBACK_PRIORITY = "MEDIUM";

    public record Priority(String code, String name, String nameVi, String tone, boolean urgent, boolean active,
            int rank, String description) {
    }

    public record Severity(String code, String name, String nameVi, String priorityCode, boolean active, int rank,
            String description) {
    }

    /**
     * What gives a request its priority (V163): a student's request by its category and urgency, a failed checklist
     * item by its severity, a furniture item by its type and condition; {@code MANUAL} when none is known (older
     * requests), whose priority then stays as it is.
     */
    public record Basis(String kind, String category, String urgency, String severity, String condition,
            Long furnitureTypeId) {

        public static final String STUDENT = "STUDENT";
        public static final String SEVERITY = "SEVERITY";
        public static final String FURNITURE = "FURNITURE";
        public static final String MANUAL = "MANUAL";
    }

    private final JdbcClient jdbc;

    // The levels are read on every request row shown: kept until Admin changes them (single server, ADR-05).
    private volatile List<Priority> priorities;
    private volatile List<Severity> severities;

    MaintenanceLevels(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Admin changed the levels: read them again now and once the transaction ends (commit or rollback). */
    void changed() {
        priorities = null;
        severities = null;
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    priorities = null;
                    severities = null;
                }
            });
        }
    }

    /** Every priority level, the most pressing first. */
    public List<Priority> priorities() {
        List<Priority> cached = priorities;
        if (cached != null) {
            return cached;
        }
        return priorities = jdbc.sql("SELECT * FROM mnt_priority_level ORDER BY rank, code")
                .query((rs, i) -> new Priority(rs.getString("code"), rs.getString("name"), rs.getString("name_vi"),
                        rs.getString("tone"), rs.getBoolean("urgent"), rs.getBoolean("active"), rs.getInt("rank"),
                        rs.getString("description")))
                .list();
    }

    /** Every severity level, the most serious first. */
    public List<Severity> severities() {
        List<Severity> cached = severities;
        if (cached != null) {
            return cached;
        }
        return severities = jdbc.sql("SELECT * FROM mnt_severity_level ORDER BY rank, code")
                .query((rs, i) -> new Severity(rs.getString("code"), rs.getString("name"), rs.getString("name_vi"),
                        rs.getString("priority_code"), rs.getBoolean("active"), rs.getInt("rank"),
                        rs.getString("description")))
                .list();
    }

    /** English names of the active priority levels, for the staff's choice. */
    public List<String> activePriorityLabels() {
        return priorities().stream().filter(Priority::active).map(Priority::name).toList();
    }

    /** English names of the active severity levels, for the checklist editor. */
    public List<String> activeSeverityLabels() {
        return severities().stream().filter(Severity::active).map(Severity::name).toList();
    }

    public String priorityLabel(String code) {
        return priorities().stream().filter(p -> p.code().equals(code)).map(Priority::name).findFirst().orElse(code);
    }

    public String severityLabel(String code) {
        return severities().stream().filter(s -> s.code().equals(code)).map(Severity::name).findFirst().orElse(code);
    }

    /** The priority level a value names (code, English or Vietnamese name), active or not: for filters. */
    public Optional<String> priorityCode(String value) {
        return match(value, priorities().stream().map(p -> new String[] { p.code(), p.name(), p.nameVi() }).toList());
    }

    /** The active priority level a value names: for setting a request's priority. */
    public Optional<String> activePriorityCode(String value) {
        return match(value, priorities().stream().filter(Priority::active)
                .map(p -> new String[] { p.code(), p.name(), p.nameVi() }).toList());
    }

    /** The active severity level a value names: for a checklist item. */
    public Optional<String> activeSeverityCode(String value) {
        return match(value, severities().stream().filter(Severity::active)
                .map(s -> new String[] { s.code(), s.name(), s.nameVi() }).toList());
    }

    public boolean isUrgent(String priorityCode) {
        return priorities().stream().anyMatch(p -> p.code().equals(priorityCode) && p.urgent());
    }

    /** {@code URGENT} when the level is urgent (the Block's urgent SLA timer), else {@code NORMAL}. */
    public String urgencyOf(String priorityCode) {
        return isUrgent(priorityCode) ? "URGENT" : "NORMAL";
    }

    /** The priority a failed checklist item of this severity gives its request. */
    public String priorityForSeverity(String severityCode) {
        return jdbc.sql("SELECT priority_code FROM mnt_severity_level WHERE code = :c").param("c", severityCode)
                .query(String.class).optional().orElseGet(this::fallback);
    }

    /** The priority of a student's request for any category, by the urgency the student chose. */
    public String priorityForStudent(String urgency) {
        return priorityForStudent(null, urgency);
    }

    /**
     * The priority of a student's request, by its repair category and the urgency the student chose ({@code NORMAL}
     * or {@code URGENT}): the rule for the category wins over the rule for any category.
     */
    public String priorityForStudent(String category, String urgency) {
        return jdbc.sql("""
                SELECT priority_code FROM mnt_priority_rule
                WHERE kind = 'STUDENT' AND urgency = :u AND (category = :c OR category IS NULL)
                ORDER BY category IS NULL LIMIT 1
                """).param("u", urgency).param("c", category).query(String.class).optional()
                .orElseGet(this::fallback);
    }

    /** {@code WORN}, {@code DAMAGED} or {@code MISSING}; any other value counts as Damaged. */
    public static String ruleCondition(String condition) {
        String c = condition == null ? "DAMAGED" : condition.trim().toUpperCase(java.util.Locale.ROOT);
        return List.of("WORN", "DAMAGED", "MISSING").contains(c) ? c : "DAMAGED";
    }

    /** The priority a basis gives, or null for {@link Basis#MANUAL} (the request keeps its own). */
    public String priorityFor(Basis b) {
        return switch (b.kind()) {
            case Basis.STUDENT -> priorityForStudent(b.category(), b.urgency());
            case Basis.SEVERITY -> priorityForSeverity(b.severity());
            case Basis.FURNITURE -> priorityForFurniture(b.furnitureTypeId(), b.condition());
            default -> null;
        };
    }

    /** What gives each request its priority, for the requests the SQL condition picks ({@code m} = mnt_request). */
    public java.util.Map<Long, Basis> bases(String where, java.util.Map<String, ?> params) {
        java.util.Map<Long, Basis> out = new java.util.LinkedHashMap<>();
        jdbc.sql("""
                SELECT m.id, m.source, m.category, m.urgency, m.rule_severity, m.rule_condition, fi.furniture_type_id
                FROM mnt_request m LEFT JOIN inv_furniture_item fi ON fi.id = m.furniture_item_id
                WHERE\s""" + where + " ORDER BY m.id").params(params).query(rs -> {
                    long type = rs.getLong("furniture_type_id");
                    Long typeId = rs.wasNull() ? null : type;
                    String kind = "STUDENT".equals(rs.getString("source")) ? Basis.STUDENT
                            : rs.getString("rule_severity") != null ? Basis.SEVERITY
                            : rs.getString("rule_condition") != null ? Basis.FURNITURE : Basis.MANUAL;
                    out.put(rs.getLong("id"), new Basis(kind, rs.getString("category"), rs.getString("urgency"),
                            rs.getString("rule_severity"), rs.getString("rule_condition"), typeId));
                });
        return out;
    }

    /**
     * The priority of a request opened for a furniture item found Worn, Damaged or Missing: the rule for the item's
     * type wins over the rule for any type.
     *
     * @param condition {@code WORN}, {@code DAMAGED} or {@code MISSING} (other values use the Damaged rules)
     */
    public String priorityForFurniture(Long furnitureTypeId, String condition) {
        String c = ruleCondition(condition);
        return jdbc.sql("""
                SELECT priority_code FROM mnt_priority_rule
                WHERE kind = 'FURNITURE' AND condition = :c
                  AND (furniture_type_id = :type::bigint OR furniture_type_id IS NULL)
                ORDER BY furniture_type_id IS NULL LIMIT 1
                """).param("c", c).param("type", furnitureTypeId).query(String.class).optional()
                .orElseGet(this::fallback);
    }

    /** The default: Medium while it exists and is active, otherwise the middle active level. */
    private String fallback() {
        List<Priority> active = priorities().stream().filter(Priority::active).toList();
        if (active.isEmpty() || active.stream().anyMatch(p -> p.code().equals(FALLBACK_PRIORITY))) {
            return FALLBACK_PRIORITY;
        }
        return active.get(active.size() / 2).code();
    }

    private static Optional<String> match(String value, List<String[]> levels) {
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        String v = value.trim();
        return levels.stream().filter(l -> l[0].equalsIgnoreCase(v.replace(' ', '_')) || l[1].equalsIgnoreCase(v)
                || l[2].equalsIgnoreCase(v)).map(l -> l[0]).findFirst();
    }
}
