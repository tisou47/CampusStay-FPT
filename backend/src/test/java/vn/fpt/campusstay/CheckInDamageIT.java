package vn.fpt.campusstay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Damage charged to the people who lived with an item (spec 2026-12-06 R7, R8, Maintenance charges): TC-ASG-780….
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(PostgresTestcontainer.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CheckInDamageIT {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    ApplicationContext context;

    @Autowired
    PlatformTransactionManager transactions;

    SelfCheckOutFlow flow;

    @BeforeEach
    void setUp() {
        flow = new SelfCheckOutFlow(mvc, jdbc);
    }

    private long sharedItem(String room) {
        return jdbc.sql("""
                SELECT i.id FROM inv_furniture_item i JOIN inv_room r ON r.id = i.room_id
                WHERE r.code = :room AND i.bed_id IS NULL AND i.status <> 'DISPOSED' ORDER BY i.id LIMIT 1
                """).param("room", room).query(Long.class).single();
    }

    /**
     * TC-ASG-780: shared damage found at a check-out is split among everyone who held a Bed in the Room that Term,
     * including a roommate who checked out earlier: they get their share as a DAMAGE Invoice.
     */
    @Test
    void sharedDamageReachesAnEarlierLeaver() throws Exception {
        String early = flow.resident(1, "A-101", "A");
        String late = flow.resident(2, "A-101", "B");
        flow.submit(early, 1000, 40).andExpect(status().isOk());
        long earlyAllocation = flow.allocationOf(1);
        long lateAllocation = flow.allocationOf(2);
        long item = sharedItem("A-101");
        jdbc.sql("""
                INSERT INTO asg_furniture_report (allocation_id, furniture_item_id, condition, note, updated_at)
                VALUES (:a, :i, 'DAMAGED', 'Broken', now())
                """).param("a", lateAllocation).param("i", item).update();

        flow.submit(late, 1010, 41).andExpect(status().isOk());

        assertThat(jdbc.sql("""
                SELECT coalesce(d.shared_with, 1) FROM asg_check_out_damage d JOIN asg_check_out c ON c.id = d.check_out_id
                WHERE c.allocation_id = :a AND d.furniture_item_id = :i
                """).param("a", lateAllocation).param("i", item).query(Integer.class).single()).isEqualTo(2);
        assertThat(jdbc.sql("""
                SELECT count(*) FROM bil_invoice WHERE allocation_id = :a AND type = 'DAMAGE'
                  AND reference = :ref
                """).param("a", earlyAllocation).param("ref", "SHARED-" + lateAllocation + "-" + item + "-" + earlyAllocation)
                .query(Long.class).single()).isOne();
    }
    // ---------------------------------------------------------------- review fixes (ASG-internal: reflection)

    private Object call(String bean, String method, Object... args) throws Exception {
        Object target = org.springframework.test.util.AopTestUtils.getTargetObject(context.getBean(bean));
        for (java.lang.reflect.Method m : target.getClass().getDeclaredMethods()) {
            if (m.getName().equals(method) && m.getParameterCount() == args.length) {
                m.setAccessible(true);
                Object[] result = new Object[1];
                new TransactionTemplate(transactions).executeWithoutResult(t -> {
                    try {
                        result[0] = m.invoke(target, args);
                    } catch (ReflectiveOperationException e) {
                        throw new IllegalStateException(e.getCause() != null ? e.getCause() : e);
                    }
                });
                return result[0];
            }
        }
        throw new NoSuchMethodException(method + "/" + args.length);
    }

    private long room(String code) {
        return jdbc.sql("SELECT id FROM inv_room WHERE code = :c").param("c", code).query(Long.class).single();
    }

    private long studentOf(long allocation) {
        return jdbc.sql("SELECT student_id FROM asg_allocation WHERE id = :a").param("a", allocation)
                .query(Long.class).single();
    }

    private void residentSince(long allocation, int days) {
        jdbc.sql("UPDATE asg_allocation SET resident_at = now() - make_interval(days => :d) WHERE id = :a")
                .param("d", days).param("a", allocation).update();
    }

    private long itemInvoices(long allocation) {
        return jdbc.sql("SELECT count(*) FROM bil_invoice WHERE allocation_id = :a AND reference LIKE 'ITEM-%'")
                .param("a", allocation).query(Long.class).single();
    }

    /**
     * TC-ASG-783: a resident whose own check-in report found the item Damaged is not charged for it when a later
     * report of the same Room is verified: they found the damage, they did not make it (review C1).
     */
    @Test
    void whoReportedTheDamageIsNotChargedForIt() throws Exception {
        flow.resident(3, "A-102", "A");
        flow.resident(4, "A-102", "B");
        long first = flow.allocationOf(3);
        long second = flow.allocationOf(4);
        residentSince(first, 10);
        residentSince(second, 5);
        long item = sharedItem("A-102");
        long report = jdbc.sql("""
                INSERT INTO asg_handover (allocation_id, room_id, status, opened_at, due_at)
                VALUES (:a, :r, 'SUBMITTED', now() - interval '9 days', now() + interval '1 day') RETURNING id
                """).param("a", first).param("r", room("A-102")).query(Long.class).single();
        jdbc.sql("INSERT INTO asg_handover_item (handover_id, furniture_item_id, condition) VALUES (:h, :i, 'DAMAGED')")
                .param("h", report).param("i", item).update();

        Object charged = call("itemDamageCharges", "charge", room("A-102"), item, "GOOD",
                java.time.Instant.now().minus(java.time.Duration.ofDays(20)), "DAMAGED", java.time.Instant.now(),
                studentOf(second), "CHECK_IN", 999_001L, "Damage found at check-in");

        assertThat(charged).isEqualTo(0L);
        assertThat(itemInvoices(first)).isZero();
    }

    /**
     * TC-ASG-784: damage a verified check-in report already charged during the stay is not charged again at the
     * leaver's check-out (review C2).
     */
    @Test
    void checkInChargeIsNotChargedAgainAtCheckOut() throws Exception {
        flow.resident(5, "A-103", "A");
        long leaver = flow.allocationOf(5);
        residentSince(leaver, 10);
        long item = sharedItem("A-103");
        jdbc.sql("UPDATE inv_furniture_item SET condition = 'DAMAGED' WHERE id = :i").param("i", item).update();
        jdbc.sql("""
                INSERT INTO asg_item_charge (furniture_item_id, baseline_at, condition, source, source_id, amount)
                VALUES (:i, now() - interval '20 days', 'DAMAGED', 'CHECK_IN', 999002, 100000)
                """).param("i", item).update();
        record Target(long term, long bed, java.sql.Timestamp at) {
        }
        Target t = jdbc.sql("SELECT term_id, bed_id, resident_at FROM asg_allocation WHERE id = :a").param("a", leaver)
                .query((rs, i) -> new Target(rs.getLong(1), rs.getLong(2), rs.getTimestamp(3))).single();
        try {
            java.util.List<?> lines = (java.util.List<?>) call("checkOutCharges", "lines", leaver, t.term(),
                    room("A-103"), t.bed(), t.at().toInstant(), java.util.Map.of(item, "DAMAGED"));
            Object line = lines.stream().filter(l -> item == (long) read(l, "itemId")).findFirst().orElseThrow();
            assertThat(read(line, "percent")).isEqualTo(0);
        } finally {
            jdbc.sql("UPDATE inv_furniture_item SET condition = 'GOOD' WHERE id = :i").param("i", item).update();
        }
    }

    private static Object read(Object record, String component) {
        try {
            java.lang.reflect.Method m = record.getClass().getDeclaredMethod(component);
            m.setAccessible(true);
            return m.invoke(record);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** TC-ASG-785: a resolved repair is the item's newest record, Good (spec R7; review I1). */
    @Test
    void aRepairResetsTheRecordToGood() throws Exception {
        long item = sharedItem("A-104");
        jdbc.sql("""
                INSERT INTO inv_furniture_event (item_id, kind, from_value, to_value, reason, by_user, at)
                VALUES (:i, 'REPAIR', 'MR-TEST', 'Resolved', 'Fixed', (SELECT min(id) FROM auth_user), now())
                """).param("i", item).update();
        java.util.Map<?, ?> records = (java.util.Map<?, ?>) call("handoverCore", "baselines", room("A-104"), -1L);
        assertThat(read(records.get(item), "source")).isEqualTo("REPAIR");
        assertThat(read(records.get(item), "condition")).isEqualTo("GOOD");
    }

    /**
     * TC-ASG-786: a repair of student damage charges who lived there when it was reported, not a resident who moved
     * in after the report (review I2).
     */
    @Test
    void repairChargesOnlyWhoLivedThereWhenReported() throws Exception {
        flow.resident(6, "A-105", "A");
        flow.resident(7, "A-105", "B");
        long earlier = flow.allocationOf(6);
        long later = flow.allocationOf(7);
        residentSince(earlier, 10);
        residentSince(later, 1);
        long item = sharedItem("A-105");
        long record = jdbc.sql("""
                INSERT INTO asg_handover (allocation_id, room_id, status, source, opened_at, due_at, finalized_at)
                VALUES (:a, :r, 'FINAL', 'STUDENT', now() - interval '9 days', now() - interval '8 days',
                        now() - interval '8 days') RETURNING id
                """).param("a", earlier).param("r", room("A-105")).query(Long.class).single();
        jdbc.sql("INSERT INTO asg_handover_item (handover_id, furniture_item_id, condition) VALUES (:h, :i, 'GOOD')")
                .param("h", record).param("i", item).update();

        call("jdbcFurnitureCharges", "chargeRepair", item, room("A-105"), "MR-T786", 999_003L,
                java.time.Instant.now().minus(java.time.Duration.ofDays(3)));

        assertThat(itemInvoices(earlier)).isOne();
        assertThat(itemInvoices(later)).isZero();
    }
}
