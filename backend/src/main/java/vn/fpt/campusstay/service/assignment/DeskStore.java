package vn.fpt.campusstay.service.assignment;

import java.math.BigDecimal;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.text.Normalizer;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import vn.fpt.campusstay.service.setting.TermCatalog;
import vn.fpt.campusstay.dto.setting.TermSummary;
import vn.fpt.campusstay.service.inventory.Inventory;
import vn.fpt.campusstay.exception.ApiException;
import vn.fpt.campusstay.config.TimeConfig;

/** Reads and writes the desk screens share. */
@Component
class DeskStore {

    // ---------------------------------------------------------------- internal rows

    record Alloc(long id, long termId, long studentId, long bedId, String status, Instant checkedInAt,
            List<String> handOverItems, Instant residentAt, Instant codeReleasedAt, Instant utilityFrom) {
    }

    /** An Allocation with its Bed and, for check-out, its check-out record. */
    record Placed(Alloc alloc, Inventory.BedSlot bed, String reason, String outStatus, Instant completedAt) {
    }

    record OutRecord(String status, BigDecimal electricity, BigDecimal water, Long damage, Long held,
            Long share, Long unpaid, String period, Long settled) {
    }

    static final String DEFAULT_REASON = "TERM_END";

    private final JdbcClient jdbc;
    private final TermCatalog terms;
    private final Inventory inventory;
    private final Clock clock;

    DeskStore(JdbcClient jdbc, TermCatalog terms, Inventory inventory, Clock clock) {
        this.jdbc = jdbc;
        this.terms = terms;
        this.inventory = inventory;
        this.clock = clock;
    }

    /** Residents' Allocations and the ones ended by check-out, with their check-out record. */
    List<Placed> checkOutRows(Long termId, Set<Long> scope, Long allocationId) {
        String where = allocationId != null ? "a.id = :id" : "a.term_id = :term";
        List<Object[]> raw = jdbc.sql("""
                SELECT a.*, c.reason AS out_reason, c.status AS out_status, c.completed_at AS out_completed
                FROM asg_allocation a LEFT JOIN asg_check_out c ON c.allocation_id = a.id
                WHERE %s AND ((a.status = 'ACTIVE' AND a.resident_at IS NOT NULL)
                              OR (a.status = 'ENDED' AND a.end_reason = 'CHECK_OUT'))
                """.formatted(where))
                .params(allocationId != null ? Map.of("id", allocationId) : Map.of("term", termId))
                .query((rs, i) -> new Object[] { alloc(rs, i), rs.getString("out_reason"), rs.getString("out_status"),
                        instant(rs, "out_completed") })
                .list();
        Map<Long, Inventory.BedSlot> beds = beds(raw.stream().map(r -> (Alloc) r[0]).toList());
        List<Placed> result = new ArrayList<>();
        for (Object[] r : raw) {
            Alloc a = (Alloc) r[0];
            Inventory.BedSlot bed = beds.get(a.bedId());
            if (bed != null && (scope == null || scope.contains(bed.buildingId()))) {
                result.add(new Placed(a, bed, (String) r[1], (String) r[2], (Instant) r[3]));
            }
        }
        return result;
    }

    Optional<OutRecord> outRecord(long allocationId) {
        return jdbc.sql("SELECT * FROM asg_check_out WHERE allocation_id = :id").param("id", allocationId)
                .query((rs, i) -> new OutRecord(rs.getString("status"), rs.getBigDecimal("electricity"),
                        rs.getBigDecimal("water"), rs.getObject("damage_charge", Long.class),
                        rs.getObject("deposit_held", Long.class), rs.getObject("utility_share", Long.class),
                        rs.getObject("unpaid_utility", Long.class), rs.getString("share_period"),
                        rs.getObject("settled_amount", Long.class)))
                .optional();
    }

    // ---------------------------------------------------------------- helpers

    /** The Beds of the Allocations, each with its Room's class in the Allocation's Term. */
    Map<Long, Inventory.BedSlot> beds(List<Alloc> allocations) {
        Map<Long, Inventory.BedSlot> result = new HashMap<>();
        allocations.stream().collect(Collectors.groupingBy(Alloc::termId))
                .forEach((term, list) -> result.putAll(inventory.beds(term, list.stream().map(Alloc::bedId).toList())));
        return result;
    }

    TermSummary term(Long termId) {
        if (termId != null) {
            return terms.findPublished(termId).orElseThrow(() -> ApiException.notFound("This Term does not exist."));
        }
        return terms.publishedTerms().stream().filter(TermSummary::current).findFirst()
                .or(terms::openForRegistration)
                .orElseThrow(() -> ApiException.notFound("No Term is published yet."));
    }

    LocalDate today() {
        return LocalDate.ofInstant(Instant.now(clock), TimeConfig.CAMPUS_ZONE);
    }

    /** Lower case without Vietnamese diacritics, so "nguyen van" finds "Nguyễn Văn". */
    static String fold(String s) {
        if (s == null) {
            return "";
        }
        return Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "").replace('đ', 'd').replace('Đ', 'D')
                .toLowerCase(Locale.ROOT);
    }

    static Alloc alloc(ResultSet rs, int i) throws SQLException {
        Array items = rs.getArray("hand_over_items");
        List<String> list = items == null ? List.of() : Arrays.asList((String[]) items.getArray());
        return new Alloc(rs.getLong("id"), rs.getLong("term_id"), rs.getLong("student_id"), rs.getLong("bed_id"),
                rs.getString("status"), instant(rs, "checked_in_at"), List.copyOf(list.stream().filter(Objects::nonNull)
                        .toList()), instant(rs, "resident_at"), instant(rs, "code_released_at"),
                instant(rs, "utility_from"));
    }

    static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }
}
