package vn.fpt.campusstay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.fpt.campusstay.TestAuth.ADMIN;
import static vn.fpt.campusstay.TestAuth.bearer;

import java.time.Duration;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import vn.fpt.campusstay.config.DemoClock;
import vn.fpt.campusstay.service.setting.DemoClockLoader;

/** The demo clock on a demo server ({@code DEMO_TOOLS=true}): spec "demo clock". */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(PostgresTestcontainer.class)
@org.springframework.test.annotation.DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
@TestPropertySource(properties = "campusstay.demo.tools=true")
class DemoClockIT {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DemoClock demoClock;

    @Autowired
    DemoClockLoader loader;

    @AfterEach
    void backToRealTime() {
        jdbc.sql("UPDATE sys_demo_clock SET offset_seconds = 0").update();
        demoClock.apply(Duration.ZERO);
    }

    /** TC-CFG-601: a session opened before a 30-day jump still works (sessions keep real time). */
    @Test
    void sessionSurvivesThirtyDayOffset() throws Exception {
        String admin = bearer(mvc, ADMIN);
        demoClock.apply(Duration.ofDays(30));
        mvc.perform(get("/auth/me").header(HttpHeaders.AUTHORIZATION, admin)).andExpect(status().isOk());
    }

    /** TC-CFG-602: the offset stored in sys_demo_clock is read again when the server starts. */
    @Test
    void offsetSurvivesRestart() {
        jdbc.sql("UPDATE sys_demo_clock SET offset_seconds = 86400").update();
        loader.load();
        assertThat(demoClock.offset()).isEqualTo(Duration.ofDays(1));
    }
}
