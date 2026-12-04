package vn.fpt.campusstay.regression;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import vn.fpt.campusstay.PostgresTestcontainer;
import vn.fpt.campusstay.TestAuth;

/** The choices of a decision and the order their rules apply in: refunds, assignment conflicts, inspected Rooms. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(PostgresTestcontainer.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class DecisionRulesIT {

    private static final String STAFF_A2 = "staff.a2@campusstay.test";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    RegressionSupport r;

    @BeforeEach
    void setUp() {
        r = new RegressionSupport(mvc, jdbc);
    }

    private long refund(String rule, boolean exception) {
        return jdbc.sql("""
                INSERT INTO bil_refund (term_id, student_id, source_type, source_id, reason, rule_id, paid_amount, amount,
                                        exception, status, student_name, student_code, gender)
                SELECT :term, u.id, 'OTHER', 0, 'Test refund',
                       (SELECT id FROM cfg_refund_rule WHERE trigger_code = :rule LIMIT 1), 1000000, 400000, :exception,
                       'PENDING', u.display_name, s.student_code, s.gender
                FROM auth_user u JOIN auth_student s ON s.user_id = u.id WHERE u.email = :email
                RETURNING id
                """).param("term", r.termId).param("rule", rule).param("exception", exception)
                .param("email", RegressionSupport.student(20)).query(Long.class).single();
    }

    private ResultActions decide(long refund, String auth, String body) throws Exception {
        return r.postJson("/refunds/" + refund + "/decision", auth, body);
    }

    private String rule(String name, int percent, String approver) {
        return String.valueOf(jdbc.sql("""
                INSERT INTO cfg_refund_rule (trigger_code, description, refund_percent, approver_role, sort_order, active)
                VALUES ('CUSTOM', :name, :percent, :approver, 90, TRUE) RETURNING id
                """).param("name", name).param("percent", percent).param("approver", approver).query(Long.class).single());
    }

    /** TC-BIL-621: what a refund decision needs, the rule chosen for it, who decides it and that it is decided once. */
    @Test
    void refundDecisions() throws Exception {
        String manager = r.manager();
        long plain = refund(null, false);
        decide(plain, manager, "{}").andExpect(status().isBadRequest()).andExpect(jsonPath("$.details.fields.decision").exists());
        decide(plain, manager, "{\"decision\":\"Maybe\",\"note\":\" \"}").andExpect(status().isBadRequest());
        decide(plain, manager, "{\"decision\":\"Rejected\"}").andExpect(jsonPath("$.details.fields.note").exists());
        decide(plain, manager, "{\"decision\":\"Approved\",\"ruleId\":\"999999\"}").andExpect(jsonPath("$.details.fields.ruleId").exists());
        decide(plain, r.bearer(TestAuth.STAFF_A), "{\"decision\":\"Approved\"}").andExpect(status().isForbidden());
        decide(plain, r.bearer("admin@campusstay.test"), "{\"decision\":\"Approved\"}").andExpect(status().isForbidden());
        decide(999_999, manager, "{\"decision\":\"Approved\"}").andExpect(status().isNotFound());
        decide(plain, manager, "{\"decision\":\"Approved\",\"ruleId\":\"%s\"}".formatted(rule("Nothing back", 0, "MANAGER")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.details.fields.ruleId").exists());
        decide(plain, manager, "{\"decision\":\"approved\",\"ruleId\":\"%s\",\"note\":\"Goodwill\"}".formatted(rule("Half", 50, "MANAGER")))
                .andExpect(status().isNoContent());
        assertThat(r.count("SELECT amount FROM bil_refund WHERE id = ?", plain)).isEqualTo(500_000);
        decide(plain, manager, "{\"decision\":\"Approved\"}").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ALREADY_DECIDED"));

        long exception = refund(null, true);
        decide(exception, manager, "{\"decision\":\"Approved\"}").andExpect(jsonPath("$.details.fields.note").exists());
        decide(exception, manager, "{\"decision\":\"Rejected\",\"note\":\"Not owed\"}").andExpect(status().isNoContent());
        long settlement = refund("UTILITY_DEPOSIT", false);
        decide(settlement, manager, "{\"decision\":\"Approved\",\"ruleId\":\"%s\"}".formatted(rule("Other", 30, "MANAGER")))
                .andExpect(jsonPath("$.details.fields.ruleId").exists());
    }

    /** TC-BIL-622: a refund is paid once approved, with its reference, by somebody else when Admin asks for it. */
    @Test
    void refundPayments() throws Exception {
        String manager = r.manager();
        long id = refund(null, false);
        String paid = "/refunds/" + id + "/paid";
        r.postJson(paid, manager, "{\"reference\":\"FT1\"}").andExpect(jsonPath("$.code").value("REFUND_NOT_APPROVED"));
        decide(id, manager, "{\"decision\":\"Approved\"}").andExpect(status().isNoContent());
        r.postJson(paid, manager, "{}").andExpect(jsonPath("$.details.fields.reference").exists());
        r.postJson(paid, manager, "{\"reference\":\" \",\"note\":\" \"}").andExpect(status().isBadRequest());
        jdbc.sql("UPDATE cfg_parameter SET value = 'true' WHERE key = 'refund.separate_payer'").update();
        try {
            r.postJson(paid, manager, "{\"reference\":\"FT1\"}").andExpect(jsonPath("$.code").value("REFUND_SAME_PERSON"));
        } finally {
            jdbc.sql("UPDATE cfg_parameter SET value = 'false' WHERE key = 'refund.separate_payer'").update();
        }
        r.postJson(paid, manager, "{\"reference\":\"FT1\",\"note\":\"Sent\"}").andExpect(status().isNoContent());
        r.postJson("/refunds/" + id + "/account-reminder", manager, "{}").andExpect(jsonPath("$.code").value("REFUND_CLOSED"));
        r.getAs("/refunds/" + id + "/payment", manager).andExpect(jsonPath("$.code").value("REFUND_CLOSED"));
        r.getAs("/refunds?termId=" + r.termId + "&status=Paid&q=SE190020", manager).andExpect(jsonPath("$.items[0].id").value(String.valueOf(id)));
        r.getAs("/students/me/refunds", r.bearer(RegressionSupport.student(20))).andExpect(status().isOk());
    }

    /** TC-ASG-706: the ways out each kind of assignment conflict offers, and what resolving one refuses. */
    @Test
    void assignmentConflicts() throws Exception {
        String manager = r.manager();
        var apps = r.approved("2-bed", "Standard", 23, 24);
        String run = r.startRun();
        String path = "/assignment-runs/" + run + "/conflicts/" + apps.getFirst().id();
        String item = " WHERE run_id = " + run.substring(4) + " AND application_id = (SELECT id FROM app_application WHERE code = '"
                + apps.getFirst().id() + "')";
        for (String issue : List.of("NO_BED", "PARTNER_NOT_READY", "LOW_FIT", "NOT_ELIGIBLE")) {
            jdbc.sql("UPDATE asg_proposal_item SET issue_code = :i, issue_tone = 'WARNING'" + item).param("i", issue)
                    .update();
            var answer = r.getAs(path, manager).andExpect(status().isOk());
            if (issue.equals("NOT_ELIGIBLE")) {
                answer.andExpect(jsonPath("$.options.length()").value(0));
            } else {
                answer.andExpect(jsonPath("$.options[0].recommended").value(true));
            }
        }
        r.getAs("/assignment-runs/" + run + "/proposal?view=all&q=se190023", manager)
                .andExpect(jsonPath("$.items[*].applicationId").value(hasItem(apps.getFirst().id())));
        r.getAs("/assignment-runs/" + run + "/proposal?view=proposed&q=nobody-here", manager).andExpect(jsonPath("$.total").value(0));
        r.postJson(path + "/resolve", manager, "{}").andExpect(jsonPath("$.details.fields.optionKey").exists());
        r.postJson(path + "/resolve", manager, "{\"optionKey\":\"TYPE:x:y\"}").andExpect(status().is4xxClientError());
        r.postJson(path + "/resolve", manager, "{\"optionKey\":\"KEEP\"}").andExpect(status().isOk()).andExpect(jsonPath("$.resolved").value(true));
        jdbc.sql("UPDATE asg_proposal_item SET bed_id = NULL" + item).update();
        r.postJson(path + "/resolve", manager, "{\"optionKey\":\"KEEP\"}").andExpect(jsonPath("$.details.fields.optionKey").exists());
        r.postJson(path + "/resolve", manager, "{\"optionKey\":\"SOLO\"}").andExpect(status().isOk()).andExpect(jsonPath("$.bed", startsWith("A-")));
        r.postJson(path + "/resolve", manager, "{\"optionKey\":\"CLASS:%s\"}".formatted(r.roomClassId("Standard"))).andExpect(status().isOk());
        r.postJson(path + "/resolve", manager, "{\"waitlist\":true}").andExpect(jsonPath("$.waitlisted").value(true));
        r.postJson("/assignment-runs/" + run + "/conflicts/APP-0/resolve", manager, "{\"waitlist\":true}").andExpect(status().isNotFound());
        r.getAs("/assignment-runs/RUN-0/conflicts/" + apps.getFirst().id(), manager).andExpect(status().isNotFound());
    }

    /**
     * TC-MNT-501: an inspected Room's furniture by condition (a damaged or worn item becomes a Maintenance Request, a missing one
     * takes a spare or becomes one too), what an answer refuses, and the meters: not lower unless the meter was replaced.
     */
    @Test
    void inspectedRoom() throws Exception {
        String manager = r.manager();
        String staff = r.bearer(STAFF_A2);
        r.postJson("/inspection-schedules", manager, """
                {"block":"A","name":"Decision check","checklistId":"CL-ROOM","scope":"FLOOR_3","repeat":"WEEKLY",
                 "assignee":"%d","dueWithinDays":3,"createRequests":true,"notifyResidents":false}""".formatted(r.userId(STAFF_A2)))
                .andExpect(status().isOk());
        String run = JsonPath.read(RegressionSupport.body(r.getAs("/inspection-runs?block=A", staff)),
                "$.items[?(@.scheduleName == 'Decision check')].id").toString().replaceAll("[^A-Z0-9-]", "");
        String rooms = RegressionSupport.body(r.getAs("/inspection-runs/" + run + "/rooms?pageSize=100", staff));
        String room = JsonPath.read(rooms, "$.items[0].room");
        List<String> furniture = JsonPath.read(rooms, "$.items[0].checks[?(@.kind == 'furniture')].id");
        assertThat(furniture).hasSize(2);
        String path = "/inspection-runs/" + run + "/rooms/" + room;
        for (String bad : List.of(answer("people", "\"condition\":\"Good\""), answer(furniture.getFirst(), "\"condition\":\"Broken\""),
                answer(furniture.getFirst(), "\"result\":\"Perhaps\""), answer(furniture.getFirst(), "\"condition\":\"Good\",\"note\":\"" + "x".repeat(501) + "\""),
                answer("999999", "\"result\":\"Pass\",\"note\":\"" + "x".repeat(501) + "\""))) {
            save(path, staff, bad, null).andExpect(status().isBadRequest()).andExpect(jsonPath("$.details.fields.results").exists());
        }
        String created = RegressionSupport.body(save(path, staff, answer(furniture.get(0), "\"condition\":\"Damaged\",\"note\":\"Cover broken\"") + ","
                + answer(furniture.get(1), "\"condition\":\"Worn\",\"note\":\"Scratched\""), null).andExpect(status().isOk()));
        List<String> requests = JsonPath.read(created, "$.createdRequests");
        // Worn opens a repair too (user decision 27/11/2026, ADR-39): one request for each item.
        assertThat(requests).as("the damaged and the worn item").hasSize(2);
        // The same conditions again create nothing twice; a changed one does.
        save(path, staff, answer(furniture.get(0), "\"condition\":\"DAMAGED\"") + ","
                + answer(furniture.get(1), "\"condition\":\"Missing\",\"restock\":true"), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.createdRequests.length()").value(org.hamcrest.Matchers.lessThanOrEqualTo(1)));
        save(path, staff, answer(furniture.get(0), "\"result\":\"Pass\"") + "," + answer(furniture.get(1), "\"result\":\"Fail\""), null)
                .andExpect(status().isOk());

        for (String bad : List.of("\"electricity\":10", "\"water\":1", "\"electricity\":-1,\"water\":1", "\"electricity\":1,\"water\":-1",
                "\"electricity\":100000000,\"water\":1", "\"electricity\":1,\"water\":100000000")) {
            save(path, staff, "", bad).andExpect(status().isBadRequest());
        }
        save(path, staff, "", "\"electricity\":500,\"water\":50").andExpect(status().isOk());
        jdbc.sql("""
                INSERT INTO bil_meter_cut (room_id, cut_date, electricity, water, reason)
                SELECT id, current_date, 500, 50, 'TURNOVER' FROM inv_room WHERE code = :room
                """).param("room", room).update();
        save(path, staff, "", "\"electricity\":400,\"water\":60").andExpect(jsonPath("$.details.fields.electricity").exists());
        save(path, staff, "", "\"electricity\":510,\"water\":40").andExpect(jsonPath("$.details.fields.water").exists());
        save(path, staff, "", "\"electricity\":90000,\"water\":51").andExpect(jsonPath("$.details.fields.electricity").exists());
        save(path, staff, "", "\"electricity\":510,\"water\":9000").andExpect(jsonPath("$.details.fields.water").exists());
        save(path, staff, "", "\"electricity\":3,\"water\":1,\"replaced\":true").andExpect(status().isOk());
        r.postJson("/inspection-runs/" + run + "/submit", staff, "{\"confirmed\":true}").andExpect(status().isNoContent());
    }

    private static String answer(String item, String rest) {
        return "{\"itemId\":\"" + item + "\"," + rest + "}";
    }

    private ResultActions save(String path, String auth, String results, String meters) throws Exception {
        return mvc.perform(put(path).header(HttpHeaders.AUTHORIZATION, auth).contentType(MediaType.APPLICATION_JSON)
                .content("{\"results\":[" + results + "]" + (meters == null ? "" : ",\"meters\":{" + meters + "}") + "}"));
    }
}
