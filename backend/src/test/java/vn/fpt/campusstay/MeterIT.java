package vn.fpt.campusstay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.fpt.campusstay.TestAuth.MANAGER_B;
import static vn.fpt.campusstay.TestAuth.bearer;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import vn.fpt.campusstay.common.file.SheetFile;
import vn.fpt.campusstay.common.file.XlsxFile;
import vn.fpt.campusstay.config.TimeConfig;

/** Monthly meter readings and Utility Invoices (TC-BIL-023…026). */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(PostgresTestcontainer.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class MeterIT {

    private static final String STAFF_A2 = "staff.a2@campusstay.test";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    StayFlow stay;

    @BeforeEach
    void setUp() {
        // These tests close the current month (readings and invoices); the end-of-month rule is BillingRegressionIT's.
        jdbc.sql("UPDATE cfg_parameter SET value = 'true' WHERE key = 'utility.close_before_month_end'").update();
        ApplyFlow flow = new ApplyFlow(mvc, jdbc);
        stay = new StayFlow(mvc, jdbc, flow, flow.openTerm());
    }

    /** Two residents of a Room, and last month's closed reading of that Room (1,000 kWh, 40 m³; it used 100 kWh). */
    private void residentsWithLastMonth(String block, String room, int first, int second) {
        stay.livesIn(first, room, "A", true);
        stay.livesIn(second, room, "B", true);
        LocalDate start = LocalDate.now(TimeConfig.CAMPUS_ZONE).withDayOfMonth(1).minusMonths(1);
        jdbc.sql("""
                INSERT INTO bil_meter_period (building_id, label, period_start, period_end, due_at, closed_at)
                SELECT id, :label, :start, :end, now(), now() FROM inv_building WHERE code = :block
                ON CONFLICT (building_id, period_start) DO NOTHING
                """).param("block", block).param("label", "%02d/%d".formatted(start.getMonthValue(), start.getYear())).param("start", start)
                .param("end", start.withDayOfMonth(start.lengthOfMonth())).update();
        jdbc.sql("""
                INSERT INTO bil_meter_reading (period_id, room_id, electricity_prev, electricity_curr, water_prev,
                                               water_curr, status)
                SELECT p.id, r.id, 900, 1000, 30, 40, 'CONFIRMED'
                FROM bil_meter_period p JOIN inv_building b ON b.id = p.building_id, inv_room r
                WHERE b.code = :block AND p.period_start = :start AND r.code = :room
                ON CONFLICT (period_id, room_id) DO NOTHING
                """).param("block", block).param("start", start).param("room", room).update();
    }

    private String currentPeriod(String auth, String block) throws Exception {
        String json = mvc.perform(get("/meter-periods").param("block", block).header(HttpHeaders.AUTHORIZATION, auth))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(json, "$.items[0].id");
    }

    private ResultActions putReading(String auth, String period, String room, String body) throws Exception {
        return mvc.perform(put("/meter-periods/" + period + "/readings/" + room).header(HttpHeaders.AUTHORIZATION, auth)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions readings(String auth, String period) throws Exception {
        return mvc.perform(get("/meter-periods/" + period + "/readings").param("pageSize", "100")
                .header(HttpHeaders.AUTHORIZATION, auth));
    }

    /** TC-BIL-023: the current month opens on first use; Rooms with residents wait for a reading. */
    @Test
    void periodsAndReadings() throws Exception {
        residentsWithLastMonth("A", "A-101", 1, 2);
        String staff = bearer(mvc, STAFF_A2);
        LocalDate today = LocalDate.now(TimeConfig.CAMPUS_ZONE);
        String label = "%02d/%d".formatted(today.getMonthValue(), today.getYear());

        mvc.perform(get("/meter-periods").param("block", "A").header(HttpHeaders.AUTHORIZATION, staff))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].label").value(label))
                .andExpect(jsonPath("$.items[0].closed").value(false))
                .andExpect(jsonPath("$.items[1].closed").value(true));
        String period = currentPeriod(staff, "A");

        readings(staff, period).andExpect(status().isOk())
                .andExpect(jsonPath("$.period.label").value(label))
                .andExpect(jsonPath("$.items[?(@.room == 'A-101')].status").value(hasItem("Missing")))
                .andExpect(jsonPath("$.items[?(@.room == 'A-101')].residents").value(hasItem(2)))
                .andExpect(jsonPath("$.items[?(@.room == 'A-101')].electricity.previous").value(hasItem(1000.0)));
        mvc.perform(get("/meter-periods/" + period + "/readings").param("status", "Lost")
                .header(HttpHeaders.AUTHORIZATION, staff))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.details.fields.status").exists());

        // Scope: Block B's Staff and students cannot read Block A's meters.
        readings(bearer(mvc, TestAuth.STAFF_B2), period).andExpect(status().isForbidden());
        readings(bearer(mvc, StayFlow.student(1)), period).andExpect(status().isForbidden());
    }

    /** TC-BIL-024: a reading may not go back; an unusual jump waits for a confirmation. */
    @Test
    void readingRules() throws Exception {
        residentsWithLastMonth("A", "A-102", 3, 4);
        String staff = bearer(mvc, STAFF_A2);
        String period = currentPeriod(staff, "A");
        readings(staff, period).andExpect(status().isOk());

        putReading(staff, period, "A-102", "{\"electricity\":950,\"water\":45}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.fields.electricity").exists());
        mvc.perform(post("/meter-periods/" + period + "/readings/A-102/confirm").header(HttpHeaders.AUTHORIZATION, staff))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("READING_MISSING"));

        // 500 kWh against 100 kWh last month: more than three times as much.
        putReading(staff, period, "A-102", "{\"electricity\":1500,\"water\":45}").andExpect(status().isNoContent());
        readings(staff, period).andExpect(jsonPath("$.items[?(@.room == 'A-102')].status").value(hasItem("Check value")));
        mvc.perform(post("/meter-periods/" + period + "/close").header(HttpHeaders.AUTHORIZATION, staff))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("READINGS_TO_CHECK"));

        mvc.perform(post("/meter-periods/" + period + "/readings/A-102/confirm").header(HttpHeaders.AUTHORIZATION, staff))
                .andExpect(status().isNoContent());
        readings(staff, period).andExpect(jsonPath("$.items[?(@.room == 'A-102')].status").value(hasItem("Confirmed")));

        putReading(staff, period, "A-102", "{\"electricity\":1100,\"water\":45}").andExpect(status().isNoContent());
        mvc.perform(get("/meter-periods/" + period + "/readings/A-102").header(HttpHeaders.AUTHORIZATION, staff))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("Entered"))
                .andExpect(jsonPath("$.priceKwh").value(3500))
                .andExpect(jsonPath("$.segments.length()").value(1))
                .andExpect(jsonPath("$.segments[0].electricityCost").value(350_000))
                .andExpect(jsonPath("$.segments[0].waterCost").value(75_000))
                .andExpect(jsonPath("$.shares.length()").value(2))
                .andExpect(jsonPath("$.shares[0].amount").value(213_000));
        putReading(staff, period, "A-999", "{\"electricity\":1,\"water\":1}").andExpect(status().isNotFound());
    }

    /** TC-BIL-025: a CSV import checks every line before it saves any. */
    @Test
    void importCsv() throws Exception {
        residentsWithLastMonth("A", "A-103", 5, 6);
        String staff = bearer(mvc, STAFF_A2);
        String period = currentPeriod(staff, "A");
        readings(staff, period).andExpect(status().isOk());

        MockMultipartFile bad = new MockMultipartFile("file", "readings.csv", "text/csv",
                "room,electricity,water\nA-103,1100,45\nZ-999,1,1\n".getBytes(StandardCharsets.UTF_8));
        mvc.perform(multipart("/meter-periods/" + period + "/import").file(bad).header(HttpHeaders.AUTHORIZATION, staff))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.details.fields.file").exists());
        readings(staff, period).andExpect(jsonPath("$.items[?(@.room == 'A-103')].status").value(hasItem("Missing")));

        MockMultipartFile good = new MockMultipartFile("file", "readings.csv", "text/csv",
                "room,electricity,water\nA-103,1100,45\n".getBytes(StandardCharsets.UTF_8));
        mvc.perform(multipart("/meter-periods/" + period + "/import").file(good).header(HttpHeaders.AUTHORIZATION, staff))
                .andExpect(status().isOk()).andExpect(jsonPath("$.imported").value(1));
        readings(staff, period).andExpect(jsonPath("$.items[?(@.room == 'A-103')].status").value(hasItem("Entered")));
    }

    /**
     * TC-BIL-039: the template lists the period's Rooms with their previous values; filled in Excel with Vietnamese
     * headers it is read back, and Rooms left blank are skipped, not refused.
     */
    @Test
    void templateFilledInExcel() throws Exception {
        residentsWithLastMonth("A", "A-105", 28, 29);
        String staff = bearer(mvc, STAFF_A2);
        String period = currentPeriod(staff, "A");

        byte[] template = mvc.perform(get("/meter-periods/" + period + "/template").header(HttpHeaders.AUTHORIZATION, staff))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        List<List<String>> rows = SheetFile.rows("meter-readings.xlsx", template);
        assertThat(rows.getFirst()).containsExactly("room", "electricity", "water", "previous electricity",
                "previous water");
        assertThat(rows).anySatisfy(r -> assertThat(r).startsWith("A-105", "", "", "1000", "40"));
        mvc.perform(get("/meter-periods/" + period + "/template")
                .header(HttpHeaders.AUTHORIZATION, bearer(mvc, TestAuth.STAFF_B2))).andExpect(status().isForbidden());

        byte[] filled = XlsxFile.of("Readings", List.of(List.of("Phòng", "Điện", "Nước"), List.of("A-105", "1080", "44"),
                List.of("A-101", "", "")));
        mvc.perform(multipart("/meter-periods/" + period + "/import")
                        .file(new MockMultipartFile("file", "readings.xlsx", "application/octet-stream", filled))
                        .header(HttpHeaders.AUTHORIZATION, staff))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.imported").value(1))
                .andExpect(jsonPath("$.skipped").value(1));
        readings(staff, period).andExpect(jsonPath("$.items[?(@.room == 'A-105')].status").value(hasItem("Entered")));
    }

    /** TC-BIL-026: closing the month issues each resident's Utility Invoice with its breakdown; then it is read-only. */
    @Test
    void closeIssuesUtilityInvoices() throws Exception {
        residentsWithLastMonth("B", "B-101", 25, 26);
        String staff = bearer(mvc, MANAGER_B);
        String period = currentPeriod(staff, "B");
        String json = readings(staff, period).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        List<String> rooms = JsonPath.read(json, "$.items[*].room");
        mvc.perform(post("/meter-periods/" + period + "/close").header(HttpHeaders.AUTHORIZATION, staff))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("READINGS_MISSING"));

        long before = jdbc.sql("SELECT count(*) FROM bil_invoice WHERE type = 'UTILITY'").query(Long.class).single();
        for (String room : rooms) {
            putReading(staff, period, room, "{\"electricity\":1100,\"water\":45}").andExpect(status().isNoContent());
        }
        mvc.perform(post("/meter-periods/" + period + "/readings/B-101/confirm").header(HttpHeaders.AUTHORIZATION, staff))
                .andExpect(status().isNoContent());
        String closed = mvc.perform(post("/meter-periods/" + period + "/close").header(HttpHeaders.AUTHORIZATION, staff))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        int issued = JsonPath.read(closed, "$.invoicesIssued");
        assertThat(issued).isGreaterThanOrEqualTo(2);
        assertThat(jdbc.sql("SELECT count(*) FROM bil_invoice WHERE type = 'UTILITY'").query(Long.class).single())
                .isEqualTo(before + issued);

        String student = bearer(mvc, StayFlow.student(25));
        String mine = mvc.perform(get("/students/me/invoices").header(HttpHeaders.AUTHORIZATION, student))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        List<String> utility = JsonPath.read(mine, "$.items[?(@.typeLabel == 'Utility')].id");
        assertThat(utility).hasSize(1);
        mvc.perform(get("/invoices/" + utility.getFirst()).header(HttpHeaders.AUTHORIZATION, student))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.room").value("B-101"))
                .andExpect(jsonPath("$.amount").value(213_000))
                .andExpect(jsonPath("$.breakdown.segments.length()").value(1))
                .andExpect(jsonPath("$.breakdown.segments[0].residents").value(2))
                .andExpect(jsonPath("$.breakdown.priceKwh").value(3500))
                // The month of the Term it bills (R-26).
                .andExpect(jsonPath("$.period.label").isString())
                .andExpect(jsonPath("$.period.from").isString())
                .andExpect(jsonPath("$.period.month").isNumber())
                .andExpect(jsonPath("$.period.months").isNumber())
                .andExpect(jsonPath("$.termName").isString());

        putReading(staff, period, "B-101", "{\"electricity\":1200,\"water\":50}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PERIOD_CLOSED"));
        mvc.perform(get("/meter-periods").param("block", "B").header(HttpHeaders.AUTHORIZATION, staff))
                .andExpect(jsonPath("$.items[0].closed").value(true));
    }

    /** Residents of the Room lived there since the start of this month. */
    private void sinceMonthStart(int... students) {
        for (int n : students) {
            jdbc.sql("""
                    UPDATE asg_allocation
                    SET resident_at = date_trunc('month', now() AT TIME ZONE 'Asia/Ho_Chi_Minh') AT TIME ZONE 'Asia/Ho_Chi_Minh',
                        allocated_at = date_trunc('month', now() AT TIME ZONE 'Asia/Ho_Chi_Minh') AT TIME ZONE 'Asia/Ho_Chi_Minh'
                    WHERE student_id = (SELECT id FROM auth_user WHERE email = :e)
                    """).param("e", StayFlow.student(n)).update();
        }
    }

    /** Checks the student out at the desk with the Room's final readings; returns their Utility share. */
    private long checkOutShare(String staff, int student, String readings) throws Exception {
        long allocation = jdbc.sql("""
                SELECT a.id FROM asg_allocation a JOIN auth_user u ON u.id = a.student_id
                WHERE u.email = :e AND a.term_id = :t
                """).param("e", StayFlow.student(student)).param("t", stay.termId()).query(Long.class).single();
        stay.postJson("/check-out/" + allocation, staff, "{" + readings + ",\"conditionGood\":true,\"draft\":false}")
                .andExpect(status().isOk());
        return jdbc.sql("SELECT utility_share FROM asg_check_out WHERE allocation_id = :a").param("a", allocation)
                .query(Long.class).single();
    }

    /**
     * TC-BIL-629: a leaver pays their share of the Room's Utility since the last monthly reading, also when a reading
     * was taken in between (another resident's check-in or check-out); the month's close does not bill them again.
     */
    @Test
    void checkOutShareCoversTheMonthAcrossReadings() throws Exception {
        residentsWithLastMonth("A", "A-106", 9, 10);
        residentsWithLastMonth("A", "A-107", 11, 12);
        sinceMonthStart(9, 10, 11, 12);
        // A-106 had a reading in between (a resident change); A-107 had none. Both used 100 kWh and 5 m³.
        jdbc.sql("""
                INSERT INTO bil_meter_cut (room_id, cut_date, electricity, water, reason)
                SELECT id, (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date, 1050, 42, 'CHECK_IN' FROM inv_room WHERE code = 'A-106'
                """).update();
        String staff = bearer(mvc, STAFF_A2);
        long withReading = checkOutShare(staff, 9, "\"electricity\":1100,\"water\":45");
        long without = checkOutShare(staff, 11, "\"electricity\":1100,\"water\":45");
        assertThat(without).isPositive();
        assertThat(withReading).isEqualTo(without);
    }

    /**
     * TC-BIL-630: the Room's consumption is split among everyone living in it, whatever Term their Allocation is of (a
     * leaver still in the Room after the next Term's residents moved in does not pay theirs).
     */
    @Test
    void checkOutShareCountsResidentsOfEveryTerm() throws Exception {
        residentsWithLastMonth("A", "A-108", 13, 14);
        residentsWithLastMonth("A", "A-109", 15, 16);
        sinceMonthStart(13, 14, 15, 16);
        // Student 14 lives in A-108 on an Allocation of another Term (e.g. the next Term's, after its check-in opened).
        jdbc.sql("""
                UPDATE asg_allocation SET term_id = (SELECT min(id) FROM cfg_term WHERE id <> :t)
                WHERE term_id = :t AND student_id = (SELECT id FROM auth_user WHERE email = :e)
                """).param("t", stay.termId()).param("e", StayFlow.student(14)).update();
        String staff = bearer(mvc, STAFF_A2);
        long otherTerm = checkOutShare(staff, 13, "\"electricity\":1100,\"water\":45");
        long sameTerm = checkOutShare(staff, 15, "\"electricity\":1100,\"water\":45");
        assertThat(sameTerm).isPositive();
        assertThat(otherTerm).isEqualTo(sameTerm);
    }

    /** A month {@code back} months ago in the Block, closed or not; returns its id. */
    private long pastPeriod(String block, int back, boolean closed) {
        LocalDate start = LocalDate.now(TimeConfig.CAMPUS_ZONE).withDayOfMonth(1).minusMonths(back);
        jdbc.sql("""
                INSERT INTO bil_meter_period (building_id, label, period_start, period_end, due_at, closed_at)
                SELECT id, :label, :start, :end, now(), CASE WHEN :closed THEN now() END FROM inv_building WHERE code = :block
                ON CONFLICT (building_id, period_start) DO NOTHING
                """).param("block", block).param("label", "%02d/%d".formatted(start.getMonthValue(), start.getYear()))
                .param("start", start).param("end", start.withDayOfMonth(start.lengthOfMonth())).param("closed", closed)
                .update();
        return jdbc.sql("""
                SELECT p.id FROM bil_meter_period p JOIN inv_building b ON b.id = p.building_id
                WHERE b.code = :block AND p.period_start = :start
                """).param("block", block).param("start", start).query(Long.class).single();
    }

    private void pastReading(long period, String room, int e0, int e1, int w0, int w1) {
        jdbc.sql("""
                INSERT INTO bil_meter_reading (period_id, room_id, electricity_prev, electricity_curr, water_prev,
                                               water_curr, status)
                SELECT :p, id, :e0, :e1, :w0, :w1, 'CONFIRMED' FROM inv_room WHERE code = :room
                ON CONFLICT (period_id, room_id) DO UPDATE SET electricity_prev = EXCLUDED.electricity_prev,
                    electricity_curr = EXCLUDED.electricity_curr, water_prev = EXCLUDED.water_prev,
                    water_curr = EXCLUDED.water_curr, status = EXCLUDED.status
                """).param("p", period).param("room", room).param("e0", e0).param("e1", e1).param("w0", w0)
                .param("w1", w1).update();
    }

    /**
     * TC-BIL-632: a check-out before the last month is closed also pays that month (the close then skips the leaver),
     * so the month is billed once and not lost.
     */
    @Test
    void checkOutBeforeLastMonthIsClosedCoversItOnce() throws Exception {
        long openA = pastPeriod("A", 2, false);
        pastReading(pastPeriod("A", 3, true), "A-110", 900, 1000, 30, 40);
        pastReading(openA, "A-110", 1000, 1100, 40, 45);
        stay.livesIn(17, "A-110", "A", true);
        stay.livesIn(18, "A-110", "B", true);
        for (int n : new int[] { 17, 18 }) {
            jdbc.sql("""
                    UPDATE asg_allocation
                    SET resident_at = (date_trunc('month', now() AT TIME ZONE 'Asia/Ho_Chi_Minh') - interval '3 months')
                                      AT TIME ZONE 'Asia/Ho_Chi_Minh',
                        allocated_at = (date_trunc('month', now() AT TIME ZONE 'Asia/Ho_Chi_Minh') - interval '3 months')
                                      AT TIME ZONE 'Asia/Ho_Chi_Minh'
                    WHERE student_id = (SELECT id FROM auth_user WHERE email = :e)
                    """).param("e", StayFlow.student(n)).update();
        }
        long open = checkOutShare(bearer(mvc, STAFF_A2), 17, "\"electricity\":1150,\"water\":47");
        // 1000 → 1150 kWh and 40 → 47 m³ since the end of the closed month: (525,000 + 105,000) ÷ 2 residents.
        assertThat(open).isEqualTo(315_000);

        mvc.perform(post("/meter-periods/" + openA + "/close").header(HttpHeaders.AUTHORIZATION, bearer(mvc, STAFF_A2)))
                .andExpect(status().isOk());
        assertThat(jdbc.sql("""
                SELECT count(*) FROM bil_invoice
                WHERE type = 'UTILITY' AND student_id = (SELECT id FROM auth_user WHERE email = :e)
                """).param("e", StayFlow.student(17)).query(Long.class).single()).isZero();
        // The roommates still live there: this month's reading, so the other tests can close the current month.
        pastReading(pastPeriod("A", 0, false), "A-110", 1150, 1150, 47, 47);
    }

    /** TC-BIL-615: residents pay only above their free allowance, and the Room's detail states the allowance. */
    @Test
    void sharesAreChargedAboveTheFreeAllowance() throws Exception {
        residentsWithLastMonth("A", "A-104", 7, 8);
        // Both lived in the Room the whole month, so each gets the full allowance.
        jdbc.sql("""
                UPDATE asg_allocation
                SET resident_at = date_trunc('month', now() AT TIME ZONE 'Asia/Ho_Chi_Minh') AT TIME ZONE 'Asia/Ho_Chi_Minh',
                    allocated_at = date_trunc('month', now() AT TIME ZONE 'Asia/Ho_Chi_Minh') AT TIME ZONE 'Asia/Ho_Chi_Minh'
                WHERE student_id IN (SELECT id FROM auth_user WHERE email IN (:a, :b))
                """).param("a", StayFlow.student(7)).param("b", StayFlow.student(8)).update();
        jdbc.sql("UPDATE cfg_utility_policy SET free_kwh_per_person = 30, free_m3_per_person = 3 WHERE id = 1").update();
        try {
            String staff = bearer(mvc, STAFF_A2);
            String period = currentPeriod(staff, "A");
            readings(staff, period).andExpect(status().isOk());
            // 100 kWh and 5 m³ this month: 50 kWh and 2.5 m³ each, 20 kWh above the allowance, water under it.
            putReading(staff, period, "A-104", "{\"electricity\":1100,\"water\":45}").andExpect(status().isNoContent());
            mvc.perform(get("/meter-periods/" + period + "/readings/A-104").header(HttpHeaders.AUTHORIZATION, staff))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.freeKwhPerPerson").value(30))
                    .andExpect(jsonPath("$.freeM3PerPerson").value(3))
                    .andExpect(jsonPath("$.shares[*].amount").value(contains(70_000, 70_000)));
        } finally {
            jdbc.sql("UPDATE cfg_utility_policy SET free_kwh_per_person = 0, free_m3_per_person = 0 WHERE id = 1")
                    .update();
        }
    }
}
