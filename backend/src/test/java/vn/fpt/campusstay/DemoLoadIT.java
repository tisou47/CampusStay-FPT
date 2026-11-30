package vn.fpt.campusstay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.fpt.campusstay.TestAuth.ADMIN;
import static vn.fpt.campusstay.TestAuth.bearer;

import java.util.Map;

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
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.jayway.jsonpath.JsonPath;

import vn.fpt.campusstay.service.setting.DemoLoadProgress;

/**
 * A stage load runs in the background and shows its steps (production: a long request on a small database left the
 * page waiting, then the database cleaning up after it took every connection). Stage 0 only clears, so it runs on the
 * test seed once the four base accounts the reset checks for exist; it empties the business data (DirtiesContext).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(PostgresTestcontainer.class)
@TestPropertySource(properties = "campusstay.demo.tools=true")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class DemoLoadIT {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DemoLoadProgress progress;

    @BeforeEach
    void baseAccounts() {
        for (String[] a : new String[][] { { "manager01@fpt.edu.vn", "MANAGER" }, { "staffa01@fpt.edu.vn", "STAFF" },
                { "se210001@fpt.edu.vn", "STUDENT" }, { "se220006@fpt.edu.vn", "STUDENT" } }) {
            jdbc.sql("""
                    INSERT INTO auth_user (email, display_name, role, demo) VALUES (:email, 'Base account', :role, TRUE)
                    ON CONFLICT DO NOTHING
                    """).param("email", a[0]).param("role", a[1]).update();
        }
    }

    private ResultActions post(String path, String body) throws Exception {
        return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path)
                .header(HttpHeaders.AUTHORIZATION, bearer(mvc, ADMIN)).contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    /** TC-CFG-641: a stage loads in the background (202): the clock shows each step, then the counts; it is audited. */
    @Test
    void stageLoadsInTheBackground() throws Exception {
        post("/admin/demo/reset", "{\"stage\":\"0\",\"confirm\":\"RESET\"}")
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.stage").value("0"));
        Map<String, Object> load = DemoJumps.awaitLoad(mvc, bearer(mvc, ADMIN));
        assertThat(load.get("ok")).isEqualTo(true);
        assertThat(load.get("step")).isEqualTo(load.get("steps"));
        assertThat(load.get("label")).isEqualTo("Cleaning up the database");
        assertThat(JsonPath.<Integer>read(load, "$.counts.terms")).isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM cfg_term").query(Long.class).single()).isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM shared_audit_log WHERE action = 'DEMO_DATA_RESET' AND object_id = '0'")
                .query(Long.class).single()).isOne();
    }

    /** TC-CFG-642: while a stage loads, another load and a jump of the clock are refused (409 DEMO_RESET_RUNNING). */
    @Test
    void nothingStartsWhileAStageLoads() throws Exception {
        assertThat(progress.start("A", 3)).isTrue();
        try {
            post("/admin/demo/reset", "{\"stage\":\"A\",\"confirm\":\"RESET\"}")
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("DEMO_RESET_RUNNING"));
            post("/admin/demo/clock", "{\"to\":\"+1h\",\"confirm\":\"TUA\"}")
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("DEMO_RESET_RUNNING"));
        } finally {
            progress.fail("test");
        }
    }
}
