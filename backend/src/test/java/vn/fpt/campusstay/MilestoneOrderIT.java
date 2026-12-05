package vn.fpt.campusstay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.fpt.campusstay.TestAuth.MANAGER_A;
import static vn.fpt.campusstay.TestAuth.bearer;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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

import com.jayway.jsonpath.JsonPath;

/** Milestones of a Term come in order and late or early work has one outcome (R8, R15, R18; TC-CFG-040…042). */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(PostgresTestcontainer.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class MilestoneOrderIT {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    ApplyFlow flow;
    StayFlow stay;
    String manager;

    @BeforeEach
    void setUp() throws Exception {
        flow = new ApplyFlow(mvc, jdbc);
        stay = new StayFlow(mvc, jdbc, flow, flow.openTerm());
        manager = bearer(mvc, MANAGER_A);
    }

    private static String at(long days) {
        return "\"" + Instant.now().plus(days, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS) + "\"";
    }

    /** TC-CFG-040: the wizard refuses milestones in an impossible order, on the field to change (R18). */
    @ParameterizedTest
    @CsvSource({ "30, 33, 37, 10, 2033-04-29, balanceDueAt, The Balance is due after Round 2 results come out.",
            "30, 33, 37, 36, 2033-04-29, balanceDueAt, The Balance is due after Round 2 results come out.",
            "30, 33, 37, 5000, 2033-04-29, balanceDueAt, The Balance is due by the first Check-in day.",
            "30, 33, 37, 40, 2033-01-10, checkOutBy, The Check-out deadline is from the last day of the stay to 14 days after it.",
            "30, 33, 37, 40, 2033-05-20, checkOutBy, The Check-out deadline is from the last day of the stay to 14 days after it.",
            "4000, 4003, 4006, 4010, 2033-04-29, resultsPublishedAt, Results come out by the first Check-in day.",
            "30, 33, 4006, 4010, 2033-04-29, round2ResultsBy, Round 2 results come out by the first Check-in day.",
            "26, 33, 37, 40, 2033-04-29, resultsPublishedAt, 'Results come out after the last Deposit can be paid:"
                    + " registration close plus the Deposit payment window.'",
            "30, 29, 37, 40, 2033-04-29, round2ClosesAt, Round 2 registration closes after Round 1 results are due"
                    + " (Round 2 opens then).",
            "30, 33, 34, 40, 2033-04-29, round2ResultsBy, Round 2 results come out after Round 2 registration closes"
                    + " and the last Deposit can be paid.",
            "30, 33, 37, 40, 2033-04-29, ," })
    void milestonesInOrder(int results, int round2Closes, int round2Results, int balance, String checkOutBy,
            String field, String message) throws Exception {
        String admin = bearer(mvc, TestAuth.ADMIN);
        String id = JsonPath.read(stay.postJson("/admin/terms/drafts", admin,
                "{\"name\":\"Spring 2033 %s\",\"stayStart\":\"2033-01-06\",\"stayEnd\":\"2033-04-28\"}"
                        .formatted(results + "-" + round2Closes + "-" + round2Results + "-" + balance + "-" + checkOutBy))
                .andReturn().getResponse().getContentAsString(), "$.id");
        ResultActions saved = mvc.perform(put("/admin/terms/" + id + "/wizard/timeline")
                .header(HttpHeaders.AUTHORIZATION, admin).contentType(MediaType.APPLICATION_JSON).content("""
                        {"timeline":{"registrationOpensAt":%s,"registrationClosesAt":%s,"resultsPublishedAt":%s,
                         "round2ClosesAt":%s,"round2ResultsBy":%s,
                         "roommateHours":48,"depositHours":72,"balanceDueAt":%s,"checkInStart":"2033-01-02",
                         "checkInEnd":"2033-01-05","checkOutBy":"%s"}}"""
                        .formatted(at(-1), at(25), at(results), at(round2Closes), at(round2Results), at(balance),
                                checkOutBy)));
        if (field == null) {
            saved.andExpect(status().isOk());
        } else {
            saved.andExpect(status().isBadRequest()).andExpect(jsonPath("$.details.fields." + field).value(message));
        }
    }

    /** TC-CFG-648: an Application can be Not placed and belong to Round 2 (two-round assignment, V177). */
    @Test
    void notPlacedIsAStatusWithARound() throws Exception {
        String auth = bearer(mvc, StayFlow.student(14));
        ApplyFlow.Applied app = flow.apply(auth, "2-bed", "Standard", "{\"mode\":\"auto\"}");
        jdbc.sql("UPDATE app_application SET status = 'NOT_PLACED', round = 2 WHERE code = :c").param("c", app.id())
                .update();
        assertThat(jdbc.sql("SELECT round FROM app_application WHERE code = :c").param("c", app.id())
                .query(Integer.class).single()).isEqualTo(2);
        assertThat(vn.fpt.campusstay.repository.application.ApplicationStore.label("NOT_PLACED")).isEqualTo("Not placed");
    }

    /** TC-CFG-649: a Term is not ready without its Round-2 milestones (two-round assignment). */
    @Test
    void round2MilestonesRequiredToPublish() throws Exception {
        String admin = bearer(mvc, TestAuth.ADMIN);
        String id = JsonPath.read(stay.postJson("/admin/terms/drafts", admin,
                "{\"name\":\"Spring 2034 R2\",\"stayStart\":\"2034-01-06\",\"stayEnd\":\"2034-04-28\"}")
                .andReturn().getResponse().getContentAsString(), "$.id");
        mvc.perform(put("/admin/terms/" + id + "/wizard/timeline")
                .header(HttpHeaders.AUTHORIZATION, admin).contentType(MediaType.APPLICATION_JSON).content("""
                        {"timeline":{"registrationOpensAt":%s,"registrationClosesAt":%s,"resultsPublishedAt":%s,
                         "roommateHours":48,"depositHours":72,"balanceDueAt":%s,"checkInStart":"2034-01-02",
                         "checkInEnd":"2034-01-05","checkOutBy":"2034-04-29"}}""".formatted(at(-1), at(25), at(30), at(40))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.fields.round2ClosesAt").value("Enter when Round 2 registration closes."))
                .andExpect(jsonPath("$.details.fields.round2ResultsBy").value("Enter when Round 2 results come out."));
    }
}
