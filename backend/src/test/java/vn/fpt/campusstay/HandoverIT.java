package vn.fpt.campusstay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.fpt.campusstay.TestAuth.MANAGER_A;
import static vn.fpt.campusstay.TestAuth.STAFF_A;
import static vn.fpt.campusstay.TestAuth.bearer;

import java.util.List;

import com.jayway.jsonpath.JsonPath;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.AfterEach;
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

import vn.fpt.campusstay.service.assignment.DoorCodeRelease;
import vn.fpt.campusstay.service.assignment.HandoverJobService;
import vn.fpt.campusstay.service.billing.FinanceService;

/**
 * The check-in inventory (room handover): the four conditions, the door code at the start, the comparison with the
 * Room's record kept from the student, Staff's review and visit, the deadline, and the furniture charges at
 * check-out (TC-ASG-053…059, 062).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(PostgresTestcontainer.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class HandoverIT {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    HandoverJobService jobs;


    @Autowired
    FinanceService finance;

    @Autowired
    DoorCodeRelease release;

    StayFlow stay;

    @BeforeEach
    void setUp() {
        long fall = jdbc.sql("SELECT id FROM cfg_term WHERE code = 'FA26'").query(Long.class).single();
        stay = new StayFlow(mvc, jdbc, null, fall);
        jdbc.sql("UPDATE cfg_parameter SET value = 'true' WHERE key = 'handover.required'").update();
    }

    /** The students of this class are reused between tests: their rows and the Rooms' codes go after each test. */
    @AfterEach
    void tearDown() {
        jdbc.sql("UPDATE cfg_parameter SET value = 'false' WHERE key = 'handover.required'").update();
        String mine = """
                (SELECT a.id FROM asg_allocation a JOIN auth_user u ON u.id = a.student_id
                 WHERE u.email IN ('se190029@student.campusstay.test', 'se190037@student.campusstay.test',
                                   'se190038@student.campusstay.test', 'se190039@student.campusstay.test'))
                """;
        jdbc.sql("DELETE FROM asg_handover WHERE allocation_id IN " + mine).update();
        jdbc.sql("DELETE FROM asg_damage_claim WHERE allocation_id IN " + mine).update();
        jdbc.sql("DELETE FROM asg_check_out_damage WHERE check_out_id IN (SELECT id FROM asg_check_out WHERE allocation_id IN "
                + mine + ")").update();
        jdbc.sql("DELETE FROM asg_check_out WHERE allocation_id IN " + mine).update();
        jdbc.sql("DELETE FROM asg_late_check_in WHERE allocation_id IN " + mine).update();
        jdbc.sql("DELETE FROM bil_meter_cut WHERE room_id IN (SELECT id FROM inv_room WHERE code BETWEEN 'A-201' AND 'A-207')")
                .update();
        jdbc.sql("UPDATE asg_allocation SET stay_id = NULL WHERE id IN " + mine).update();
        jdbc.sql("DELETE FROM asg_allocation WHERE id IN " + mine).update();
        jdbc.sql("""
                DELETE FROM asg_stay WHERE student_id IN (SELECT id FROM auth_user WHERE email IN
                    ('se190029@student.campusstay.test', 'se190037@student.campusstay.test',
                     'se190038@student.campusstay.test', 'se190039@student.campusstay.test'))
                """).update();
        jdbc.sql("DELETE FROM inv_door_code WHERE room_id IN (SELECT id FROM inv_room WHERE code BETWEEN 'A-201' AND 'A-207')")
                .update();
        jdbc.sql("DELETE FROM inv_furniture_item WHERE asset_code = 'DESK-TEST-A206A'").update();
    }

    /** A paid new resident of the Room (not living there yet) whose late arrival is approved until after today. */
    private long newcomer(int n, String room, String bed) {
        stay.livesIn(n, room, bed, false);
        long allocation = jdbc.sql("""
                SELECT a.id FROM asg_allocation a JOIN auth_user u ON u.id = a.student_id
                WHERE u.email = :e AND a.status = 'ACTIVE' AND a.term_id = :t
                """).param("e", StayFlow.student(n)).param("t", stay.termId()).query(Long.class).single();
        jdbc.sql("""
                INSERT INTO asg_late_check_in (allocation_id, reason, requested_for, window_closed_at, status, deadline,
                                               created_at)
                VALUES (:a, 'Arriving late', current_date, now() - interval '30 days', 'APPROVED', current_date + 2, now())
                """).param("a", allocation).update();
        return allocation;
    }

    private void doorCode(String room) {
        jdbc.sql("""
                INSERT INTO inv_door_code (room_id, code_cipher, status, source, proposed_by, proposed_at, confirmed_by,
                                           confirmed_at)
                SELECT r.id, 'test', 'ACTIVE', 'RANDOM', u.id, now(), u.id, now()
                FROM inv_room r, auth_user u WHERE r.code = :room AND u.email = :staff
                """).param("room", room).param("staff", STAFF_A).update();
    }

    private void meterCut(String room, int electricity, int water) {
        jdbc.sql("""
                INSERT INTO bil_meter_cut (room_id, cut_date, electricity, water, reason)
                SELECT id, current_date - 1, :e, :w, 'TURNOVER' FROM inv_room WHERE code = :room
                """).param("room", room).param("e", electricity).param("w", water).update();
    }

    private ResultActions send(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request,
            String auth, String body) throws Exception {
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, auth).contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private String json(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString();
    }

    /** Every item answered with the condition, and the meters. */
    private String answers(String view, String condition, int electricity, int water) {
        List<String> items = JsonPath.read(view, "$.items[*].itemId");
        String list = String.join(",", items.stream()
                .map(id -> "{\"itemId\":\"" + id + "\",\"condition\":\"" + condition + "\"}").toList());
        return "{\"items\":[" + list + "],\"electricity\":" + electricity + ",\"water\":" + water + "}";
    }

    /** Sets an Admin parameter and returns its previous value (put back with the same method). */
    private String setParameter(String key, String value) {
        String before = jdbc.sql("SELECT value FROM cfg_parameter WHERE key = :k").param("k", key)
                .query(String.class).single();
        jdbc.sql("UPDATE cfg_parameter SET value = :v WHERE key = :k").param("v", value).param("k", key).update();
        return before;
    }

    /**
     * TC-CFG-500: the student's inventory view says how many hours the inventory may take
     * ({@code handover.submit_hours}) before and after it is started, so the Ready dialog does not hard-code 48
     * (WEB-STU-27).
     */
    @Test
    void viewCarriesTheSubmitHours() throws Exception {
        newcomer(29, "A-201", "A");
        doorCode("A-201");
        String student = bearer(mvc, StayFlow.student(29));
        String before = setParameter("handover.submit_hours", "36");
        try {
            mvc.perform(get("/students/me/handover").header(HttpHeaders.AUTHORIZATION, student))
                    .andExpect(jsonPath("$.status").value("Ready")).andExpect(jsonPath("$.submitHours").value(36));
            send(post("/students/me/handover/start"), student, "").andExpect(status().isOk());
            mvc.perform(get("/students/me/handover").header(HttpHeaders.AUTHORIZATION, student))
                    .andExpect(jsonPath("$.status").value("Draft")).andExpect(jsonPath("$.submitHours").value(36));
        } finally {
            setParameter("handover.submit_hours", before);
        }
    }

    /**
     * TC-CFG-501: the inventory reminders follow {@code handover.remind_hours} (first) and
     * {@code handover.remind_last_hours} (last) instead of a fixed 24 and 4 hours (BE-ASG-17).
     */
    @Test
    void remindersFollowTheParameters() throws Exception {
        long allocation = newcomer(37, "A-202", "A");
        doorCode("A-202");
        send(post("/students/me/handover/start"), bearer(mvc, StayFlow.student(37)), "").andExpect(status().isOk());
        jdbc.sql("UPDATE asg_handover SET due_at = now() + interval '40 hours' WHERE allocation_id = :a")
                .param("a", allocation).update();
        String first = setParameter("handover.remind_hours", "48");
        String last = setParameter("handover.remind_last_hours", "4");
        try {
            assertThat(jobs.remind()).isEqualTo(1);
            assertThat(jobs.remind()).isZero();
            setParameter("handover.remind_last_hours", "45");
            assertThat(jobs.remind()).isEqualTo(1);
            assertThat(jdbc.sql("SELECT reminders_sent FROM asg_handover WHERE allocation_id = :a")
                    .param("a", allocation).query(Integer.class).single()).isEqualTo(2);
        } finally {
            setParameter("handover.remind_hours", first);
            setParameter("handover.remind_last_hours", last);
        }
    }

    /**
     * TC-CFG-502: the roommates' shares of shared furniture damage are due {@code checkout.damage_due_days} after the
     * check-out, not a fixed 7 days (BE-ASG-17).
     */
    @Test
    void sharedDamageDueDaysFollowTheParameter() throws Exception {
        stay.livesIn(42, "A-209", "A", true);
        stay.livesIn(43, "A-209", "B", true);
        long leaver = jdbc.sql("""
                SELECT a.id FROM asg_allocation a JOIN auth_user u ON u.id = a.student_id
                WHERE u.email = :e AND a.status = 'ACTIVE' AND a.term_id = :t
                """).param("e", StayFlow.student(42)).param("t", stay.termId()).query(Long.class).single();
        String item = jdbc.sql("""
                SELECT 'furniture-' || i.id FROM inv_furniture_item i JOIN inv_room r ON r.id = i.room_id
                JOIN inv_furniture_type t ON t.id = i.furniture_type_id
                WHERE r.code = 'A-209' AND i.bed_id IS NULL AND t.unit_price > 0 ORDER BY i.id LIMIT 1
                """).query(String.class).single();
        String staff = bearer(mvc, STAFF_A);
        String before = setParameter("checkout.damage_due_days", "10");
        try {
            send(put("/check-outs/" + leaver + "/furniture"), staff,
                    "{\"items\":[{\"itemId\":\"" + item + "\",\"condition\":\"Damaged\"}],\"studentPresent\":false}")
                    .andExpect(status().isOk());
            send(post("/check-out/" + leaver), staff,
                    "{\"electricity\":10,\"water\":1,\"conditionGood\":false,\"draft\":false}")
                    .andExpect(status().isOk());
            assertThat(jdbc.sql("""
                    SELECT due_at BETWEEN now() + interval '9 days 23 hours' AND now() + interval '10 days 1 hour'
                    FROM bil_invoice WHERE reference LIKE :r
                    """).param("r", "SHARED-" + leaver + "-%").query(Boolean.class).list()).containsExactly(true);
        } finally {
            setParameter("checkout.damage_due_days", before);
        }
    }

    /**
     * TC-ASG-053: without the Room's door code the start is refused and the condition says why; once the code is set
     * the student starts the inventory, receives the code and is a resident, but Utility does not count yet.
     */
    @Test
    void startsOnlyWhenTheFourConditionsHold() throws Exception {
        long allocation = newcomer(37, "A-203", "A");
        String student = bearer(mvc, StayFlow.student(37));

        mvc.perform(get("/students/me/handover").header(HttpHeaders.AUTHORIZATION, student)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("Waiting"))
                .andExpect(jsonPath("$.checks[?(@.key == 'doorCode')].passed").value(hasItem(false)));
        send(post("/students/me/handover/start"), student, "").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CHECK_IN_NOT_READY"));

        doorCode("A-203");
        mvc.perform(get("/students/me/handover").header(HttpHeaders.AUTHORIZATION, student))
                .andExpect(jsonPath("$.status").value("Ready"));
        send(post("/students/me/handover/start"), student, "").andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(Matchers.startsWith("HO-")));

        record Row(boolean released, boolean resident, boolean counted) {
        }
        Row row = jdbc.sql("""
                SELECT code_released_at IS NOT NULL AS released, resident_at IS NOT NULL AS resident,
                       utility_from IS NOT NULL AS counted
                FROM asg_allocation WHERE id = :id
                """).param("id", allocation)
                .query((rs, i) -> new Row(rs.getBoolean(1), rs.getBoolean(2), rs.getBoolean(3))).single();
        assertThat(row.released()).isTrue();
        assertThat(row.resident()).isTrue();
        assertThat(row.counted()).isFalse();
        send(post("/students/me/handover/start"), student, "").andExpect(status().isConflict());
    }

    /**
     * TC-ASG-077: on the check-in day a paid new resident receives the door code without a start step (user decision
     * 25/11/2026): the release opens their check-in inventory (report 1) and tells them; the start is no longer
     * needed, and Utility waits for the inventory as before.
     */
    @Test
    void checkInDayReleasesTheCodeAndOpensTheInventory() throws Exception {
        long allocation = newcomer(38, "A-204", "A");
        String student = bearer(mvc, StayFlow.student(38));
        doorCode("A-204");
        assertThat(release.releaseDue()).isGreaterThanOrEqualTo(1);

        record Row(boolean released, boolean counted, String handover) {
        }
        Row row = jdbc.sql("""
                SELECT a.code_released_at IS NOT NULL, a.utility_from IS NOT NULL,
                       (SELECT h.status FROM asg_handover h WHERE h.allocation_id = a.id AND h.status <> 'CANCELLED')
                FROM asg_allocation a WHERE a.id = :id
                """).param("id", allocation)
                .query((rs, i) -> new Row(rs.getBoolean(1), rs.getBoolean(2), rs.getString(3))).single();
        assertThat(row.released()).isTrue();
        assertThat(row.counted()).isFalse();
        assertThat(row.handover()).isEqualTo("DRAFT");
        mvc.perform(get("/students/me/handover").header(HttpHeaders.AUTHORIZATION, student)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("Draft"));
        send(post("/students/me/handover/start"), student, "").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVENTORY_STARTED"));
        // Staff find it by student code or Room.
        String desk = bearer(mvc, STAFF_A);
        mvc.perform(get("/handovers?status=All&q=SE190038").header(HttpHeaders.AUTHORIZATION, desk))
                .andExpect(jsonPath("$.total").value(1));
        mvc.perform(get("/handovers?status=All&q=a-204").header(HttpHeaders.AUTHORIZATION, desk))
                .andExpect(jsonPath("$.items[*].room").value(org.hamcrest.Matchers.everyItem(org.hamcrest.Matchers.is("A-204"))));
        assertThat(jdbc.sql("""
                SELECT count(*) FROM ntf_notification n JOIN auth_user u ON u.id = n.user_id
                WHERE u.email = :e AND n.event_key = 'CHECK_IN_AVAILABLE'
                """).param("e", StayFlow.student(38)).query(Long.class).single()).isEqualTo(1);
    }

    /**
     * TC-ASG-060: while the check-in inventory is on, the desk does not check in a new resident who has not filed it;
     * once the inventory is final the student is checked in by it.
     */
    @Test
    void deskWaitsForTheCheckInInventory() throws Exception {
        newcomer(29, "A-203", "A");
        String staff = bearer(mvc, STAFF_A);
        String body = "{\"studentCode\":\"se190029\",\"items\":[]}";
        send(post("/check-in"), staff, body).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CHECK_IN_BLOCKED"))
                .andExpect(jsonPath("$.message").value(Matchers.containsString("Check-in inventory")));

        doorCode("A-203");
        meterCut("A-203", 300, 30);
        String student = bearer(mvc, StayFlow.student(29));
        send(post("/students/me/handover/start"), student, "").andExpect(status().isOk());
        send(post("/check-in"), staff, body).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CHECK_IN_BLOCKED"));
        String view = json(mvc.perform(get("/students/me/handover").header(HttpHeaders.AUTHORIZATION, student)));
        send(post("/students/me/handover/submit"), student, answers(view, "Good", 300, 30))
                .andExpect(jsonPath("$.status").value("Final"));
        send(post("/check-in"), staff, body).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALREADY_CHECKED_IN"));
    }

    /**
     * TC-ASG-054: the student's view never carries the Room's record nor the comparison, and the Staff endpoints are
     * closed to students.
     */
    @Test
    void studentNeverSeesTheRoomsRecord() throws Exception {
        newcomer(38, "A-204", "A");
        doorCode("A-204");
        meterCut("A-204", 100, 10);
        String student = bearer(mvc, StayFlow.student(38));
        String id = JsonPath.read(json(send(post("/students/me/handover/start"), student, "")), "$.id");

        mvc.perform(get("/students/me/handover").header(HttpHeaders.AUTHORIZATION, student)).andExpect(status().isOk())
                .andExpect(content().string(not(Matchers.containsString("baseline"))))
                .andExpect(content().string(not(Matchers.containsString("comparison"))));
        mvc.perform(get("/handovers/" + id).header(HttpHeaders.AUTHORIZATION, student))
                .andExpect(status().isForbidden());
        mvc.perform(get("/handovers").header(HttpHeaders.AUTHORIZATION, student)).andExpect(status().isForbidden());
    }

    /**
     * TC-ASG-055: an inventory that matches the Room's record is final at once: Utility counts from the student's
     * reading and the desk check-in is recorded.
     */
    @Test
    void matchingInventoryIsFinalAtOnce() throws Exception {
        long allocation = newcomer(39, "A-202", "A");
        doorCode("A-202");
        meterCut("A-202", 200, 20);
        String student = bearer(mvc, StayFlow.student(39));
        send(post("/students/me/handover/start"), student, "").andExpect(status().isOk());
        String view = json(mvc.perform(get("/students/me/handover").header(HttpHeaders.AUTHORIZATION, student)));

        send(post("/students/me/handover/submit"), student, answers(view, "Good", 201, 20))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("Final"))
                .andExpect(jsonPath("$.source").value("As you filed it"));

        assertThat(jdbc.sql("""
                SELECT utility_from IS NOT NULL AND checked_in_at IS NOT NULL FROM asg_allocation WHERE id = :id
                """).param("id", allocation).query(Boolean.class).single()).isTrue();
        assertThat(jdbc.sql("""
                SELECT count(*) FROM bil_meter_cut WHERE allocation_id = :id AND reason = 'CHECK_IN'
                """).param("id", allocation).query(Long.class).single()).isEqualTo(1);
    }

    /**
     * TC-ASG-063: Report 1 (Staff's inspection before arrival) is what the student's meters are compared with, even when
     * Billing's latest reading is lower: a reading below it is not refused (user decision 01/12/2026), it is submitted as
     * a Major difference that Staff check in the Room.
     */
    @Test
    void readingsAreBoundedByReportOne() throws Exception {
        newcomer(29, "A-205", "A");
        doorCode("A-205");
        meterCut("A-205", 100, 10);
        String student = bearer(mvc, StayFlow.student(29));
        String id = JsonPath.read(json(send(post("/students/me/handover/start"), student, "")), "$.id");
        // Report 1: Staff read 1703 kWh and 45 m³ before the student arrived.
        jdbc.sql("UPDATE asg_handover SET baseline_electricity = 1703, baseline_water = 45 WHERE id = :id")
                .param("id", Long.parseLong(id.replace("HO-", ""))).update();
        String view = json(mvc.perform(get("/students/me/handover").header(HttpHeaders.AUTHORIZATION, student)));

        send(post("/students/me/handover/submit"), student, answers(view, "Good", 1450, 45))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("Submitted"));
        assertThat(jdbc.sql("SELECT comparison FROM asg_handover WHERE id = :id")
                .param("id", Long.parseLong(id.replace("HO-", ""))).query(String.class).single()).isEqualTo("MAJOR");
    }

    /**
     * TC-ASG-706 (user decision 03/12/2026): report 2 alone opens no Maintenance Request. A student files an item
     * Damaged and the inventory is final as filed: the item is recorded as there before the student, but no request
     * names it (only report 3, checked in the Room with the student, opens one).
     */
    @Test
    void reportTwoAloneOpensNoRequest() throws Exception {
        newcomer(38, "A-206", "A");
        doorCode("A-206");
        meterCut("A-206", 500, 50);
        String student = bearer(mvc, StayFlow.student(38));
        String id = JsonPath.read(json(send(post("/students/me/handover/start"), student, "")), "$.id");
        String view = json(mvc.perform(get("/students/me/handover").header(HttpHeaders.AUTHORIZATION, student)));
        List<String> items = JsonPath.read(view, "$.items[*].itemId");
        String damaged = items.getFirst();
        String list = String.join(",", items.stream().map(item -> "{\"itemId\":\"" + item + "\",\"condition\":\""
                + (item.equals(damaged) ? "Damaged" : "Good") + "\",\"note\":\"Cracked\"}").toList());
        send(post("/students/me/handover/submit"), student, "{\"items\":[" + list + "],\"electricity\":500,\"water\":50}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("Final"))
                .andExpect(jsonPath("$.source").value("As you filed it"));
        long itemId = Long.parseLong(damaged.replaceAll("[^0-9]", ""));
        assertThat(jdbc.sql("SELECT status FROM asg_handover WHERE id = :id")
                .param("id", Long.parseLong(id.replace("HO-", ""))).query(String.class).single()).isEqualTo("FINAL");
        assertThat(jdbc.sql("SELECT count(*) FROM mnt_request WHERE furniture_item_id = :item")
                .param("item", itemId).query(Long.class).single()).isZero();
    }

    /**
     * TC-ASG-707 (user decision 03/12/2026): an item the inventory found Missing is replaced by Staff with a spare of
     * its type from the Block store: the spare moves into the Room at once, the item goes to the store, it gets a
     * Maintenance Request, and the inventory shows which spare replaced it. An item is not replaced twice.
     */
    @Test
    void missingItemIsReplacedFromTheStore() throws Exception {
        newcomer(38, "A-206", "A");
        doorCode("A-206");
        meterCut("A-206", 500, 50);
        String student = bearer(mvc, StayFlow.student(38));
        String id = JsonPath.read(json(send(post("/students/me/handover/start"), student, "")), "$.id");
        String view = json(mvc.perform(get("/students/me/handover").header(HttpHeaders.AUTHORIZATION, student)));
        List<String> items = JsonPath.read(view, "$.items[*].itemId");
        String missing = items.getFirst();
        String list = String.join(",", items.stream().map(item -> "{\"itemId\":\"" + item + "\",\"condition\":\""
                + (item.equals(missing) ? "Missing" : "Good") + "\",\"note\":\"Not in the Room\"}").toList());
        send(post("/students/me/handover/submit"), student, "{\"items\":[" + list + "],\"electricity\":500,\"water\":50}")
                .andExpect(status().isOk());
        long itemId = Long.parseLong(missing.replaceAll("[^0-9]", ""));
        long roomId = jdbc.sql("SELECT id FROM inv_room WHERE code = 'A-206'").query(Long.class).single();
        jdbc.sql("""
                INSERT INTO inv_furniture_item (asset_code, furniture_type_id, status, store_building_id)
                SELECT 'TC707-ASTORE-1', i.furniture_type_id, 'IN_STORE', r.building_id
                FROM inv_furniture_item i JOIN inv_room r ON r.id = i.room_id WHERE i.id = :item
                """).param("item", itemId).update();
        long spareId = jdbc.sql("SELECT id FROM inv_furniture_item WHERE asset_code = 'TC707-ASTORE-1'")
                .query(Long.class).single();

        String staff = bearer(mvc, STAFF_A);
        String base = "/handovers/" + id + "/items/";
        mvc.perform(get(base + missing + "/spares").header(HttpHeaders.AUTHORIZATION, staff))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].assetCode", hasItem("TC707-ASTORE-1")));
        send(post(base + missing + "/replace"), staff, "{\"spareId\":\"" + spareId + "\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.itemId == '%s')].replacedBy".formatted(missing),
                        hasItem("TC707-ASTORE-1")))
                .andExpect(jsonPath("$.items[?(@.itemId == '%s')].assetCode".formatted(missing)).isNotEmpty());
        send(post(base + missing + "/replace"), staff, "{\"spareId\":\"" + spareId + "\"}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ALREADY_REPLACED"));

        assertThat(jdbc.sql("SELECT room_id FROM inv_furniture_item WHERE id = :id").param("id", spareId)
                .query(Long.class).single()).isEqualTo(roomId);
        assertThat(jdbc.sql("SELECT room_id IS NULL AND store_building_id IS NOT NULL FROM inv_furniture_item"
                + " WHERE id = :id").param("id", itemId).query(Boolean.class).single()).isTrue();
        assertThat(jdbc.sql("""
                SELECT description FROM mnt_request WHERE furniture_item_id = :item AND status NOT IN ('RESOLVED', 'CLOSED')
                """).param("item", itemId).query(String.class).single())
                .contains("Replaced by TC707-ASTORE-1 from the Block A store");
        // The Staff member who replaced it takes the request at once (no request left "Unassigned").
        assertThat(jdbc.sql("""
                SELECT status || ':' || (assignee_id IS NOT NULL) FROM mnt_request
                WHERE furniture_item_id = :item AND status NOT IN ('RESOLVED', 'CLOSED')
                """).param("item", itemId).query(String.class).single()).isEqualTo("ASSIGNED:true");
    }

    /**
     * TC-ASG-061: with the student in the Room, Staff sign the Final report there: the inventory is final at once
     * (no agreement on the app), the student is checked in, and check-out compares with that Final report.
     */
    @Test
    void finalReportSignedInTheRoom() throws Exception {
        long allocation = newcomer(38, "A-206", "A");
        doorCode("A-206");
        meterCut("A-206", 500, 50);
        String student = bearer(mvc, StayFlow.student(38));
        String id = JsonPath.read(json(send(post("/students/me/handover/start"), student, "")), "$.id");
        String view = json(mvc.perform(get("/students/me/handover").header(HttpHeaders.AUTHORIZATION, student)));
        send(post("/students/me/handover/submit"), student, answers(view, "Good", 600, 50))
                .andExpect(jsonPath("$.status").value("Submitted"));

        String staff = bearer(mvc, STAFF_A);
        String detail = json(mvc.perform(get("/handovers/" + id).header(HttpHeaders.AUTHORIZATION, staff)));
        String slot = JsonPath.read(detail, "$.visitWindow.suggestions[0]");
        send(post("/handovers/" + id + "/visit"), staff, "{\"visitAt\":\"" + slot + "\"}").andExpect(status().isOk());
        send(put("/handovers/" + id + "/verification"), staff,
                "{\"electricity\":501,\"water\":50,\"finalizeOnSite\":true}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.row.status").value("Final"))
                .andExpect(jsonPath("$.source").value("Checked in the Room"))
                .andExpect(jsonPath("$.electricity.verified").value(501.0));

        mvc.perform(get("/students/me/handover").header(HttpHeaders.AUTHORIZATION, student))
                .andExpect(jsonPath("$.status").value("Final")).andExpect(jsonPath("$.toAgree").value(false));
        send(post("/students/me/handover/agree"), student, "{}").andExpect(status().isConflict());
        assertThat(jdbc.sql("SELECT checked_in_at IS NOT NULL FROM asg_allocation WHERE id = :id")
                .param("id", allocation).query(Boolean.class).single()).isTrue();
        mvc.perform(get("/check-outs/" + allocation + "/furniture").header(HttpHeaders.AUTHORIZATION, staff))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.checkInReport.id").value(id))
                .andExpect(jsonPath("$.checkInReport.source").value("Checked in the Room"));
        // The check-out desk's detail carries the Final report (it failed with a 500 on its item query).
        mvc.perform(get("/check-out/" + allocation).header(HttpHeaders.AUTHORIZATION, staff))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.handoverReport.id").value(id))
                .andExpect(jsonPath("$.handoverReport.electricity").value(501.0))
                .andExpect(jsonPath("$.handoverReport.items").isNotEmpty());
    }

    /**
     * TC-ASG-056: a meter far above the Room's record is a major difference: Staff ask for a visit, record what they
     * find and send it; the student agrees with a comment and the inventory is final (no dispute state).
     */
    @Test
    void majorDifferenceIsCheckedInTheRoom() throws Exception {
        newcomer(29, "A-201", "A");
        doorCode("A-201");
        meterCut("A-201", 300, 30);
        String student = bearer(mvc, StayFlow.student(29));
        String id = JsonPath.read(json(send(post("/students/me/handover/start"), student, "")), "$.id");
        String view = json(mvc.perform(get("/students/me/handover").header(HttpHeaders.AUTHORIZATION, student)));
        send(post("/students/me/handover/submit"), student, answers(view, "Good", 360, 30))
                .andExpect(jsonPath("$.status").value("Submitted"));

        String staff = bearer(mvc, STAFF_A);
        String detail = json(mvc.perform(get("/handovers/" + id).header(HttpHeaders.AUTHORIZATION, staff))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.row.comparison").value("Major difference"))
                .andExpect(jsonPath("$.electricity.baseline").value(300.0))
                .andExpect(jsonPath("$.visitWindow.fromHour").value(8))
                .andExpect(jsonPath("$.visitWindow.toHour").value(17)));
        // A major difference is never confirmed from the desk, even with a reason: Staff check the Room.
        send(post("/handovers/" + id + "/confirm"), staff, "{\"reason\":\"Looks fine\"}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MAJOR_NEEDS_VISIT"));
        send(post("/handovers/" + id + "/visit"), staff, "{}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.fields.visitAt").isString());
        send(post("/handovers/" + id + "/visit"), staff, "{\"visitAt\":\"2020-01-01T03:00:00Z\"}")
                .andExpect(status().isBadRequest());
        String slot = JsonPath.read(detail, "$.visitWindow.suggestions[0]");
        send(post("/handovers/" + id + "/visit"), staff, "{\"visitAt\":\"" + slot + "\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.row.status").value("Verifying"))
                // Nothing is shown for Staff before they record what they find in the Room.
                .andExpect(jsonPath("$.electricity.verified").value((Object) null))
                .andExpect(jsonPath("$.items[0].verified").value((Object) null));
        send(put("/handovers/" + id + "/verification"), staff, "{\"electricity\":301,\"water\":30,\"send\":true}")
                .andExpect(status().isOk());

        mvc.perform(get("/students/me/handover").header(HttpHeaders.AUTHORIZATION, student))
                .andExpect(jsonPath("$.toAgree").value(true)).andExpect(jsonPath("$.staffElectricity").value(301.0));
        send(post("/students/me/handover/agree"), student, "{\"comment\":\"The meter showed 360 this morning.\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("Final"))
                .andExpect(jsonPath("$.source").value("Checked with Staff"));
    }

    /**
     * TC-ASG-057: a draft past its deadline becomes final with the Room's record; Utility counts from the code's
     * release, or from the approved late arrival day when that is later (this newcomer arrives late: owner decision
     * 25/11/2026).
     */
    @Test
    void deadlineClosesTheInventory() throws Exception {
        long allocation = newcomer(37, "A-205", "B");
        doorCode("A-205");
        String student = bearer(mvc, StayFlow.student(37));
        send(post("/students/me/handover/start"), student, "").andExpect(status().isOk());
        jdbc.sql("UPDATE asg_handover SET due_at = now() - interval '1 minute' WHERE allocation_id = :a")
                .param("a", allocation).update();

        assertThat(jobs.closeDue()).isEqualTo(1);
        mvc.perform(get("/students/me/handover").header(HttpHeaders.AUTHORIZATION, student))
                .andExpect(jsonPath("$.status").value("Final")).andExpect(jsonPath("$.source").value("Deadline passed"))
                .andExpect(jsonPath("$.lateAllowed").value(true));
        assertThat(jdbc.sql("""
                SELECT utility_from = (current_date + 2)::timestamp AT TIME ZONE 'Asia/Ho_Chi_Minh'
                FROM asg_allocation WHERE id = :id
                """).param("id", allocation).query(Boolean.class).single()).isTrue();
        send(post("/students/me/handover/late"), student, "{\"note\":\"The fan was already broken.\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.lateAllowed").value(false));
    }

    /**
     * A draft whose record reads below a later reading of the Room (a roommate filed a higher meter) still closes by
     * the deadline, without a reading of its own; the refused reading used to roll back every inventory of the run.
     */
    @Test
    void deadlineClosesTheInventoryBelowALaterReading() throws Exception {
        long allocation = newcomer(37, "A-205", "B");
        doorCode("A-205");
        String student = bearer(mvc, StayFlow.student(37));
        send(post("/students/me/handover/start"), student, "").andExpect(status().isOk());
        jdbc.sql("""
                UPDATE asg_handover SET due_at = now() - interval '1 minute', baseline_electricity = 100,
                       baseline_water = 10
                WHERE allocation_id = :a
                """).param("a", allocation).update();
        meterCut("A-205", 5000, 500);

        assertThat(jobs.closeDue()).isEqualTo(1);
        assertThat(jdbc.sql("SELECT status FROM asg_handover WHERE allocation_id = :a").param("a", allocation)
                .query(String.class).single()).isEqualTo("FINAL");
        assertThat(jdbc.sql("""
                SELECT count(*) FROM bil_meter_cut WHERE allocation_id = :a AND reason = 'CHECK_IN'
                """).param("a", allocation).query(Long.class).single()).isZero();
    }

    /**
     * TC-ASG-058: at check-out a personal item Good at check-in and Damaged now costs its price × the share the
     * Mostly damaged level loses (50 %); the check-out waits for the student's agreement on the app.
     */
    @Test
    void personalItemIsChargedByCondition() throws Exception {
        long allocation = newcomer(38, "A-206", "A");
        // Checked in (a check-out needs it since the check-out guard): resident with the code, at the desk.
        jdbc.sql("""
                UPDATE asg_allocation SET resident_at = now(), code_released_at = now(), checked_in_at = now()
                WHERE id = :id
                """).param("id", allocation).update();
        jdbc.sql("""
                INSERT INTO inv_furniture_item (asset_code, furniture_type_id, status, room_id, bed_id)
                SELECT 'DESK-TEST-A206A', t.id, 'IN_USE', r.id, b.id
                FROM inv_furniture_type t, inv_room r JOIN inv_bed b ON b.room_id = r.id AND b.label = 'A'
                WHERE t.code = 'DESK' AND r.code = 'A-206'
                """).update();
        long price = jdbc.sql("""
                SELECT unit_price FROM inv_furniture_type WHERE code = 'DESK'
                """).query(Long.class).single();
        String staff = bearer(mvc, STAFF_A);
        String itemId = jdbc.sql("SELECT 'furniture-' || id FROM inv_furniture_item WHERE asset_code = 'DESK-TEST-A206A'")
                .query(String.class).single();

        send(put("/check-outs/" + allocation + "/furniture"), staff,
                "{\"items\":[{\"itemId\":\"" + itemId + "\",\"condition\":\"Damaged\"}],\"studentPresent\":true}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(price / 2));
        send(post("/check-out/" + allocation), staff,
                "{\"electricity\":10,\"water\":1,\"conditionGood\":false,\"keyReturned\":true,\"draft\":false}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STUDENT_NOT_AGREED"));

        String student = bearer(mvc, StayFlow.student(38));
        send(post("/students/me/check-out/agree"), student, "").andExpect(status().isOk())
                .andExpect(jsonPath("$.agreedAt").isNotEmpty()).andExpect(jsonPath("$.total").value(price / 2));
    }

    /**
     * TC-ASG-077: a student who does not agree with the charges says which items and why; they cannot agree until the
     * Staff member checks again and answers (a reason is required on both sides); then they agree.
     */
    @Test
    void aStudentDisputesTheChargesAndStaffAnswer() throws Exception {
        long allocation = newcomer(38, "A-209", "A");
        jdbc.sql("""
                UPDATE asg_allocation SET resident_at = now(), code_released_at = now(), checked_in_at = now()
                WHERE id = :id
                """).param("id", allocation).update();
        jdbc.sql("""
                INSERT INTO inv_furniture_item (asset_code, furniture_type_id, status, room_id, bed_id)
                SELECT 'DESK-TEST-A209A', t.id, 'IN_USE', r.id, b.id
                FROM inv_furniture_type t, inv_room r JOIN inv_bed b ON b.room_id = r.id AND b.label = 'A'
                WHERE t.code = 'DESK' AND r.code = 'A-209'
                """).update();
        String itemId = jdbc.sql("SELECT 'furniture-' || id FROM inv_furniture_item WHERE asset_code = 'DESK-TEST-A209A'")
                .query(String.class).single();
        String staff = bearer(mvc, STAFF_A);
        String student = bearer(mvc, StayFlow.student(38));
        send(put("/check-outs/" + allocation + "/furniture"), staff,
                "{\"items\":[{\"itemId\":\"" + itemId + "\",\"condition\":\"Damaged\"}],\"studentPresent\":true}")
                .andExpect(status().isOk());

        send(post("/students/me/check-out/dispute"), student, "{\"itemIds\":[\"" + itemId + "\"],\"reason\":\" \"}")
                .andExpect(status().isBadRequest());
        send(post("/students/me/check-out/dispute"), student,
                "{\"itemIds\":[\"" + itemId + "\"],\"reason\":\"The desk was scratched at check-in.\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.dispute.status").value("Open"))
                .andExpect(jsonPath("$.dispute.itemIds[0]").value(itemId));
        send(post("/students/me/check-out/agree"), student, "").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DISPUTE_OPEN"));
        mvc.perform(get("/check-outs/" + allocation + "/furniture").header(HttpHeaders.AUTHORIZATION, staff))
                .andExpect(status().isOk()).andExpect(jsonPath("$.dispute.reason").value("The desk was scratched at check-in."));

        // Staff check again: the desk was only worn; they record it and answer.
        send(put("/check-outs/" + allocation + "/furniture"), staff,
                "{\"items\":[{\"itemId\":\"" + itemId + "\",\"condition\":\"Worn\"}],\"studentPresent\":true}")
                .andExpect(status().isOk());
        send(post("/check-outs/" + allocation + "/dispute/answer"), staff, "{\"answer\":\"\"}")
                .andExpect(status().isBadRequest());
        send(post("/check-outs/" + allocation + "/dispute/answer"), staff, "{\"answer\":\"Only worn: charged as Worn.\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.dispute.status").value("Answered"));
        send(post("/check-outs/" + allocation + "/dispute/answer"), staff, "{\"answer\":\"Again\"}")
                .andExpect(status().isConflict());
        send(post("/students/me/check-out/agree"), student, "").andExpect(status().isOk())
                .andExpect(jsonPath("$.agreedAt").isNotEmpty());
    }

    /**
     * TC-ASG-059: damage to a shared item is charged only once the student acknowledges it; a declined one is not.
     */
    @Test
    void sharedDamageNeedsTheStudentsAcknowledgement() throws Exception {
        long allocation = newcomer(39, "A-207", "A");
        jdbc.sql("UPDATE asg_allocation SET resident_at = now(), code_released_at = now() WHERE id = :id")
                .param("id", allocation).update();
        List<String> shared = jdbc.sql("""
                SELECT 'furniture-' || i.id FROM inv_furniture_item i JOIN inv_room r ON r.id = i.room_id
                WHERE r.code = 'A-207' AND i.bed_id IS NULL ORDER BY i.id
                """).query(String.class).list();
        assertThat(shared).isNotEmpty();
        String staff = bearer(mvc, STAFF_A);
        String claim = JsonPath.read(json(send(post("/check-outs/" + allocation + "/damage-claims"), staff,
                "{\"itemId\":\"" + shared.getFirst() + "\",\"condition\":\"Damaged\"}").andExpect(status().isOk())),
                "$.id");
        String student = bearer(mvc, StayFlow.student(39));

        String declined = json(send(post("/students/me/damage-claims/" + claim), student, "{\"acknowledge\":false}")
                .andExpect(status().isOk()));
        assertThat((Integer) JsonPath.read(declined, "$.total")).isZero();

        String again = JsonPath.read(json(send(post("/check-outs/" + allocation + "/damage-claims"), staff,
                "{\"itemId\":\"" + shared.getFirst() + "\",\"condition\":\"Damaged\"}")), "$.id");
        send(post("/students/me/damage-claims/" + again), student, "{\"acknowledge\":true}").andExpect(status().isOk())
                .andExpect(jsonPath("$.claims[?(@.id == '" + again + "')].status").value(hasItem("Acknowledged")));
        mvc.perform(get("/check-outs/" + allocation + "/furniture").header(HttpHeaders.AUTHORIZATION, bearer(mvc,
                MANAGER_A))).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(Matchers.greaterThan(0)));
    }

    /**
     * TC-ASG-702 (owner decision 25/11/2026): shared damage the student declined waits for a Manager on the check-out
     * charges; Staff cannot decide it; kept, it is charged as if acknowledged; dropped, nobody pays.
     */
    @Test
    void declinedDamageIsDecidedByAManager() throws Exception {
        long allocation = newcomer(39, "A-207", "A");
        jdbc.sql("UPDATE asg_allocation SET resident_at = now(), code_released_at = now() WHERE id = :id")
                .param("id", allocation).update();
        List<String> shared = jdbc.sql("""
                SELECT 'furniture-' || i.id FROM inv_furniture_item i JOIN inv_room r ON r.id = i.room_id
                WHERE r.code = 'A-207' AND i.bed_id IS NULL ORDER BY i.id
                """).query(String.class).list();
        String staff = bearer(mvc, STAFF_A);
        String manager = bearer(mvc, MANAGER_A);
        String student = bearer(mvc, StayFlow.student(39));
        String kept = JsonPath.read(json(send(post("/check-outs/" + allocation + "/damage-claims"), staff,
                "{\"itemId\":\"" + shared.getFirst() + "\",\"condition\":\"Damaged\"}").andExpect(status().isOk())),
                "$.id");
        String dropped = JsonPath.read(json(send(post("/check-outs/" + allocation + "/damage-claims"), staff,
                "{\"itemId\":\"" + shared.getLast() + "\",\"condition\":\"Missing\"}").andExpect(status().isOk())),
                "$.id");
        send(post("/students/me/damage-claims/" + kept), student, "{\"acknowledge\":false}").andExpect(status().isOk());
        send(post("/students/me/damage-claims/" + dropped), student, "{\"acknowledge\":false}").andExpect(status().isOk());

        mvc.perform(get("/check-out-reviews").header(HttpHeaders.AUTHORIZATION, manager)).andExpect(status().isOk())
                .andExpect(jsonPath("$[*].claimId").value(Matchers.hasItems(kept, dropped)));
        send(post("/check-out-reviews/claims/" + kept), staff, "{\"keep\":true,\"note\":\"Seen in the Room\"}")
                .andExpect(status().isForbidden());
        send(post("/check-out-reviews/claims/" + kept), manager, "{\"keep\":true}").andExpect(status().isBadRequest());

        send(post("/check-out-reviews/claims/" + dropped), manager, "{\"keep\":false,\"note\":\"Worn, not broken\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0));
        send(post("/check-out-reviews/claims/" + kept), manager, "{\"keep\":true,\"note\":\"Seen in the Room\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(Matchers.greaterThan(0)));
        send(post("/check-out-reviews/claims/" + kept), manager, "{\"keep\":false,\"note\":\"again\"}")
                .andExpect(status().isConflict());
        mvc.perform(get("/check-out-reviews").header(HttpHeaders.AUTHORIZATION, manager)).andExpect(status().isOk())
                .andExpect(jsonPath("$[*].claimId").value(Matchers.not(Matchers.hasItems(kept))));
    }

    /**
     * TC-ASG-062: damage Staff record on a shared item at a check-out is split evenly among the Room's residents: the
     * leaver's line carries their share (with the rounding remainder), and when the check-out is completed each
     * roommate gets a DAMAGE Invoice for theirs, which becomes Overdue like any charge when it is not paid in time.
     */
    @Test
    void sharedDamageIsSplitAmongTheResidents() throws Exception {
        List<String> beds = jdbc.sql("""
                SELECT b.label FROM inv_bed b JOIN inv_room r ON r.id = b.room_id WHERE r.code = 'A-208' ORDER BY b.label
                """).query(String.class).list();
        assertThat(beds).hasSizeGreaterThanOrEqualTo(2);
        stay.livesIn(40, "A-208", beds.get(0), true);
        stay.livesIn(41, "A-208", beds.get(1), true);
        long leaver = jdbc.sql("""
                SELECT a.id FROM asg_allocation a JOIN auth_user u ON u.id = a.student_id
                WHERE u.email = :e AND a.status = 'ACTIVE' AND a.term_id = :t
                """).param("e", StayFlow.student(40)).param("t", stay.termId()).query(Long.class).single();
        long roommate = jdbc.sql("""
                SELECT a.id FROM asg_allocation a JOIN auth_user u ON u.id = a.student_id
                WHERE u.email = :e AND a.status = 'ACTIVE' AND a.term_id = :t
                """).param("e", StayFlow.student(41)).param("t", stay.termId()).query(Long.class).single();
        record Shared(String id, long price) {
        }
        Shared item = jdbc.sql("""
                SELECT 'furniture-' || i.id AS id, t.unit_price FROM inv_furniture_item i
                JOIN inv_room r ON r.id = i.room_id JOIN inv_furniture_type t ON t.id = i.furniture_type_id
                WHERE r.code = 'A-208' AND i.bed_id IS NULL AND t.unit_price > 0 ORDER BY i.id LIMIT 1
                """).query((rs, i) -> new Shared(rs.getString("id"), rs.getLong("unit_price"))).single();
        String staff = bearer(mvc, STAFF_A);

        String view = json(send(put("/check-outs/" + leaver + "/furniture"), staff,
                "{\"items\":[{\"itemId\":\"" + item.id() + "\",\"condition\":\"Damaged\"}],\"studentPresent\":false}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.itemId == '" + item.id() + "')].sharedWith").value(hasItem(2))));
        List<Integer> percents = JsonPath.read(view, "$.items[?(@.itemId == '" + item.id() + "')].percent");
        List<Number> fulls = JsonPath.read(view, "$.items[?(@.itemId == '" + item.id() + "')].fullAmount");
        long full = item.price() * percents.getFirst() / 100;
        assertThat(full).isPositive();
        assertThat(fulls.getFirst().longValue()).isEqualTo(full);
        assertThat(((Number) JsonPath.read(view, "$.total")).longValue()).isEqualTo(full - full / 2);
        send(post("/check-out/" + leaver), staff,
                "{\"electricity\":10,\"water\":1,\"conditionGood\":false,\"draft\":false}")
                .andExpect(status().isOk());

        String reference = "SHARED-" + leaver + "-" + item.id().substring("furniture-".length()) + "-" + roommate;
        record Issued(String type, long amount, String status) {
        }
        Issued invoice = jdbc.sql("SELECT type, amount, status FROM bil_invoice WHERE reference = :r")
                .param("r", reference).query((rs, i) -> new Issued(rs.getString("type"), rs.getLong("amount"),
                        rs.getString("status"))).single();
        assertThat(invoice).isEqualTo(new Issued("DAMAGE", full / 2, "UNPAID"));
        mvc.perform(get("/notifications").header(HttpHeaders.AUTHORIZATION, bearer(mvc, StayFlow.student(41))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isNotEmpty());

        jdbc.sql("UPDATE bil_invoice SET due_at = now() - interval '1 day' WHERE reference = :r").param("r", reference)
                .update();
        finance.markOverdue();
        assertThat(jdbc.sql("SELECT status FROM bil_invoice WHERE reference = :r").param("r", reference)
                .query(String.class).single()).isEqualTo("OVERDUE");
    }

    /**
     * TC-ASG-700 (owner decision 25/11/2026): once check-in is open, a paid newcomer receives the door code without
     * starting anything, and the release opens their check-in inventory (report 2) at once.
     */
    @Test
    void paidNewcomerGetsTheCodeWithoutTheInventory() throws Exception {
        long allocation = newcomer(37, "A-207", "B");
        doorCode("A-207");
        release.releaseDue();
        assertThat(jdbc.sql("SELECT code_released_at IS NOT NULL AND resident_at IS NOT NULL AND handover_needed "
                + "FROM asg_allocation WHERE id = :id").param("id", allocation).query(Boolean.class).single()).isTrue();
        assertThat(jdbc.sql("SELECT count(*) FROM asg_handover WHERE allocation_id = :id").param("id", allocation)
                .query(Long.class).single()).isEqualTo(1L);
        mvc.perform(get("/students/me/door-code").header(HttpHeaders.AUTHORIZATION, bearer(mvc, StayFlow.student(37))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("Ready"));
    }

    /**
     * TC-ASG-701 (owner decision 25/11/2026): a resident who never filed the inventory is closed by the deadline with
     * the Room's record: final, check-in recorded, Utility from the code's release.
     */
    @Test
    void neverStartedInventoryIsClosedByTheDeadline() throws Exception {
        long allocation = newcomer(37, "A-207", "B");
        doorCode("A-207");
        release.releaseDue();
        // No late arrival any more and the Term's check-in is over: the deadline has passed.
        jdbc.sql("DELETE FROM asg_late_check_in WHERE allocation_id = :a")
                .param("a", allocation).update();
        jdbc.sql("UPDATE asg_allocation SET code_released_at = now() - interval '3 days', "
                + "resident_at = now() - interval '3 days' WHERE id = :a").param("a", allocation).update();
        // The inventory opened with the code and its deadline, the end of check-in, has passed.
        jdbc.sql("UPDATE asg_handover SET opened_at = now() - interval '3 days', due_at = now() - interval '1 hour' "
                + "WHERE allocation_id = :a").param("a", allocation).update();
        assertThat(jobs.closeDue()).isGreaterThanOrEqualTo(1);
        assertThat(jdbc.sql("""
                SELECT h.status = 'FINAL' AND h.source = 'AUTO' AND a.checked_in_at IS NOT NULL
                       AND a.utility_from = a.code_released_at
                FROM asg_allocation a JOIN asg_handover h ON h.allocation_id = a.id WHERE a.id = :id
                """).param("id", allocation).query(Boolean.class).single()).isTrue();
    }

    /**
     * TC-ASG-095: past the late check-in timeline the student files the furniture only: no meter is asked, stored or
     * shown to them; Utility counts from the first check-in day with report 1's readings, which Staff see.
     */
    @Test
    void overdueLateArrivalTakesTheMetersFromReportOne() throws Exception {
        long allocation = newcomer(44, "A-203", "A");
        jdbc.sql("""
                UPDATE asg_allocation SET allocated_at = (SELECT check_in_start FROM cfg_term WHERE id = :t)
                WHERE id = :a
                """).param("t", stay.termId()).param("a", allocation).update();
        jdbc.sql("UPDATE asg_late_check_in SET deadline = current_date + 400 WHERE allocation_id = :a")
                .param("a", allocation).update();
        doorCode("A-203");
        meterCut("A-203", 300, 30);
        String student = bearer(mvc, StayFlow.student(44));
        String id = JsonPath.read(json(send(post("/students/me/handover/start"), student, "")), "$.id");
        jdbc.sql("UPDATE asg_handover SET baseline_electricity = 300, baseline_water = 30 WHERE id = :id")
                .param("id", Long.parseLong(id.replace("HO-", ""))).update();
        String view = json(mvc.perform(get("/students/me/handover").header(HttpHeaders.AUTHORIZATION, student))
                .andExpect(jsonPath("$.metersRequired").value(false))
                .andExpect(jsonPath("$.electricity").value((Object) null)));

        // Readings sent anyway are ignored.
        send(post("/students/me/handover/submit"), student, answers(view, "Good", 999, 99))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("Final"))
                .andExpect(jsonPath("$.electricity").value((Object) null));
        assertThat(jdbc.sql("SELECT electricity IS NULL AND water IS NULL FROM asg_handover WHERE allocation_id = :a")
                .param("a", allocation).query(Boolean.class).single()).isTrue();
        assertThat(jdbc.sql("""
                SELECT electricity = 300 AND water = 30 FROM bil_meter_cut
                WHERE allocation_id = :a AND reason = 'CHECK_IN'
                """).param("a", allocation).query(Boolean.class).single()).isTrue();
        mvc.perform(get("/handovers/" + id).header(HttpHeaders.AUTHORIZATION, bearer(mvc, STAFF_A)))
                .andExpect(jsonPath("$.metersFromReportOne").value(true))
                .andExpect(jsonPath("$.electricity.baseline").value(300.0));
    }

    /** A request report 1 opened on the item before the inventory opened, assigned to Staff A; returns its code. */
    private String reportOneRequest(String room, long itemId) {
        return jdbc.sql("""
                INSERT INTO mnt_request (code, room_id, building_id, room_code, reporter_id, source, title, description,
                                         category, location, urgency, priority, staff_may_enter, reported_at,
                                         assignee_id, status, furniture_item_id)
                SELECT 'MR-T705-' || :item, r.id, r.building_id, r.code, u.id, 'INSPECTION', 'TC-ASG-705 repair',
                       'Found in the inspection before arrival.', 'FURNITURE', 'ROOM', 'NORMAL', 'MEDIUM', TRUE,
                       now() - interval '2 days', u.id, 'ASSIGNED', :item
                FROM inv_room r, auth_user u WHERE r.code = :room AND u.email = :staff
                RETURNING code
                """).param("room", room).param("item", itemId).param("staff", STAFF_A).query(String.class).single();
    }

    /** The resident flow: Staff plan the visit, work and resolve it; the student confirms the fix (closed). */
    private void repair(String code, String staff, String student) throws Exception {
        String visit = java.time.LocalDate.now(vn.fpt.campusstay.config.TimeConfig.CAMPUS_ZONE).plusDays(1)
                .format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy"));
        send(patch("/maintenance-requests/" + code), staff,
                "{\"status\":\"In progress\",\"visitWindow\":\"%s 09:00 - 10:00\"}".formatted(visit))
                .andExpect(status().isNoContent());
        send(patch("/maintenance-requests/" + code), staff, "{\"status\":\"Resolved\"}")
                .andExpect(status().isNoContent());
        send(post("/maintenance-requests/" + code + "/confirm"), student, "{\"fixed\":true}")
                .andExpect(status().isNoContent());
    }

    private static Object field(String detail, long itemId, String name) {
        List<Object> values = JsonPath.read(detail, "$.items[?(@.itemId == 'furniture-" + itemId + "')]." + name);
        return values.getFirst();
    }

    /**
     * TC-ASG-705 (user decision 02/12/2026): report 1 follows its repairs across the three reports. Report 1 found two
     * items Damaged and opened a request on each. The student lives in the Room from the start, so each repair is planned, resolved and confirmed by them. The first is repaired before the student files: report 1 shows it
     * Good with the request and the time, and the student's Good is no difference. The second is still open when the
     * student files Damaged: report 2 keeps Damaged, the Final keeps that request linked (no second request is
     * opened, nothing new for the repaired item); repaired after the Final, report 1 shows it Good while the Final
     * stays as it was signed.
     */
    @Test
    void reportOneFollowsItsRepairs() throws Exception {
        // A second item in the Room for the test: the store's air conditioner, put back at the end.
        jdbc.sql("""
                UPDATE inv_furniture_item SET room_id = (SELECT id FROM inv_room WHERE code = 'A-207'),
                       store_building_id = NULL, status = 'IN_USE'
                WHERE asset_code = 'AC-ASTORE-1'
                """).update();
        try {
            repairsAcrossTheReports();
        } finally {
            jdbc.sql("""
                    UPDATE inv_furniture_item SET room_id = NULL, status = 'IN_STORE',
                           store_building_id = (SELECT id FROM inv_building WHERE code = 'A')
                    WHERE asset_code = 'AC-ASTORE-1'
                    """).update();
        }
    }

    private void repairsAcrossTheReports() throws Exception {
        newcomer(37, "A-207", "A");
        doorCode("A-207");
        meterCut("A-207", 200, 20);
        String student = bearer(mvc, StayFlow.student(37));
        String id = JsonPath.read(json(send(post("/students/me/handover/start"), student, "")), "$.id");
        long ho = Long.parseLong(id.replace("HO-", ""));
        List<Long> items = jdbc.sql("""
                SELECT furniture_item_id FROM asg_handover_item WHERE handover_id = :h ORDER BY furniture_item_id LIMIT 2
                """).param("h", ho).query(Long.class).list();
        long fixedFirst = items.get(0);
        long fixedLater = items.get(1);
        jdbc.sql("""
                UPDATE asg_handover_item SET baseline_condition = 'DAMAGED', baseline_source = 'INSPECTION'
                WHERE handover_id = :h AND furniture_item_id IN (:items)
                """).param("h", ho).param("items", items).update();
        String first = reportOneRequest("A-207", fixedFirst);
        String later = reportOneRequest("A-207", fixedLater);
        String staff = bearer(mvc, STAFF_A);

        // Repaired before the student files: report 1 shows it Good, repaired by its request.
        repair(first, staff, student);
        String detail = json(mvc.perform(get("/handovers/" + id).header(HttpHeaders.AUTHORIZATION, staff)));
        assertThat(field(detail, fixedFirst, "baseline")).isEqualTo("Damaged");
        assertThat(field(detail, fixedFirst, "recordNow")).isEqualTo("Good");
        assertThat(field(detail, fixedFirst, "recordRequestCode")).isEqualTo(first);
        assertThat(field(detail, fixedFirst, "recordRepairedAt")).isNotNull();
        assertThat(field(detail, fixedLater, "recordNow")).isEqualTo("Damaged");
        assertThat(field(detail, fixedLater, "recordRequestCode")).isEqualTo(later);
        assertThat(field(detail, fixedLater, "recordRequestStatus")).isEqualTo("Assigned");

        // Report 2: Good for the repaired item, Damaged for the open one: both match the record as it stood.
        String view = json(mvc.perform(get("/students/me/handover").header(HttpHeaders.AUTHORIZATION, student)));
        String body = answers(view, "Good", 201, 20).replace(
                "{\"itemId\":\"furniture-" + fixedLater + "\",\"condition\":\"Good\"}",
                "{\"itemId\":\"furniture-" + fixedLater + "\",\"condition\":\"Damaged\"}");
        send(post("/students/me/handover/submit"), student, body)
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("Final"));

        detail = json(mvc.perform(get("/handovers/" + id).header(HttpHeaders.AUTHORIZATION, staff)));
        assertThat(field(detail, fixedFirst, "differs")).isEqualTo(false);
        assertThat(field(detail, fixedFirst, "recordAtFiling")).isEqualTo("Good");
        assertThat(field(detail, fixedFirst, "finalCondition")).isEqualTo("Good");
        assertThat(field(detail, fixedFirst, "maintenanceCode")).isEqualTo(first);
        assertThat(field(detail, fixedLater, "recordAtFiling")).isEqualTo("Damaged");
        assertThat(field(detail, fixedLater, "finalCondition")).isEqualTo("Damaged");
        // The Final keeps report 1's open request linked, and opens no second one.
        assertThat(field(detail, fixedLater, "maintenanceCode")).isEqualTo(later);
        assertThat(jdbc.sql("SELECT count(*) FROM mnt_request WHERE furniture_item_id IN (:items)")
                .param("items", items).query(Long.class).single()).isEqualTo(2);

        // Repaired after the Final: report 1 shows it, the Final stays as it was signed and shows the repair.
        repair(later, staff, student);
        detail = json(mvc.perform(get("/handovers/" + id).header(HttpHeaders.AUTHORIZATION, staff)));
        assertThat(field(detail, fixedLater, "recordNow")).isEqualTo("Good");
        assertThat(field(detail, fixedLater, "recordAtFinal")).isEqualTo("Damaged");
        assertThat(field(detail, fixedLater, "finalCondition")).isEqualTo("Damaged");
        assertThat(field(detail, fixedLater, "maintenanceCode")).isEqualTo(later);
        assertThat(field(detail, fixedLater, "maintenanceCondition")).isEqualTo("Good");
    }
}
