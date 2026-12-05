package vn.fpt.campusstay;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

import com.jayway.jsonpath.JsonPath;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import vn.fpt.campusstay.service.application.Applications;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The two-round assignment in tests (spec 2026-12-04 §7): Round 1 runs once its registration closed, and students see
 * their Rooms once a Manager publishes it. Tests of a shared context reopen the Term afterwards (test seed only).
 */
final class Rounds {

    private Rounds() {
    }

    /** Round-1 registration of the Term closed a minute ago: its assignment may run. */
    static void close(JdbcClient jdbc, long termId) {
        jdbc.sql("UPDATE cfg_term SET registration_closes_at = now() - interval '1 minute' WHERE id = :t")
                .param("t", termId).update();
    }

    /** A Manager publishes the round: held Beds become Allocations with Balance Invoices. */
    static void publish(MockMvc mvc, String manager, long termId, int round) throws Exception {
        mvc.perform(post("/assignment-rounds/%d/%d/publish".formatted(termId, round))
                .header(HttpHeaders.AUTHORIZATION, manager).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk());
    }

    /** Registration open again and both rounds unpublished, so the same test can apply and run once more. */
    static void reopen(JdbcClient jdbc, long termId) {
        jdbc.sql("""
                UPDATE cfg_term SET registration_closes_at = LEAST(results_published_at, now() + interval '30 days'),
                                    round1_published_at = NULL, round2_published_at = NULL
                WHERE id = :t
                """).param("t", termId).update();
    }

    /**
     * Places the Term's Approved students as the two rounds do and reopens the Term: Round 1 (conflicts left out,
     * every Block committed, published), then the students it left out choose Round 2 (set in SQL, as their choice
     * does), whose run fills free Beds. Students no free Bed fits end Cancelled.
     */
    static void assign(MockMvc mvc, JdbcClient jdbc, String manager, long termId) throws Exception {
        close(jdbc, termId);
        runAndCommit(mvc, jdbc, manager, termId, 1);
        publish(mvc, manager, termId, 1);
        int toRound2 = jdbc.sql("""
                UPDATE app_application SET status = 'APPROVED', round = 2 WHERE term_id = :t AND status = 'NOT_PLACED'
                """).param("t", termId).update();
        jdbc.sql("UPDATE cfg_term SET round2_closes_at = now() - interval '1 minute' WHERE id = :t")
                .param("t", termId).update();
        if (toRound2 > 0) {
            runAndCommit(mvc, jdbc, manager, termId, 2);
        }
        publish(mvc, manager, termId, 2);
        jdbc.sql("UPDATE cfg_term SET round2_closes_at = now() + interval '44 days' WHERE id = :t")
                .param("t", termId).update();
        reopen(jdbc, termId);
    }

    /**
     * Applications other tests of the shared context left open in the round settle as their deadlines would: the
     * unpaid ones expire, the undecided ones are rejected. A round runs only once all are settled.
     */
    static void settle(JdbcClient jdbc, long termId, int round) {
        jdbc.sql("""
                UPDATE app_application SET status = CASE WHEN status IN ('SUBMITTED', 'UNDER_REVIEW') THEN 'REJECTED'
                                                         ELSE 'EXPIRED' END,
                       decision_note = COALESCE(decision_note, 'Not decided before the assignment')
                WHERE term_id = :t AND round = :r
                  AND status IN ('AWAITING_DEPOSIT', 'AWAITING_ROOMMATE', 'SUBMITTED', 'UNDER_REVIEW')
                """).param("t", termId).param("r", round).update();
    }

    /** Runs the round, leaves every conflict out and commits every Block of the run. */
    static void runAndCommit(MockMvc mvc, JdbcClient jdbc, String manager, long termId, int round) throws Exception {
        settle(jdbc, termId, round);
        String run = JsonPath.read(mvc.perform(post("/assignment-runs").header(HttpHeaders.AUTHORIZATION, manager)
                .contentType(MediaType.APPLICATION_JSON).content("{\"termId\":\"%d\",\"round\":%d}".formatted(termId, round)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.id");
        long runId = Long.parseLong(run.substring("RUN-".length()));
        List<String> blocks = jdbc.sql("""
                SELECT b.code FROM asg_run_block rb JOIN inv_building b ON b.id = rb.building_id
                WHERE rb.run_id = :run ORDER BY b.code
                """).param("run", runId).query(String.class).list();
        for (String block : blocks) {
            String conflicts = mvc.perform(get("/assignment-runs/" + run + "/proposal?block=" + block
                    + "&view=conflicts&pageSize=100").header(HttpHeaders.AUTHORIZATION, manager))
                    .andReturn().getResponse().getContentAsString();
            List<String> blocked = JsonPath.read(conflicts, "$.items[*].applicationId");
            for (String id : blocked) {
                mvc.perform(post("/assignment-runs/" + run + "/conflicts/" + id + "/resolve")
                        .header(HttpHeaders.AUTHORIZATION, manager).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"waitlist\":true}")).andExpect(status().isOk());
            }
            mvc.perform(post("/assignment-runs/" + run + "/commit").header(HttpHeaders.AUTHORIZATION, manager)
                    .contentType(MediaType.APPLICATION_JSON).content("{\"block\":\"" + block + "\"}"))
                    .andExpect(status().isNoContent());
        }
    }

    /**
     * A Round-2 offer to a Waitlisted Application, written through {@link Applications#offerRound2} (no run makes one
     * since the two-round assignment): one free Bed in each Room, held for two days, at the Application's price.
     */
    static void offer(JdbcClient jdbc, Applications applications, PlatformTransactionManager transactions,
            String applicationCode, String... rooms) {
        long id = jdbc.sql("SELECT id FROM app_application WHERE code = :c").param("c", applicationCode)
                .query(Long.class).single();
        long price = jdbc.sql("SELECT term_price FROM app_application WHERE id = :id").param("id", id)
                .query(Long.class).single();
        List<Applications.Round2Option> options = new ArrayList<>();
        for (String room : rooms) {
            options.add(jdbc.sql("""
                    SELECT r.room_type_id, r.room_class_id, r.building_id, b.id AS bed FROM inv_bed b
                    JOIN inv_room r ON r.id = b.room_id
                    WHERE r.code = :room AND b.status = 'IN_SERVICE'
                      AND NOT EXISTS (SELECT 1 FROM asg_allocation a WHERE a.bed_id = b.id AND a.status IN ('HELD', 'ACTIVE'))
                      AND NOT EXISTS (SELECT 1 FROM app_round2_option o WHERE o.bed_id = b.id AND o.held)
                    ORDER BY b.label LIMIT 1
                    """).param("room", room)
                    .query((rs, i) -> new Applications.Round2Option(rs.getLong("room_type_id"),
                            rs.getLong("room_class_id"), rs.getLong("building_id"), rs.getLong("bed"), "Room " + room,
                            BigDecimal.ZERO, price, 0))
                    .single());
        }
        new TransactionTemplate(transactions).executeWithoutResult(s -> applications.offerRound2(id, options,
                Instant.now().plus(2, ChronoUnit.DAYS)));
    }

    /** Publishes Round 1, then reopens the Term. */
    static void publishRound1(MockMvc mvc, JdbcClient jdbc, String manager, long termId) throws Exception {
        publish(mvc, manager, termId, 1);
        reopen(jdbc, termId);
    }
}
