package vn.fpt.campusstay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.fpt.campusstay.StayFlow.student;
import static vn.fpt.campusstay.TestAuth.MANAGER_A;
import static vn.fpt.campusstay.TestAuth.STAFF_A;
import static vn.fpt.campusstay.TestAuth.STAFF_B2;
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

/**
 * The next-Term requests window (spec §6.10, §6.11, D-04, D-30; spec 2026-12-05): extensions, the end of the stay and
 * Room Class change requests are gone; every open request of the window in one list, decided in bulk
 * (TC-REQ-019…021).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(PostgresTestcontainer.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class NextTermRequestIT {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    RenewalService renewals;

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

    private String id(ResultActions result) throws Exception {
        return JsonPath.read(result.andReturn().getResponse().getContentAsString(), "$.id");
    }

    /**
     * TC-REQ-019: extension and end of stay are gone (spec 2026-12-05 R2, R3): every resident continues at M2, in their
     * Stay's last Term too; the endpoints no longer exist; leaving at the end of the Term = not paying the next-Term fee.
     */
    @Test
    void noExtensionNoEndOfStay() throws Exception {
        renewal.resident(15, "A-401", "A");
        renewals.openDue();
        String fifteen = bearer(mvc, student(15));
        getAs("/students/me/allocation", fifteen)
                .andExpect(jsonPath("$.nextTerm.state").value("Continuing"))
                .andExpect(jsonPath("$.nextTerm.termsLeft").doesNotExist())
                .andExpect(jsonPath("$.stay.committedTerms").doesNotExist());
        stay.postJson("/students/me/stay/extension", fifteen, "{\"terms\":1}").andExpect(status().is4xxClientError());
        stay.postJson("/students/me/stay/end", fifteen, "{\"reason\":\"Moving home.\"}")
                .andExpect(status().is4xxClientError());
        getAs("/stay-requests?termId=" + next, bearer(mvc, STAFF_A)).andExpect(status().is4xxClientError());
        renewal.milestone("requests_close_at", "-1 minute");
        renewals.closeDue();
        assertThat(jdbc.sql("""
                SELECT count(*) FROM asg_allocation WHERE term_id = :t AND status = 'ACTIVE' AND student_id = :s
                """).param("t", next).param("s", stay.userId(student(15))).query(Long.class).single()).isOne();
    }

    /**
     * TC-REQ-020: Room Class change requests are gone (user decision 19/11/2026): students cannot ask for one and Staff
     * cannot list or decide one; a Room's class per Term is set by Managers only.
     */
    @Test
    void noRoomClassChangeRequests() throws Exception {
        renewal.resident(18, "A-306", "A");
        renewals.openDue();
        String student = bearer(mvc, student(18));
        String manager = bearer(mvc, MANAGER_A);
        getAs("/room-class-changes/options", student).andExpect(status().is4xxClientError());
        stay.postJson("/room-class-changes", student, "{\"roomClassId\":\"%s\"}".formatted(flow.roomClassId("Premium")))
                .andExpect(status().is4xxClientError());
        getAs("/room-class-changes?termId=" + next, manager).andExpect(status().is4xxClientError());
        getAs("/next-term-requests?termId=" + next + "&kind=room-class-change", manager)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.fields.kind").value("Choose room-change or swap."));
        getAs("/students/me/requests?kind=room-changes", student)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.counts.consents").doesNotExist());
    }

    /**
     * TC-REQ-021: the requests window in one list (room changes and swaps), oldest first; a bulk decision
     * decides each one in its own transaction and reports those it could not (a kind that does not exist); a bulk
     * rejection needs a reason; Staff of another Block see nothing.
     */
    @Test
    void windowListAndBulk() throws Exception {
        renewal.resident(1, "A-403", "A");
        renewal.resident(2, "A-404", "A");
        renewals.openDue();
        String roomChange = id(stay.postJson("/room-changes", bearer(mvc, student(2)),
                "{\"kind\":\"type\",\"roomTypeId\":\"%s\",\"roomClassId\":\"%s\",\"reason\":\"Price\"}".formatted(
                        flow.roomTypeId("6-bed"), flow.roomClassId("Standard"))).andExpect(status().isOk()));

        String manager = bearer(mvc, MANAGER_A);
        getAs("/next-term-requests?termId=" + next, manager)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[*].kind", hasItem("room-change")))
                .andExpect(jsonPath("$.window.termName").value(RenewalFlow.NEXT_NAME));
        getAs("/next-term-requests?termId=" + next, bearer(mvc, STAFF_B2)).andExpect(jsonPath("$.total").value(0));
        getAs("/renewals/overview?termId=" + next, manager)
                .andExpect(jsonPath("$.requests.roomChanges").value(1));

        renewal.closeFiling();
        String items = "[{\"kind\":\"extension\",\"id\":\"ST-1\"},"
                + "{\"kind\":\"room-change\",\"id\":\"%s\"}]".formatted(roomChange);
        stay.postJson("/next-term-requests/decision", manager, "{\"items\":%s,\"decision\":\"Rejected\"}".formatted(items))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.fields.reason").isString());
        stay.postJson("/next-term-requests/decision", manager, "{\"items\":%s,\"decision\":\"Approved\"}".formatted(items))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.decided").value(1))
                .andExpect(jsonPath("$.failed[0].kind").value("extension"))
                .andExpect(jsonPath("$.failed[0].message").value("Choose room-change or swap."));
        getAs("/students/me/allocation", bearer(mvc, student(2))).andExpect(jsonPath("$.nextTerm.roomTypeName").value("6-bed"));
        getAs("/renewals/overview?termId=" + next, manager).andExpect(jsonPath("$.requests").isEmpty());
    }
}
