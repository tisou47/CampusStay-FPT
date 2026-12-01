package vn.fpt.campusstay.service.notification;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import vn.fpt.campusstay.PostgresTestcontainer;

/**
 * On a demo server whose emails go to one mailbox, only the fictional accounts of the demo scenarios get emails (a
 * jump of the demo clock notified thousands of fictional students and Gmail stopped every email for a day).
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(PostgresTestcontainer.class)
@TestPropertySource(properties = { "campusstay.demo.tools=true", "campusstay.mail.redirect-to=team@example.test" })
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class DemoMailIT {

    @Autowired
    EmailOutbox outbox;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    PlatformTransactionManager txManager;

    /**
     * TC-NTF-501: a fictional account of a scenario (manager01) and a real address get the email; a fictional student
     * of no scenario does not, and nothing is queued for them.
     */
    @Test
    void onlyScenarioAccountsGetEmails() {
        jdbc.sql("""
                INSERT INTO auth_user (email, display_name, role, demo) VALUES
                    ('manager01@fpt.edu.vn', 'Scenario Manager', 'MANAGER', TRUE),
                    ('se299901@fpt.edu.vn', 'Background Student', 'STUDENT', TRUE)
                ON CONFLICT DO NOTHING
                """).update();
        jdbc.sql("DELETE FROM ntf_email_outbox").update();
        String template = jdbc.sql("SELECT key FROM ntf_email_template ORDER BY key LIMIT 1").query(String.class).single();
        new TransactionTemplate(txManager).executeWithoutResult(s -> {
            outbox.enqueue(template, "manager01@fpt.edu.vn", "en", Map.of());
            outbox.enqueue(template, "se299901@fpt.edu.vn", "en", Map.of());
            outbox.enqueue(template, "real.person@fpt.edu.vn", "en", Map.of());
        });
        assertThat(jdbc.sql("SELECT to_email FROM ntf_email_outbox ORDER BY to_email").query(String.class).list())
                .containsExactly("manager01@fpt.edu.vn", "real.person@fpt.edu.vn");
    }
}
