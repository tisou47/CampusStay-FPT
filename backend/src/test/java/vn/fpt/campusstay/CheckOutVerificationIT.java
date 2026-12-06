package vn.fpt.campusstay;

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
}
