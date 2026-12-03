package vn.fpt.campusstay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.fpt.campusstay.TestAuth.bearer;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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

/**
 * The whole base data carried through every milestone by the jobs alone (plan 2026-12, package 3): nobody decides,
 * pays or confirms anything in time, and still no Bed has two people, no money is without an owner, nothing stays open
 * after the milestone that closes it, and no job fails.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(PostgresTestcontainer.class)
@TestPropertySource(properties = { "campusstay.demo.tools=true",
        "spring.flyway.locations=classpath:db/migration,classpath:db/seed" })
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class LifecycleIT {

    /** Each must return no row, at any time. */
    private static final Map<String, String> ALWAYS = new LinkedHashMap<>();
    static {
        ALWAYS.put("one person lives in a Bed", """
                SELECT bed_id::text FROM asg_allocation WHERE status = 'ACTIVE' AND resident_at IS NOT NULL
                GROUP BY bed_id HAVING count(DISTINCT student_id) > 1
                """);
        ALWAYS.put("a paid Term fee or Balance has its Bed, or its refund", """
                SELECT i.code FROM bil_invoice i JOIN asg_allocation a ON a.id = i.allocation_id
                WHERE i.status = 'PAID' AND i.type IN ('TERM_FEE', 'BALANCE') AND a.status = 'CANCELLED'
                  AND a.resident_at IS NULL AND NOT EXISTS (SELECT 1 FROM bil_refund r WHERE r.invoice_id = i.id)
                """);
        ALWAYS.put("nobody is refunded more than they paid", """
                SELECT i.code FROM bil_invoice i JOIN bil_refund r ON r.invoice_id = i.id AND r.status <> 'REJECTED'
                WHERE i.status = 'PAID' GROUP BY i.id, i.code, i.amount HAVING sum(r.amount) > i.amount
                """);
        ALWAYS.put("a cancelled Bed owes nothing", """
                SELECT i.code FROM bil_invoice i JOIN asg_allocation a ON a.id = i.allocation_id
                WHERE i.status IN ('UNPAID', 'OVERDUE') AND i.type IN ('TERM_FEE', 'BALANCE') AND a.status = 'CANCELLED'
                """);
        ALWAYS.put("a paid Deposit has its Application, its Bed, or its refund", """
                SELECT i.code FROM bil_invoice i JOIN app_application p ON p.id = i.application_id
                WHERE i.status = 'PAID' AND i.type = 'DEPOSIT' AND p.status IN ('REJECTED', 'EXPIRED')
                  AND NOT EXISTS (SELECT 1 FROM bil_refund r WHERE r.invoice_id = i.id)
                """);
        ALWAYS.put("nobody waits for a decision once check-in has started", """
                SELECT p.code FROM app_application p JOIN cfg_term t ON t.id = p.term_id
                WHERE p.status IN ('SUBMITTED', 'UNDER_REVIEW', 'APPROVED', 'WAITLISTED')
                  AND t.check_in_start < CAST(app_now() AT TIME ZONE 'Asia/Ho_Chi_Minh' AS date)
                """);
        ALWAYS.put("no unpaid Application outlives its Deposit window", """
                SELECT p.code FROM app_application p JOIN bil_invoice i ON i.application_id = p.id AND i.type = 'DEPOSIT'
                WHERE p.status = 'AWAITING_DEPOSIT' AND i.status = 'UNPAID' AND i.due_at < app_now() - interval '1 hour'
                """);
        ALWAYS.put("nobody keeps a Bed past the deadline of an unpaid fee or Balance", """
                SELECT a.id::text FROM asg_allocation a
                WHERE a.status = 'ACTIVE' AND a.resident_at IS NULL
                  AND EXISTS (SELECT 1 FROM bil_invoice i WHERE i.allocation_id = a.id
                              AND i.type IN ('TERM_FEE', 'BALANCE') AND i.status IN ('UNPAID', 'OVERDUE')
                              AND i.due_at < app_now() - interval '1 hour')
                """);
        ALWAYS.put("no job fails", "SELECT job || ' ' || coalesce(error_class, '') FROM sys_job_run WHERE ok = FALSE");
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    private String admin;

    private String postJson(String path, String body) throws Exception {
        return mvc.perform(post(path).header(HttpHeaders.AUTHORIZATION, admin).contentType(MediaType.APPLICATION_JSON)
                .content(body)).andExpect(status().isAccepted()).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
    }

    private void waitFor(String what, java.util.concurrent.Callable<Boolean> done) throws Exception {
        long deadline = System.currentTimeMillis() + 600_000;
        while (!done.call()) {
            assertThat(System.currentTimeMillis()).as(what).isLessThan(deadline);
            Thread.sleep(500);
        }
    }

    private List<String> broken(String at) {
        List<String> found = new ArrayList<>();
        ALWAYS.forEach((rule, sql) -> {
            List<String> rows = jdbc.sql(sql).query(String.class).list();
            if (!rows.isEmpty()) {
                found.add(at + ": " + rule + " — " + rows.size() + ", e.g. " + rows.subList(0, Math.min(3, rows.size())));
            }
        });
        return found;
    }

    /** TC-REG-720, 721: from the open registration (A) and from the next-Term fees (B), to the last milestone. */
    @ParameterizedTest
    @ValueSource(strings = { "A", "B" })
    void rulesHoldAtEveryMilestone(String stage) throws Exception {
        admin = bearer(mvc, "admin01@fpt.edu.vn", "123");
        jdbc.sql("DELETE FROM sys_job_run").update();
        postJson("/admin/demo/reset", "{\"stage\":\"" + stage + "\",\"confirm\":\"RESET\"}");
        waitFor("stage " + stage, () -> {
            Map<String, Object> load = JsonPath.read(DemoJumps.clockStatus(mvc, admin), "$.load");
            return load != null && load.get("finishedAt") != null;
        });
        assertThat((Object) JsonPath.read(DemoJumps.clockStatus(mvc, admin), "$.load.ok")).isEqualTo(true);
        List<String> found = new ArrayList<>(broken("stage " + stage));
        while (true) {
            String clock = DemoJumps.clockStatus(mvc, admin);
            Instant now = Instant.parse(JsonPath.read(clock, "$.demoNow"));
            List<Map<String, Object>> ahead = JsonPath.<List<Map<String, Object>>>read(clock, "$.milestones[*]").stream()
                    .filter(m -> Instant.parse((String) m.get("at")).isAfter(now)).toList();
            if (ahead.isEmpty()) {
                break;
            }
            Map<String, Object> to = ahead.getFirst();
            postJson("/admin/demo/clock", "{\"to\":\"" + to.get("key") + "\",\"confirm\":\"TUA\"}");
            waitFor("jump to " + to, () -> JsonPath.read(DemoJumps.clockStatus(mvc, admin), "$.running") == null);
            found.addAll(broken(stage + " " + to.get("label")));
        }
        assertThat(jdbc.sql("SELECT count(*) FROM sys_job_run WHERE ok").query(Long.class).single()).isPositive();
        assertThat(found).isEmpty();
    }
}
