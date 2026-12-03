package vn.fpt.campusstay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.fpt.campusstay.TestAuth.ADMIN;
import static vn.fpt.campusstay.TestAuth.bearer;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import vn.fpt.campusstay.config.DemoClock;
import vn.fpt.campusstay.service.setting.DemoClockLoader;

/** A server without the demo tools: the clock never moves (spec "demo clock", anti-goal A1). */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(PostgresTestcontainer.class)
class DemoClockOffIT {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DemoClock demoClock;

    @Autowired
    DemoClockLoader loader;

    /** TC-CFG-612: the clock endpoints refuse, and an offset left in the database is cleared at start. */
    @Test
    void toolsOffRefusesAndClearsOffset() throws Exception {
        String admin = bearer(mvc, ADMIN);
        mvc.perform(get("/admin/demo/clock").header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("DEMO_TOOLS_OFF"))
                .andExpect(header().doesNotExist("X-Demo-Offset"));
        jdbc.sql("UPDATE sys_demo_clock SET offset_seconds = 86400").update();
        loader.load();
        assertThat(demoClock.offset()).isEqualTo(Duration.ZERO);
        assertThat(jdbc.sql("SELECT offset_seconds FROM sys_demo_clock").query(Long.class).single()).isZero();
    }
}
