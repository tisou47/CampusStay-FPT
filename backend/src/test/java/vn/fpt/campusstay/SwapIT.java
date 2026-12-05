package vn.fpt.campusstay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import vn.fpt.campusstay.service.assignment.RenewalService;
import vn.fpt.campusstay.service.request.SwapService;

/**
 * Next-Term Bed swaps (spec §6.10, spec 2026-12-05 §3.3): direct invitations between M2 and M3, one sent per student
 * and Term, cancelled by the sender until M3, one accepted per student; Staff decide from M3 and a Manager decides last
 * across Blocks; the two next-Term Beds change hands and each student pays the next Term's price of the Bed they get,
 * with no price difference, charge or credit (TC-REQ-010…012, TC-REQ-520…524).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(PostgresTestcontainer.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SwapIT {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    RenewalService renewals;

    @Autowired
    SwapService swaps;

    ApplyFlow flow;
    StayFlow stay;
    RenewalFlow renewal;
    long next;

    @BeforeEach
    void openTerm() {
        flow = new ApplyFlow(mvc, jdbc);
        stay = new StayFlow(mvc, jdbc, flow, flow.openTerm());
        renewal = new RenewalFlow(jdbc, stay);
        next = renewal.openNextTerm();
        renewal.reset();
    }

    private ResultActions getAs(String path, String auth) throws Exception {
        return mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, auth));
    }

    private String invite(String from, String code) throws Exception {
        return JsonPath.read(stay.postJson("/swaps", from, "{\"studentCode\":\"%s\"}".formatted(code))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.id");
    }

    private ResultActions queue(String auth, String status) throws Exception {
        return mvc.perform(get("/swaps").param("termId", String.valueOf(next)).param("status", status)
                .header(HttpHeaders.AUTHORIZATION, auth));
    }

    private ResultActions respond(String id, String auth, boolean accept) throws Exception {
        return stay.postJson("/swap-invitations/" + id + "/respond", auth, "{\"accept\":%s}".formatted(accept));
    }

    /** The status label of the student's request {@code id} on their requests screen. */
    private String statusOf(String auth, String id) throws Exception {
        java.util.List<String> found = JsonPath.read(getAs("/students/me/requests?kind=room-changes", auth).andReturn()
                .getResponse().getContentAsString(), "$.items[?(@.id == '" + id + "')].status");
        return found.isEmpty() ? null : found.get(0);
    }

    /** The student's Room in the next Term. */
    private String nextRoom(String auth) throws Exception {
        return JsonPath.read(getAs("/students/me/allocation", auth).andReturn().getResponse().getContentAsString(),
                "$.nextTerm.room");
    }

    /**
     * TC-REQ-010: a direct swap of next-Term Beds: the partner accepts, Staff check and approve, the two next-Term
     * Allocations exchange Beds while both students stay where they live this Term.
     */
    @Test
    void directSwap() throws Exception {
        renewal.resident(8, "A-401", "A");
        renewal.resident(9, "A-402", "A");
        renewals.openDue();
        String a = bearer(mvc, student(8));
        String b = bearer(mvc, student(9));
        stay.postJson("/swaps", a, "{\"studentCode\":\"SE190099\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.fields.studentCode").value("This student cannot swap with you."));
        String id = invite(a, "SE190009");
        assertThat(id).startsWith("SW-");
        stay.postJson("/swaps", a, "{\"studentCode\":\"SE190009\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALREADY_FILED"));

        getAs("/swap-invitations/" + id, b)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("Invited"))
                .andExpect(jsonPath("$.termName").value(RenewalFlow.NEXT_NAME))
                .andExpect(jsonPath("$.give.room").value("A-402"))
                .andExpect(jsonPath("$.get.room").value("A-401"))
                .andExpect(jsonPath("$.get.termPrice").value(renewal.nextPrice("2-bed", "Standard")))
                .andExpect(jsonPath("$.priceDifference").doesNotExist());
        getAs("/students/me/requests?kind=room-changes", b)
                .andExpect(jsonPath("$.items[0].typeLabel").value("Swap"))
                .andExpect(jsonPath("$.items[0].invitationId").value(id));
        getAs("/notifications", b).andExpect(jsonPath("$.items[0].title").value("Swap request"));
        getAs("/swap-invitations/" + id, bearer(mvc, student(10))).andExpect(status().isNotFound());
        stay.postJson("/swap-invitations/" + id + "/respond", a, "{\"accept\":true}").andExpect(status().isNotFound());
        stay.postJson("/swap-invitations/" + id + "/respond", b, "{\"accept\":true}").andExpect(status().isNoContent());

        String staff = bearer(mvc, STAFF_A);
        renewal.closeFiling();
        queue(staff, "Waiting for Staff")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(id))
                .andExpect(jsonPath("$.items[0].kind").value("Direct"))
                .andExpect(jsonPath("$.items[0].a.room").value("A-401"))
                .andExpect(jsonPath("$.items[0].b.studentCode").value("SE190009"))
                .andExpect(jsonPath("$.items[0].checks[*].passed", everyItem(is(true))));
        stay.postJson("/swaps/" + id + "/decision", staff, "{\"decision\":\"Approved\"}").andExpect(status().isNoContent());
        assertThat(nextRoom(a)).isEqualTo("A-402");
        assertThat(nextRoom(b)).isEqualTo("A-401");
        assertThat(stay.roomOf(a)).isEqualTo("A-401");
        assertThat(jdbc.sql("SELECT count(*) FROM bil_invoice").query(Long.class).single()).isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM bil_refund").query(Long.class).single()).isZero();
        getAs("/notifications", a).andExpect(jsonPath("$.items[0].title").value("Swap update"));
        queue(staff, "Approved").andExpect(jsonPath("$.items[0].decision.by").isString());
        stay.postJson("/swaps/" + id + "/decision", staff, "{\"decision\":\"Approved\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALREADY_DECIDED"));
    }

    /** TC-REQ-011: the swap board is gone (spec 2026-12-05 R4): its endpoints no longer exist. */
    @Test
    void noSwapBoard() throws Exception {
        renewal.resident(11, "A-403", "A");
        renewals.openDue();
        String student = bearer(mvc, student(11));
        getAs("/swap-board", student).andExpect(status().is4xxClientError());
        stay.postJson("/swap-board/posts/1/request", student, "{}").andExpect(status().is4xxClientError());
        assertThat(jdbc.sql("SELECT count(*) FROM information_schema.tables WHERE table_name = 'req_swap_post'")
                .query(Long.class).single()).isZero();
    }

    /**
     * TC-REQ-012: a swap across Blocks goes from Staff to a Manager, who decides it last; once filing closed and the
     * next-Term fees are issued no swap is carried out any more.
     */
    @Test
    void crossBlockGoesToManager() throws Exception {
        renewal.resident(13, "A-404", "A");
        renewal.resident(14, "A-502", "A");
        renewals.openDue();
        String id = invite(bearer(mvc, student(13)), "SE190014");
        stay.postJson("/swap-invitations/" + id + "/respond", bearer(mvc, student(14)), "{\"accept\":true}")
                .andExpect(status().isNoContent());
        // The seed has one Block per gender, so mark this swap as crossing Blocks.
        jdbc.sql("UPDATE req_swap SET cross_block = TRUE WHERE id = :id")
                .param("id", Long.parseLong(id.substring("SW-".length()))).update();

        String staff = bearer(mvc, STAFF_A);
        renewal.closeFiling();
        stay.postJson("/swaps/" + id + "/decision", bearer(mvc, TestAuth.STAFF_B2), "{\"decision\":\"Approved\"}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("BLOCK_OUT_OF_SCOPE"));
        stay.postJson("/swaps/" + id + "/decision", staff, "{\"decision\":\"Approved\"}").andExpect(status().isNoContent());
        queue(staff, "To Manager").andExpect(jsonPath("$.items[0].id").value(id));
        stay.postJson("/swaps/" + id + "/decision", staff, "{\"decision\":\"Approved\"}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MANAGER_DECIDES"));
        jdbc.sql("UPDATE asg_renewal SET fees_issued_at = now(), fees_issued_by = (SELECT id FROM auth_user WHERE email = :m)")
                .param("m", MANAGER_A).update();
        stay.postJson("/swaps/" + id + "/decision", bearer(mvc, MANAGER_A), "{\"decision\":\"Approved\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FEES_ISSUED"));
        stay.postJson("/swaps/" + id + "/decision", bearer(mvc, MANAGER_A), "{\"decision\":\"Rejected\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FEES_ISSUED"));
        jdbc.sql("UPDATE asg_renewal SET fees_issued_at = NULL, fees_issued_by = NULL").update();
        stay.postJson("/swaps/" + id + "/decision", bearer(mvc, MANAGER_A), "{\"decision\":\"Rejected\"}")
                .andExpect(status().isNoContent());
        queue(staff, "Rejected")
                .andExpect(jsonPath("$.items[0].decision.reason").value("Rejected by a Manager"));
        assertThat(nextRoom(bearer(mvc, student(13)))).isEqualTo("A-404");
    }

    /**
     * TC-REQ-520: each student sends one swap invitation per Term, whatever becomes of it: after a declined one a new
     * invitation is refused (spec 2026-12-05 §3.3).
     */
    @Test
    void oneInvitationPerTerm() throws Exception {
        renewal.resident(1, "A-405", "A");
        renewal.resident(2, "A-406", "A");
        renewal.resident(3, "A-407", "A");
        renewals.openDue();
        String a = bearer(mvc, student(1));
        String id = invite(a, "SE190002");
        respond(id, bearer(mvc, student(2)), false).andExpect(status().isNoContent());
        stay.postJson("/swaps", a, "{\"studentCode\":\"SE190003\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALREADY_FILED"));
        // Receiving has no limit: student 2 may still be invited by someone else.
        invite(bearer(mvc, student(3)), "SE190002");
    }

    /**
     * TC-REQ-521: the sender cancels an invitation before and after it was accepted, until M3; a cancelled invitation
     * counts as their one of the Term; the invitee cannot cancel it; after M3 nobody can.
     */
    @Test
    void senderCancelsUntilM3() throws Exception {
        renewal.resident(1, "A-405", "A");
        renewal.resident(2, "A-406", "A");
        renewal.resident(3, "A-407", "A");
        renewal.resident(4, "A-408", "A");
        renewals.openDue();
        String a = bearer(mvc, student(1));
        String b = bearer(mvc, student(2));
        String first = invite(a, "SE190002");
        stay.postJson("/swaps/" + first + "/cancel", b, "{}").andExpect(status().isNotFound());
        getAs("/students/me/requests?kind=room-changes", a).andExpect(jsonPath("$.items[0].canChange").value(true));
        stay.postJson("/swaps/" + first + "/cancel", a, "{}").andExpect(status().isNoContent());
        assertThat(statusOf(a, first)).isEqualTo("Cancelled");
        respond(first, b, true).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INVITATION_CLOSED"));
        stay.postJson("/swaps", a, "{\"studentCode\":\"SE190003\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALREADY_FILED"));

        String c = bearer(mvc, student(3));
        String accepted = invite(c, "SE190004");
        respond(accepted, bearer(mvc, student(4)), true).andExpect(status().isNoContent());
        stay.postJson("/swaps/" + accepted + "/cancel", c, "{}").andExpect(status().isNoContent());
        assertThat(statusOf(c, accepted)).isEqualTo("Cancelled");
        queue(bearer(mvc, STAFF_A), "Waiting for Staff").andExpect(jsonPath("$.total").value(0));

        String late = invite(b, "SE190001");
        renewal.closeFiling();
        stay.postJson("/swaps/" + late + "/cancel", b, "{}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NOT_EDITABLE"));
    }

    /**
     * TC-REQ-522: a student invited several times accepts one (spec §9 E): the other invitations to them close and the
     * invitation they sent is cancelled; a second acceptance is refused.
     */
    @Test
    void acceptingOneClosesTheOthers() throws Exception {
        renewal.resident(1, "A-405", "A");
        renewal.resident(2, "A-406", "A");
        renewal.resident(3, "A-407", "A");
        renewal.resident(4, "A-408", "A");
        renewals.openDue();
        String c = bearer(mvc, student(3));
        String fromA = invite(bearer(mvc, student(1)), "SE190003");
        String fromB = invite(bearer(mvc, student(2)), "SE190003");
        String own = invite(c, "SE190004");
        respond(fromA, c, true).andExpect(status().isNoContent());
        assertThat(statusOf(c, fromA)).isEqualTo("Waiting for Staff");
        assertThat(statusOf(c, fromB)).isEqualTo("Cancelled");
        assertThat(statusOf(c, own)).isEqualTo("Cancelled");
        respond(fromB, c, true).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INVITATION_CLOSED"));
    }

    /**
     * TC-REQ-523: an invitation stays open until M3 and expires then; a swap is decided only from M3 (DECISIONS_NOT_OPEN
     * before), approval or rejection alike.
     */
    @Test
    void expiresAtM3AndDecidedFromM3() throws Exception {
        renewal.resident(1, "A-405", "A");
        renewal.resident(2, "A-406", "A");
        renewal.resident(3, "A-407", "A");
        renewal.resident(4, "A-408", "A");
        renewals.openDue();
        String agreed = invite(bearer(mvc, student(1)), "SE190002");
        respond(agreed, bearer(mvc, student(2)), true).andExpect(status().isNoContent());
        String waiting = invite(bearer(mvc, student(3)), "SE190004");
        assertThat(jdbc.sql("""
                SELECT s.expires_at = t.requests_close_at FROM req_swap s JOIN cfg_term t ON t.id = s.term_id
                WHERE s.id = :id
                """).param("id", Long.parseLong(waiting.substring(3))).query(Boolean.class).single()).isTrue();
        String staff = bearer(mvc, STAFF_A);
        for (String d : new String[] { "Approved", "Rejected" }) {
            stay.postJson("/swaps/" + agreed + "/decision", staff, "{\"decision\":\"%s\"}".formatted(d))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("DECISIONS_NOT_OPEN"));
        }
        renewal.closeFiling();
        jdbc.sql("UPDATE req_swap SET expires_at = now() - interval '1 minute' WHERE id = :id")
                .param("id", Long.parseLong(waiting.substring(3))).update();
        assertThat(swaps.expire()).isPositive();
        assertThat(statusOf(bearer(mvc, student(3)), waiting)).isEqualTo("Expired");
        stay.postJson("/swaps/" + agreed + "/decision", staff, "{\"decision\":\"Approved\"}")
                .andExpect(status().isNoContent());
    }

    /**
     * TC-REQ-524: one kind at a time (spec §9 D): with a room change filed a student cannot send or accept a swap, and
     * with a swap sent they cannot file a room change; receiving stays open.
     */
    @Test
    void roomChangeOrSwapNeverBoth() throws Exception {
        renewal.resident(1, "A-405", "A");
        renewal.resident(2, "A-406", "A");
        renewal.resident(3, "A-407", "A");
        renewals.openDue();
        String a = bearer(mvc, student(1));
        String b = bearer(mvc, student(2));
        stay.postJson("/room-changes", a, "{\"kind\":\"same\",\"reason\":\"Health\"}").andExpect(status().isOk());
        stay.postJson("/swaps", a, "{\"studentCode\":\"SE190002\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALREADY_FILED"));
        String toA = invite(b, "SE190001");
        respond(toA, a, true).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ALREADY_FILED"));
        stay.postJson("/room-changes", b, "{\"kind\":\"same\",\"reason\":\"Health\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALREADY_FILED"));
        getAs("/room-changes/options", b).andExpect(jsonPath("$.canAsk").value(false));
    }
}
