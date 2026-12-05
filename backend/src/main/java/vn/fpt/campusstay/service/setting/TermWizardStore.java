package vn.fpt.campusstay.service.setting;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import vn.fpt.campusstay.config.TimeConfig;
import vn.fpt.campusstay.exception.FieldErrors;
import vn.fpt.campusstay.service.setting.TermWizardService.Check;

/** Values and labels the Term wizard reads and saves with. */
@Component
class TermWizardStore {

    static final List<String> STEPS = List.of("general", "timeline", "rooms", "prices", "rules", "information");
    static final Set<String> GENERAL_FIELDS = Set.of("name", "stayStart", "stayEnd");
    static final Set<String> TIMELINE_FIELDS = Set.of("publishAt", "requestsOpenAt", "requestsCloseAt",
            "decisionsDueAt", "reconciliationDueAt", "feesIssueAt", "feesDueAt", "registrationOpensAt",
            "registrationClosesAt", "resultsPublishedAt", "round2ClosesAt", "round2ResultsBy", "roommateHours",
            "depositHours", "balanceDueAt", "checkInStart", "checkInEnd", "checkOutBy");
    static final Set<String> ROOM_FIELDS = Set.of("blocks", "excludedRooms", "roomTypes", "roomClasses",
            "reservedNewPercent");
    static final Set<String> INFORMATION_FIELDS = Set.of("houseRules", "faq");
    static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final JdbcClient jdbc;
    private final TermDrafts drafts;
    private final Catalog catalog;
    private final ObjectProvider<TermInvoices> invoices;

    TermWizardStore(JdbcClient jdbc, TermDrafts drafts, Catalog catalog, ObjectProvider<TermInvoices> invoices) {
        this.jdbc = jdbc;
        this.drafts = drafts;
        this.catalog = catalog;
        this.invoices = invoices;
    }

    /** What stops a Draft from being published. */
    List<Check> checks(TermDrafts.Term t, TermTimelines.Previous previous, List<TermPlan.Difference> changed,
            Instant now) {
        List<Check> checks = new ArrayList<>();
        FieldErrors general = new FieldErrors();
        checkGeneral(t.name(), t.stayStart(), t.stayEnd(), general);
        drafts.overlapping(t.stayStart(), t.stayEnd(), t.id()).ifPresent(other -> general.add("stayStart",
                "The stay dates overlap " + other + ". Published Terms cannot overlap."));
        general.messages().forEach((field, message) -> checks.add(new Check("general", field, message)));
        FieldErrors timeline = new FieldErrors();
        TermTimelines.check(t.timeline(), t.stayStart(), t.stayEnd(), previous, true, timeline);
        if (t.timeline().requestsOpenAt() != null && t.timeline().requestsOpenAt().isBefore(now)) {
            timeline.add("requestsOpenAt", "The requests window would open before students see the Term: move it after today.");
        }
        timeline.messages().forEach((field, message) -> checks.add(new Check("timeline", field, message)));
        for (TermPlan.Difference d : changed) {
            if (d.reason() == null || d.reason().isBlank()) {
                checks.add(new Check(stepOf(d.field()), d.field(), "Give a reason for changing the Manager's value."));
            }
        }
        if (t.wizardStep() < STEPS.size()) {
            checks.add(new Check(STEPS.get(Math.max(0, t.wizardStep())), null,
                    "Save every step of the wizard before publishing."));
        }
        return checks;
    }

    void limits(TermDrafts.Term t, Instant now, List<String> fixed, List<String> extendOnly) {
        TermPlan.Timeline v = t.timeline();
        Map<String, Object> values = timelineValues(v);
        for (String start : List.of("publishAt", "requestsOpenAt", "feesIssueAt", "registrationOpensAt",
                "resultsPublishedAt", "checkInStart")) {
            if (passed(values.get(start), now)) {
                fixed.add(start);
            }
        }
        Map<String, String> deadlines = new LinkedHashMap<>();
        deadlines.put("requestsCloseAt", "requestsOpenAt");
        deadlines.put("decisionsDueAt", "requestsOpenAt");
        deadlines.put("reconciliationDueAt", "requestsOpenAt");
        deadlines.put("feesDueAt", "feesIssueAt");
        deadlines.put("registrationClosesAt", "registrationOpensAt");
        deadlines.put("round2ClosesAt", "resultsPublishedAt");
        deadlines.put("round2ResultsBy", "round2ClosesAt");
        deadlines.put("balanceDueAt", "resultsPublishedAt");
        deadlines.put("checkInEnd", "checkInStart");
        deadlines.put("checkOutBy", "checkInStart");
        deadlines.forEach((deadline, start) -> {
            if (passed(values.get(start), now)) {
                extendOnly.add(deadline);
            }
        });
    }

