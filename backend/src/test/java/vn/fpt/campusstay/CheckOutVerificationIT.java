package vn.fpt.campusstay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.fpt.campusstay.TestAuth.bearer;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** Staff flag and verify check-out reports (spec 2026-12-06 R5, R6): TC-ASG-763…, TC-BIL-641…. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(PostgresTestcontainer.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CheckOutVerificationIT {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    SelfCheckOutFlow flow;

    @BeforeEach
    void setUp() {
        flow = new SelfCheckOutFlow(mvc, jdbc);
    }

    private ResultActions flag(String staff, long allocation, String note) throws Exception {
        return mvc.perform(post("/check-outs/" + allocation + "/flag").header(HttpHeaders.AUTHORIZATION, staff)
                .contentType(MediaType.APPLICATION_JSON).content("{\"note\":\"%s\"}".formatted(note)));
    }

    /** TC-ASG-763: Staff flag a completed self check-out; the student sees the flag; once only, in scope. */
    @Test
    void staffFlagAReport() throws Exception {
        String auth = flow.resident(1, "A-101");
        long allocation = flow.allocationOf(1);
        String staff = bearer(mvc, TestAuth.STAFF_A);

        flag(staff, allocation, "Meter photo unreadable").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NOT_CHECKED_OUT"));
        flow.submit(auth, 1100, 45).andExpect(status().isOk());
        flag(bearer(mvc, TestAuth.STAFF_B2), allocation, "Other Block").andExpect(status().is4xxClientError());
        flag(staff, allocation, "Meter photo unreadable").andExpect(status().isNoContent());
        flag(staff, allocation, "Again").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALREADY_FLAGGED"));

        mvc.perform(get("/students/me/check-out").header(HttpHeaders.AUTHORIZATION, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.flag.note").value("Meter photo unreadable"))
                .andExpect(jsonPath("$.flag.flaggedAt").exists())
                .andExpect(jsonPath("$.flag.verifiedAt").doesNotExist());
    }

    /** TC-BIL-641: the refund of a flagged report waits for the verification, past the usual release day. */
    @Test
    void flaggedRefundWaitsForTheVerification() throws Exception {
        String auth = flow.resident(2, "A-102");
        flow.depositPaid(2, "INV-COV-641");
        flow.submit(auth, 1000, 40).andExpect(status().isOk());
        long allocation = flow.allocationOf(2);
        flag(bearer(mvc, TestAuth.STAFF_A), allocation, "Check the desk").andExpect(status().isNoContent());
        long refund = flow.checkOutRefund(allocation);
        try {
            jdbc.sql("UPDATE cfg_term SET check_in_start = CURRENT_DATE - 2, check_in_end = CURRENT_DATE - 1 WHERE code = :c")
                    .param("c", RenewalFlow.NEXT_CODE).update();
            flow.approve(refund).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("REFUND_ON_HOLD"));
        } finally {
            jdbc.sql("UPDATE cfg_term SET check_in_start = DATE '2031-05-07', check_in_end = DATE '2031-05-10' WHERE code = :c")
                    .param("c", RenewalFlow.NEXT_CODE).update();
        }
    }

    private ResultActions verify(long allocation, String body) throws Exception {
        return mvc.perform(post("/check-outs/" + allocation + "/verification")
                .header(HttpHeaders.AUTHORIZATION, bearer(mvc, TestAuth.STAFF_A))
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private long sharedItem(String room) {
        return jdbc.sql("""
                SELECT i.id FROM inv_furniture_item i JOIN inv_room r ON r.id = i.room_id
                WHERE r.code = :room AND i.bed_id IS NULL AND i.status <> 'DISPOSED' ORDER BY i.id LIMIT 1
                """).param("room", room).query(Long.class).single();
    }

    private long column(long allocation, String column) {
        return jdbc.sql("SELECT " + column + " FROM asg_check_out WHERE allocation_id = :a").param("a", allocation)
                .query(Long.class).single();
    }

    /**
     * TC-ASG-764: Staff's verification of a flagged report (a higher reading, a damaged item) comes off the pending
     * refund; once only, flagged first, within the limit.
     */
    @Test
    void verificationCorrectsThePendingRefund() throws Exception {
        String auth = flow.resident(3, "A-103");
        flow.depositPaid(3, "INV-COV-764");
        flow.submit(auth, 1000, 40).andExpect(status().isOk()); // nothing used, nothing damaged
        long allocation = flow.allocationOf(3);
        long refund = flow.checkOutRefund(allocation);
        verify(allocation, "{\"electricity\":1100}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NOT_FLAGGED"));
        flag(bearer(mvc, TestAuth.STAFF_A), allocation, "Meter photo shows more").andExpect(status().isNoContent());

        verify(allocation, "{\"electricity\":1100,\"water\":40,\"items\":[{\"itemId\":\"%d\",\"condition\":\"Damaged\"}]}"
                .formatted(sharedItem("A-103")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.flag.verifiedAt").exists());

        long share = column(allocation, "utility_share");
        long damage = column(allocation, "damage_charge");
        assertThat(share).isPositive();
        assertThat(damage).isPositive();
        assertThat(jdbc.sql("SELECT amount FROM bil_refund WHERE id = :r").param("r", refund).query(Long.class).single())
                .isEqualTo(Math.max(0, 600_000 - share - damage));
        verify(allocation, "{\"electricity\":1200}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALREADY_VERIFIED"));
    }

    /** TC-ASG-765: past checkout.verify_limit_days after the flag the student's report stands. */
    @Test
    void verificationLimit() throws Exception {
        String auth = flow.resident(4, "A-104");
        flow.submit(auth, 1000, 40).andExpect(status().isOk());
        long allocation = flow.allocationOf(4);
        flag(bearer(mvc, TestAuth.STAFF_A), allocation, "Check").andExpect(status().isNoContent());
        jdbc.sql("UPDATE asg_check_out SET flagged_at = now() - interval '40 days' WHERE allocation_id = :a")
                .param("a", allocation).update();

        verify(allocation, "{\"electricity\":1100}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERIFY_LIMIT_PASSED"));
    }

    /**
     * TC-BIL-642: with the refund already paid, more owed is a DAMAGE Invoice "Check-out correction"; less owed is an
     * OTHER refund of the difference.
     */
    @Test
    void correctionAfterThePaidRefund() throws Exception {
        String more = flow.resident(5, "A-105");
        String less = flow.resident(6, "A-106");
        flow.depositPaid(5, "INV-COV-642A");
        flow.depositPaid(6, "INV-COV-642B");
        flow.submit(more, 1100, 45).andExpect(status().isOk());
        flow.submit(less, 1100, 45).andExpect(status().isOk());
        long a5 = flow.allocationOf(5);
        long a6 = flow.allocationOf(6);
        jdbc.sql("UPDATE bil_refund SET status = 'PAID' WHERE source_type = 'CHECK_OUT' AND source_id IN (:a)")
                .param("a", java.util.List.of(a5, a6)).update();
        long share6 = column(a6, "utility_share");
        String staff = bearer(mvc, TestAuth.STAFF_A);
        flag(staff, a5, "Reading too low").andExpect(status().isNoContent());
        flag(staff, a6, "Reading too high").andExpect(status().isNoContent());
        long share5 = column(a5, "utility_share");

        verify(a5, "{\"electricity\":1300,\"water\":45}").andExpect(status().isOk());
        verify(a6, "{\"electricity\":1000,\"water\":40}").andExpect(status().isOk());

        assertThat(jdbc.sql("""
                SELECT amount FROM bil_invoice WHERE allocation_id = :a AND type = 'DAMAGE' AND title LIKE 'Check-out correction%'
                """).param("a", a5).query(Long.class).single()).isEqualTo(column(a5, "utility_share") - share5).isPositive();
        assertThat(jdbc.sql("SELECT amount FROM bil_refund WHERE source_type = 'OTHER' AND source_id = :a")
                .param("a", a6).query(Long.class).single()).isEqualTo(share6).isPositive();
    }

    private void reports(int n, long item, String condition) {
        jdbc.sql("INSERT INTO asg_furniture_report (allocation_id, furniture_item_id, condition) VALUES (:a, :i, :c)")
                .param("a", flow.allocationOf(n)).param("i", item).param("c", condition).update();
    }

    /**
     * TC-ASG-766: the turnover list shows a Room everyone left whose two reports differ on a shared item, side by
     * side; a Room whose resident stays is not listed.
     */
    @Test
    void turnoverListsTheRoomsToVisit() throws Exception {
        long item = sharedItem("A-107");
        String first = flow.resident(7, "A-107", "A");
        String second = flow.resident(8, "A-107", "B");
        flow.resident(9, "A-108");
        reports(8, item, "DAMAGED");
        flow.submit(first, 1000, 40).andExpect(status().isOk());
        flow.submit(second, 1000, 40).andExpect(status().isOk());

        mvc.perform(get("/check-outs/turnover").param("block", "A").header(HttpHeaders.AUTHORIZATION,
                bearer(mvc, TestAuth.STAFF_A)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.room == 'A-107')].reasons[*]")
                        .value(org.hamcrest.Matchers.containsInAnyOrder("Everyone left", "Reports differ")))
                .andExpect(jsonPath("$.items[?(@.room == 'A-107')].reports[*].items['furniture-%d']".formatted(item))
                        .value(org.hamcrest.Matchers.containsInAnyOrder("Good", "Damaged")))
                .andExpect(jsonPath("$.items[?(@.room == 'A-108')]").isEmpty());
    }

    /**
     * TC-ASG-767: Staff's record of the Room (the item is Good) corrects the report it contradicts (Damaged: the charge
     * comes back on the refund) and leaves the matching one alone.
     */
    @Test
    void roomRecordCorrectsTheContradictedReport() throws Exception {
        long item = sharedItem("A-109");
        String first = flow.resident(10, "A-109", "A");
        String second = flow.resident(11, "A-109", "B");
        flow.depositPaid(11, "INV-COV-767");
        reports(11, item, "DAMAGED");
        flow.submit(first, 1000, 40).andExpect(status().isOk());
        flow.submit(second, 1000, 40).andExpect(status().isOk());
        long good = flow.allocationOf(10);
        long damaged = flow.allocationOf(11);
        long damageBefore = column(damaged, "damage_charge");
        long refundBefore = jdbc.sql("SELECT amount FROM bil_refund WHERE id = :r")
                .param("r", flow.checkOutRefund(damaged)).query(Long.class).single();

        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/check-outs/turnover/A-109")
                .param("block", "A").header(HttpHeaders.AUTHORIZATION, bearer(mvc, TestAuth.STAFF_A))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"items\":[{\"itemId\":\"%d\",\"condition\":\"Good\"}]}".formatted(item)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.corrected").value(1));

        assertThat(damageBefore).isPositive();
        assertThat(jdbc.sql("SELECT verified_at IS NOT NULL FROM asg_check_out WHERE allocation_id = :a")
                .param("a", damaged).query(Boolean.class).single()).isTrue();
        assertThat(jdbc.sql("SELECT verified_at IS NULL FROM asg_check_out WHERE allocation_id = :a")
                .param("a", good).query(Boolean.class).single()).isTrue();
        assertThat(column(damaged, "damage_charge")).isZero();
        assertThat(jdbc.sql("SELECT amount FROM bil_refund WHERE id = :r").param("r", flow.checkOutRefund(damaged))
                .query(Long.class).single()).isEqualTo(Math.min(600_000, refundBefore + damageBefore));
    }

    private ResultActions recordRoom(String room, String block, String body) throws Exception {
        var req = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/check-outs/turnover/" + room)
                .header(HttpHeaders.AUTHORIZATION, bearer(mvc, block == null ? TestAuth.MANAGER_A : TestAuth.STAFF_A))
                .contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(block == null ? req : req.param("block", block));
    }

    /** TC-ASG-768: with no single Block chosen the turnover list and the Room record ask for one (not a 500). */
    @Test
    void turnoverNeedsOneBlock() throws Exception {
        mvc.perform(get("/check-outs/turnover").header(HttpHeaders.AUTHORIZATION, bearer(mvc, TestAuth.MANAGER_A)))
                .andExpect(status().isBadRequest());
        recordRoom("A-101", null, "{\"items\":[]}").andExpect(status().isBadRequest());
    }

    /** TC-ASG-769: past a report's release day (refund payable) Staff's Room record leaves it as it stands (R5). */
    @Test
    void roomRecordAfterTheReleaseDayChangesNothing() throws Exception {
        long item = sharedItem("A-110");
        String first = flow.resident(12, "A-110", "A");
        String second = flow.resident(13, "A-110", "B");
        reports(13, item, "DAMAGED");
        flow.submit(first, 1000, 40).andExpect(status().isOk());
        flow.submit(second, 1000, 40).andExpect(status().isOk());
        long damaged = flow.allocationOf(13);
        long damageBefore = column(damaged, "damage_charge");
        try {
            jdbc.sql("UPDATE cfg_term SET check_in_start = CURRENT_DATE - 2, check_in_end = CURRENT_DATE - 1 WHERE code = :c")
                    .param("c", RenewalFlow.NEXT_CODE).update();
            recordRoom("A-110", "A", "{\"items\":[{\"itemId\":\"%d\",\"condition\":\"Good\"}]}".formatted(item))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.corrected").value(0));
        } finally {
            jdbc.sql("UPDATE cfg_term SET check_in_start = DATE '2031-05-07', check_in_end = DATE '2031-05-10' WHERE code = :c")
                    .param("c", RenewalFlow.NEXT_CODE).update();
        }
        assertThat(column(damaged, "damage_charge")).isEqualTo(damageBefore);
    }

    /** TC-ASG-770: a Room record item without a condition is refused (400), not a server error. */
    @Test
    void roomRecordNeedsConditions() throws Exception {
        recordRoom("A-111", "A", "{\"items\":[{\"itemId\":\"1\",\"condition\":\"\"}]}")
                .andExpect(status().isBadRequest());
    }

    /**
     * TC-ASG-779: a flagged check-out without a meter reading (an older desk check-out) is verified for its furniture
     * only; readings for it are refused (409), never a server error.
     */
    @Test
    void verificationWithoutAReadingCorrectsFurnitureOnly() throws Exception {
        String auth = flow.resident(14, "A-301");
        flow.submit(auth, 1000, 40).andExpect(status().isOk());
        long allocation = flow.allocationOf(14);
        jdbc.sql("DELETE FROM bil_meter_cut WHERE allocation_id = :a AND reason = 'CHECK_OUT'").param("a", allocation)
                .update();
        flag(bearer(mvc, TestAuth.STAFF_A), allocation, "Old desk check-out").andExpect(status().isNoContent());

        verify(allocation, "{\"electricity\":1100}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NO_CHECK_OUT_READING"));
        verify(allocation, "{}").andExpect(status().isOk()).andExpect(jsonPath("$.flag.verifiedAt").exists());
    }
}
