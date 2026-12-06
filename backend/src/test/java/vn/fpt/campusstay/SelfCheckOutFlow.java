package vn.fpt.campusstay;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.fpt.campusstay.TestAuth.bearer;

import java.time.LocalDate;

import org.springframework.http.HttpHeaders;

import com.jayway.jsonpath.JsonPath;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import vn.fpt.campusstay.config.TimeConfig;

/**
 * Residents who check out alone on the app (spec 2026-12-06 R1): the check-out window open (the next Term's fees were
 * due yesterday), photos not required, last month closed at 1,000 kWh and 40 m³.
 */
final class SelfCheckOutFlow {

    static final byte[] PNG = { (byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0x0D, 'I', 'H', 'D',
            'R' };

    private final MockMvc mvc;
    private final JdbcClient jdbc;
    final StayFlow stay;
    final RenewalFlow renewal;

    SelfCheckOutFlow(MockMvc mvc, JdbcClient jdbc) {
        this.mvc = mvc;
        this.jdbc = jdbc;
        ApplyFlow flow = new ApplyFlow(mvc, jdbc);
        stay = new StayFlow(mvc, jdbc, flow, flow.openTerm());
        renewal = new RenewalFlow(jdbc, stay);
        renewal.openNextTerm();
        renewal.reset();
        renewal.milestone("fees_due_at", "-1 day");
        jdbc.sql("UPDATE cfg_parameter SET value = 'false' WHERE key = 'checkout.photos_required'").update();
    }

    /** A resident of {@code room} (Bed A) with both meter photos sent; their bearer. */
    String resident(int n, String room) throws Exception {
        return resident(n, room, "A");
    }

    /** A resident of {@code room}, Bed {@code bed}, with both meter photos sent; their bearer. */
    String resident(int n, String room, String bed) throws Exception {
        stay.livesIn(n, room, bed, true);
        LocalDate start = LocalDate.now(TimeConfig.CAMPUS_ZONE).withDayOfMonth(1).minusMonths(1);
        jdbc.sql("""
                INSERT INTO bil_meter_period (building_id, label, period_start, period_end, due_at, closed_at)
                SELECT id, :label, :start, :end, now(), now() FROM inv_building WHERE code = 'A'
                ON CONFLICT (building_id, period_start) DO NOTHING
                """).param("label", "%02d/%d".formatted(start.getMonthValue(), start.getYear())).param("start", start)
                .param("end", start.withDayOfMonth(start.lengthOfMonth())).update();
        jdbc.sql("""
                INSERT INTO bil_meter_reading (period_id, room_id, electricity_prev, electricity_curr, water_prev,
                                               water_curr, status)
                SELECT p.id, r.id, 900, 1000, 30, 40, 'CONFIRMED'
                FROM bil_meter_period p JOIN inv_building b ON b.id = p.building_id, inv_room r
                WHERE b.code = 'A' AND p.period_start = :start AND r.code = :room
                ON CONFLICT (period_id, room_id) DO NOTHING
                """).param("start", start).param("room", room).update();
        String auth = bearer(mvc, StayFlow.student(n));
        for (String meter : new String[] { "ELECTRICITY", "WATER" }) {
            mvc.perform(multipart("/students/me/check-out/meters/photos")
                    .file(new MockMultipartFile("photo", "meter.png", "image/png", PNG)).param("meter", meter)
                    .header(HttpHeaders.AUTHORIZATION, auth)).andExpect(status().isOk());
        }
        return auth;
    }

    /** A Utility Deposit of 600,000 VND paid with the Balance of student {@code n}. */
    void depositPaid(int n, String code) {
        jdbc.sql("""
                INSERT INTO bil_invoice (code, term_id, student_id, allocation_id, building_id, type, title, amount,
                                         utility_deposit, status, transfer_content, due_at, paid_at, payment_method,
                                         student_name, student_code, gender)
                SELECT :code, a.term_id, a.student_id, a.id, r.building_id, 'BALANCE', 'Balance', 8000000,
                       600000, 'PAID', 'CSTAY' || :code, now(), now(), 'TRANSFER', u.display_name, s.student_code,
                       s.gender
                FROM asg_allocation a JOIN auth_user u ON u.id = a.student_id JOIN auth_student s ON s.user_id = u.id
                JOIN inv_bed b ON b.id = a.bed_id JOIN inv_room r ON r.id = b.room_id WHERE a.id = :a
                """).param("a", allocationOf(n)).param("code", code).update();
    }

    ResultActions submit(String auth, int electricity, int water) throws Exception {
        return mvc.perform(post("/students/me/check-out/submit").header(HttpHeaders.AUTHORIZATION, auth)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"electricity\":%d,\"water\":%d}".formatted(electricity, water)));
    }

    long allocationOf(int n) {
        return jdbc.sql("""
                SELECT a.id FROM asg_allocation a JOIN auth_user u ON u.id = a.student_id
                WHERE u.email = :e AND a.term_id = :t ORDER BY a.id DESC LIMIT 1
                """).param("e", StayFlow.student(n)).param("t", stay.termId()).query(Long.class).single();
    }

    long checkOutRefund(long allocation) {
        return jdbc.sql("SELECT id FROM bil_refund WHERE source_type = 'CHECK_OUT' AND source_id = :a")
                .param("a", allocation).query(Long.class).single();
    }

    ResultActions approve(long refund) throws Exception {
        return mvc.perform(post("/refunds/" + refund + "/decision")
                .header(HttpHeaders.AUTHORIZATION, bearer(mvc, TestAuth.MANAGER_A))
                .contentType(MediaType.APPLICATION_JSON).content("{\"decision\":\"Approved\"}"));
    }

    /** Closes this month in Block A ({@code room}, if any, used 100 kWh and 5 m³, the other Rooms nothing); reopens it first. */
    void closeCurrentMonth(String room) throws Exception {
        String staff = bearer(mvc, "staff.a2@campusstay.test");
        String json = mvc.perform(get("/meter-periods").param("block", "A").header(HttpHeaders.AUTHORIZATION, staff))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String period = JsonPath.read(json, "$.items[0].id");
        jdbc.sql("UPDATE bil_meter_period SET closed_at = NULL, closed_by = NULL WHERE id = :p")
                .param("p", Long.parseLong(period)).update();
        mvc.perform(get("/meter-periods/" + period + "/readings").param("pageSize", "100")
                .header(HttpHeaders.AUTHORIZATION, staff)).andExpect(status().isOk());
        if (room != null) {
            mvc.perform(put("/meter-periods/" + period + "/readings/" + room).header(HttpHeaders.AUTHORIZATION, staff)
                    .contentType(MediaType.APPLICATION_JSON).content("{\"electricity\":1100,\"water\":45}"))
                    .andExpect(status().isNoContent());
        }
        jdbc.sql("""
                UPDATE bil_meter_reading SET electricity_curr = coalesce(electricity_prev, 0),
                       water_curr = coalesce(water_prev, 0), status = 'CONFIRMED'
                WHERE period_id = :p AND status NOT IN ('ENTERED', 'CONFIRMED')
                """).param("p", Long.parseLong(period)).update();
        jdbc.sql("UPDATE cfg_parameter SET value = 'true' WHERE key = 'utility.close_before_month_end'").update();
        try {
            mvc.perform(post("/meter-periods/" + period + "/close").header(HttpHeaders.AUTHORIZATION, staff))
                    .andExpect(status().isOk());
        } finally {
            jdbc.sql("UPDATE cfg_parameter SET value = 'false' WHERE key = 'utility.close_before_month_end'").update();
        }
    }
}