    static Map<String, Object> timelineValues(TermPlan.Timeline t) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("publishAt", t.publishAt());
        v.put("requestsOpenAt", t.requestsOpenAt());
        v.put("requestsCloseAt", t.requestsCloseAt());
        v.put("decisionsDueAt", t.decisionsDueAt());
        v.put("reconciliationDueAt", t.reconciliationDueAt());
        v.put("feesIssueAt", t.feesIssueAt());
        v.put("feesDueAt", t.feesDueAt());
        v.put("registrationOpensAt", t.registrationOpensAt());
        v.put("registrationClosesAt", t.registrationClosesAt());
        v.put("resultsPublishedAt", t.resultsPublishedAt());
        v.put("round2ClosesAt", t.round2ClosesAt());
        v.put("round2ResultsBy", t.round2ResultsBy());
        v.put("roommateHours", t.roommateHours());
        v.put("depositHours", t.depositHours());
        v.put("balanceDueAt", t.balanceDueAt());
        v.put("checkInStart", t.checkInStart());
        v.put("checkInEnd", t.checkInEnd());
        v.put("checkOutBy", t.checkOutBy());
        return v;
    }

    static boolean passed(Object value, Instant now) {
        if (value instanceof Instant i) {
            return !i.isAfter(now);
        }
        if (value instanceof LocalDate d) {
            return !d.isAfter(today(now));
        }
        return false;
    }

    static void checkGeneral(String name, LocalDate stayStart, LocalDate stayEnd, FieldErrors errors) {
        errors.check(name != null && name.length() <= 100, "name", "Enter the Term name in at most 100 characters.");
        errors.check(stayStart != null, "stayStart", "Enter the first day of the stay.");
        errors.check(stayEnd != null, "stayEnd", "Enter the last day of the stay.");
        if (stayStart != null && stayEnd != null) {
            errors.check(stayStart.isBefore(stayEnd), "stayEnd", "The stay must end after it starts.");
        }
    }

    static String stepOf(String field) {
        if (GENERAL_FIELDS.contains(field)) {
            return "general";
        }
        if (TIMELINE_FIELDS.contains(field)) {
            return "timeline";
        }
        if (INFORMATION_FIELDS.contains(field)) {
            return "information";
        }
        return ROOM_FIELDS.contains(field) ? "rooms" : "prices";
    }

    Optional<TermDrafts.Term> previousTerm(LocalDate stayStart, Long exceptId) {
        if (stayStart == null) {
            return Optional.empty();
        }
        return jdbc.sql("""
                SELECT id FROM cfg_term WHERE status <> 'DRAFT' AND stay_start < :start AND id <> :except
                ORDER BY stay_start DESC LIMIT 1
                """)
                .param("start", stayStart).param("except", exceptId == null ? -1L : exceptId)
                .query(Long.class).optional().flatMap(drafts::find);
    }

    boolean invoicesExist(long termId) {
        TermInvoices port = invoices.getIfAvailable();
        return port != null && port.anyIssued(termId);
    }

    /** The items the Term offers: every one when {@code offer} is empty. */
    static <T> List<T> offered(List<T> items, Set<Long> offer, Function<T, Long> id) {
        return offer.isEmpty() ? items : items.stream().filter(x -> offer.contains(id.apply(x))).toList();
    }

    List<Catalog.RoomTypeInfo> activeTypes() {
        return catalog.roomTypes().stream().filter(Catalog.RoomTypeInfo::active).toList();
    }

    List<Catalog.RoomClassInfo> activeClasses() {
        return catalog.roomClasses().stream().filter(Catalog.RoomClassInfo::active).toList();
    }

    Map<Long, String> typeNames() {
        Map<Long, String> names = new LinkedHashMap<>();
        catalog.roomTypes().forEach(t -> names.put(t.id(), t.name()));
        return names;
    }

    Map<Long, String> classNames() {
        Map<Long, String> names = new LinkedHashMap<>();
        catalog.roomClasses().forEach(c -> names.put(c.id(), c.name()));
        return names;
    }

    static LocalDate today(Instant now) {
        return LocalDate.ofInstant(now, TimeConfig.CAMPUS_ZONE);
    }
}
