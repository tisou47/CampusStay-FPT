package vn.fpt.campusstay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.fpt.campusstay.StayFlow.student;
import static vn.fpt.campusstay.TestAuth.MANAGER_A;
import static vn.fpt.campusstay.TestAuth.STAFF_A;
import static vn.fpt.campusstay.TestAuth.bearer;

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

import vn.fpt.campusstay.service.assignment.RenewalService;
import vn.fpt.campusstay.service.request.EscalationService;

/** The less travelled rules of routing, escalations and swaps (TC-REQ-510…515). */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(PostgresTestcontainer.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class RequestRulesIT {

    private static final byte[] PNG = { (byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0x0D, 'I', 'H',
            'D', 'R' };
    private static final String STAFF_A2 = "staff.a2@campusstay.test";
    private static final String STAFF_AB = "staff.ab@campusstay.test";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    RenewalService renewals;

    @Autowired
    EscalationService escalations;

    StayFlow stay;
    RenewalFlow renewal;
    String manager;
    long a1;
    long a2;
    long ab;

    @BeforeEach
    void openTerm() throws Exception {
        ApplyFlow flow = new ApplyFlow(mvc, jdbc);
        stay = new StayFlow(mvc, jdbc, flow, flow.openTerm());
        renewal = new RenewalFlow(jdbc, stay);
        renewal.openNextTerm();
        renewal.reset();
        manager = bearer(mvc, MANAGER_A);
        a1 = stay.userId(STAFF_A);
        a2 = stay.userId(STAFF_A2);
        ab = stay.userId(STAFF_AB);
        jdbc.sql("DELETE FROM req_routing_rule").update();
    }

    private ResultActions getAs(String path, String auth) throws Exception {
        return mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, auth));
    }

    private ResultActions change(String id, String body) throws Exception {
        return mvc.perform(put("/routing-rules/" + id).header(HttpHeaders.AUTHORIZATION, manager)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions newRule(String fields) throws Exception {
        return stay.postJson("/routing-rules", manager, "{\"block\":\"A\"," + fields + "}");
    }

    private String rule(String fields) throws Exception {
        return JsonPath.read(newRule(fields).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(), "$.id");
    }

    private void duty(long user, boolean on) {
        jdbc.sql("UPDATE auth_staff_profile SET on_duty = :on WHERE user_id = :u").param("on", on).param("u", user).update();
    }

    private String report(int student, String room) throws Exception {
        stay.livesIn(student, room, "A", true);
        return JsonPath.read(mvc.perform(multipart("/maintenance-requests")
                .file(new MockMultipartFile("photos", "leak.png", "image/png", PNG))
                .param("title", "Sink is blocked").param("description", "The sink drains very slowly.")
                .param("location", "Bathroom").param("category", "Plumbing").param("urgency", "Normal")
                .param("staffMayEnter", "true").header(HttpHeaders.AUTHORIZATION, bearer(mvc, student(student))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.id");
    }

    private Long assigneeOf(String code) {
        return jdbc.sql("SELECT assignee_id FROM mnt_request WHERE code = :c").param("c", code).query(Long.class).single();
    }

    private ResultActions act(String code, String body) throws Exception {
        return stay.postJson("/escalations/" + code + "/actions", manager, body);
    }

    private String escalatedRoomChange(int n, String room) throws Exception {
        renewal.resident(n, room, "A");
        renewals.openDue();
        String code = JsonPath.read(stay.postJson("/room-changes", bearer(mvc, student(n)),
                "{\"kind\":\"same\",\"reason\":\"Health\"}").andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(), "$.id");
        jdbc.sql("""
                UPDATE req_room_change SET submitted_at = now() - interval '80 hours', sla_due_at = now() - interval '8 hours'
                WHERE code = :c
                """).param("c", code).update();
        escalations.scan();
        return code;
    }

    /** TC-REQ-510: every field of a routing rule is checked, when it is made and when it is changed. */
    @Test
    void ruleFieldsAreChecked() throws Exception {
        String ok = "\"type\":\"Maintenance\",\"assigneeId\":\"%d\"".formatted(a1);
        newRule("\"type\":\"Laundry\",\"assigneeId\":\"%d\"".formatted(a1)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.fields.type").exists());
        newRule(ok + ",\"scope\":\"Dragons\"").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.fields.scope").exists());
        newRule(ok + ",\"condition\":\"" + "x".repeat(101) + "\"").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.fields.condition").exists());
        for (String bad : new String[] { "\"\"", "\"abc\"", "\"1234567890123456789\"", "null" }) {
            newRule("\"type\":\"Maintenance\",\"assigneeId\":" + bad).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.details.fields.assigneeId").exists());
        }
        newRule(ok + ",\"fallbackId\":\"abc\"").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.fields.fallbackId").exists());
        stay.postJson("/routing-rules", manager, "{" + ok + "}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.fields.block").exists());

        String id = rule(ok + ",\"scope\":\"Plumbing\",\"condition\":\" \",\"fallbackId\":\"\",\"active\":false");
        change(id, "{\"fallbackId\":\"%d\"}".formatted(a1)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.fields.fallbackId").exists());
        change("abc", "{\"active\":true}").andExpect(status().isNotFound());
        change(id, "{\"assigneeId\":\"%d\",\"fallbackId\":\"%d\",\"condition\":\"Leaks\",\"active\":true,\"scope\":\"All\"}"
                .formatted(a2, ab)).andExpect(status().isNoContent());
        change(id, "{\"fallbackId\":\"\",\"scope\":\"Electrical\"}").andExpect(status().isNoContent());
        // Changed to another type, the category no longer applies.
        change(id, "{\"type\":\"Room change\"}").andExpect(status().isNoContent());
        getAs("/routing-rules?block=A", manager)
                .andExpect(jsonPath("$.rules[0].type").value("Room change"))
                .andExpect(jsonPath("$.rules[0].scope").value("All"))
                .andExpect(jsonPath("$.rules[0].condition").value("Leaks"))
                .andExpect(jsonPath("$.rules[0].assigneeId").value(String.valueOf(a2)))
                .andExpect(jsonPath("$.rules[0].fallbackId").value((Object) null))
                .andExpect(jsonPath("$.rules[0].active").value(true));
    }

    /** TC-REQ-511: a rule whose people are off duty or left the Block is shown as a gap, and routing never loses a request. */
    @Test
    void gapsAndWhoGetsTheRequest() throws Exception {
        String both = rule("\"type\":\"Maintenance\",\"scope\":\"Plumbing\",\"assigneeId\":\"%d\",\"fallbackId\":\"%d\""
                .formatted(a2, ab));
        duty(a2, false);
        duty(ab, false);
        getAs("/routing-rules?block=A", manager)
                .andExpect(jsonPath("$.gaps[*].message").value(hasItem(containsString("and so is the fallback"))));
        assertThat(assigneeOf(report(21, "A-301"))).isEqualTo(a2);

        change(both, "{\"fallbackId\":null}").andExpect(status().isNoContent());
        getAs("/routing-rules?block=A", manager)
                .andExpect(jsonPath("$.gaps[*].message").value(hasItem(containsString("no fallback"))));

        change(both, "{\"fallbackId\":\"%d\"}".formatted(ab)).andExpect(status().isNoContent());
        record Scope(long user, long building) {
        }
        Scope left = jdbc.sql("DELETE FROM auth_user_block WHERE user_id = :u RETURNING user_id, building_id")
                .param("u", a2).query((rs, i) -> new Scope(rs.getLong(1), rs.getLong(2))).single();
        getAs("/routing-rules?block=A", manager)
                .andExpect(jsonPath("$.gaps[*].message").value(hasItem(containsString("no longer works in this Block"))));
        assertThat(assigneeOf(report(22, "A-302"))).isEqualTo(ab);
        jdbc.sql("INSERT INTO auth_user_block (user_id, building_id) VALUES (:u, :b)")
                .param("u", left.user()).param("b", left.building()).update();
        duty(a2, true);
        duty(ab, true);
    }

    /** TC-REQ-512: a reopened request escalates, more strongly from the third time; a note has a limit. */
    @Test
    void reopenedRequestsEscalate() throws Exception {
        String once = report(23, "A-303");
        String often = report(24, "A-304");
        for (String code : new String[] { once, often }) {
            jdbc.sql("UPDATE mnt_request SET reopen_count = :n, assignee_id = :a, status = 'ASSIGNED' WHERE code = :c")
                    .param("n", code.equals(once) ? 1 : 3).param("a", a2).param("c", code).update();
        }
        escalations.scan();
        ResultActions page = getAs("/escalations?block=A", manager);
        page.andExpect(jsonPath("$.items[?(@.id == '" + once + "')].why").value(hasItem("Reopened by the student")))
                .andExpect(jsonPath("$.items[?(@.id == '" + often + "')].why").value(hasItem("Reopened 3 times by the student")));

        act(once, "{\"action\":\"reassign\",\"assigneeId\":\"%d\",\"note\":\"%s\"}".formatted(a1, "x".repeat(1001)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.details.fields.note").exists());
        for (String bad : new String[] { "\"\"", "\"abc\"", "\"1234567890123456789\"", "null" }) {
            act(once, "{\"action\":\"reassign\",\"assigneeId\":" + bad + "}").andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.details.fields.assigneeId").exists());
        }
        act(once, "{\"action\":\"reassign\",\"assigneeId\":\"%d\",\"note\":\" \"}".formatted(a1))
                .andExpect(status().isNoContent());
        assertThat(assigneeOf(once)).isEqualTo(a1);
    }

    /** TC-REQ-513: an escalated Room-Change Request: the Manager names the temporary Bed; a closed one is not reassigned. */
    @Test
    void roomChangeEscalationChoices() throws Exception {
        String code = escalatedRoomChange(3, "A-303");
        act(code, "{\"action\":\"temporary-bed\",\"bedId\":\"A-303-A\"}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BED_NOT_AVAILABLE"));
        record Bed(long id, String room) {
        }
        Bed bed = jdbc.sql("""
                SELECT b.id, r.code FROM inv_bed b JOIN inv_room r ON r.id = b.room_id
                WHERE r.code LIKE 'A-%' AND r.code <> 'A-303' AND b.status = 'IN_SERVICE'
                  AND NOT EXISTS (SELECT 1 FROM asg_allocation a WHERE a.bed_id = b.id AND a.status = 'ACTIVE')
                ORDER BY b.id DESC LIMIT 1
                """).query((rs, i) -> new Bed(rs.getLong(1), rs.getString(2))).single();
        act(code, "{\"action\":\"temporary-bed\",\"bedId\":\"" + bed.id() + "\"}").andExpect(status().isNoContent());
        assertThat(stay.roomOf(bearer(mvc, student(3)))).isEqualTo(bed.room());

        String closed = escalatedRoomChange(4, "A-304");
        jdbc.sql("UPDATE req_room_change SET status = 'CANCELLED' WHERE code = :c").param("c", closed).update();
        act(closed, "{\"action\":\"reassign\",\"assigneeId\":\"%d\"}".formatted(a1)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REQUEST_CLOSED"));
    }

    /** TC-REQ-514: a swap invitation is answered once, in time, with an answer; a rejection without a reason says who. */
    @Test
    void swapAnswers() throws Exception {
        renewal.resident(8, "A-401", "A");
        renewal.resident(9, "A-402", "A");
        renewals.openDue();
        String from = bearer(mvc, student(8));
        String to = bearer(mvc, student(9));
        String declined = invite(from);
        stay.postJson("/swap-invitations/" + declined + "/respond", to, "{}").andExpect(status().isBadRequest());
        stay.postJson("/swap-invitations/" + declined + "/respond", to, "{\"accept\":false}").andExpect(status().isNoContent());
        stay.postJson("/swap-invitations/" + declined + "/respond", to, "{\"accept\":true}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INVITATION_CLOSED"));

        fresh();
        String late = invite(from);
        jdbc.sql("UPDATE req_swap SET expires_at = now() - interval '1 minute' WHERE status = 'INVITED'")
                .update();
        stay.postJson("/swap-invitations/" + late + "/respond", to, "{\"accept\":true}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INVITATION_CLOSED"));
        jdbc.sql("UPDATE req_swap SET status = 'EXPIRED' WHERE status = 'INVITED'").update();

        fresh();
        String rejected = invite(from);
        stay.postJson("/swap-invitations/" + rejected + "/respond", to, "{\"accept\":true}").andExpect(status().isNoContent());
        renewal.closeFiling();
        stay.postJson("/swaps/" + rejected + "/decision", bearer(mvc, STAFF_A), "{\"decision\":\"Maybe\"}")
                .andExpect(status().isBadRequest());
        stay.postJson("/swaps/" + rejected + "/decision", bearer(mvc, STAFF_A), "{\"decision\":\"Rejected\",\"reason\":\" \"}")
                .andExpect(status().isNoContent());
        assertThat(reason()).isEqualTo("Rejected by Staff");

        renewal.milestone("requests_close_at", "2 days");
        fresh();
        String byManager = invite(from);
        stay.postJson("/swap-invitations/" + byManager + "/respond", to, "{\"accept\":true}").andExpect(status().isNoContent());
        renewal.closeFiling();
        stay.postJson("/swaps/" + byManager + "/decision", manager, "{\"decision\":\"Rejected\"}")
                .andExpect(status().isNoContent());
        assertThat(reason()).isEqualTo("Rejected by a Manager");
    }

    /** TC-REQ-515: the reason of a bulk decision has the limit of the narrowest request it is kept with. */
    @Test
    void bulkDecisionReasonLimit() throws Exception {
        stay.postJson("/next-term-requests/decision", manager,
                "{\"items\":[{\"kind\":\"swap\",\"id\":\"SW-1\"}],\"decision\":\"Rejected\",\"reason\":\"%s\"}"
                        .formatted("x".repeat(501)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.details.fields.reason").exists());
    }

    /** One swap invitation per sender and Term: each step of a test starts again without the earlier one. */
    private void fresh() {
        jdbc.sql("DELETE FROM req_swap WHERE term_id = :t").param("t", renewal.nextTermId()).update();
    }

    private String invite(String from) throws Exception {
        return JsonPath.read(stay.postJson("/swaps", from, "{\"studentCode\":\"SE190009\"}")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.id");
    }

    private String reason() {
        return jdbc.sql("SELECT decision_reason FROM req_swap WHERE status = 'REJECTED' ORDER BY id DESC LIMIT 1")
                .query(String.class).single();
    }
}
