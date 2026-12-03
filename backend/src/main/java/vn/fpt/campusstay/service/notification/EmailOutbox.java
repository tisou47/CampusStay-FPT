package vn.fpt.campusstay.service.notification;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import vn.fpt.campusstay.common.i18n.Locales;
import vn.fpt.campusstay.config.MailProperties;
import vn.fpt.campusstay.service.auth.UserDirectory;

/**
 * Queues emails rendered from {@code ntf_email_template}. Must run inside the caller's transaction. Each email notes
 * whether its recipient is a fictional account: only those may go to the demo mailbox (spec O-3). When they do, only
 * the fictional accounts of the demo scenarios get emails ({@link DemoMailRecipients}): the others are not queued.
 */
@Component
class EmailOutbox implements EmailBacklog {

    private final JdbcClient jdbc;
    private final UserDirectory users;
    private final MailProperties props;
    /** Looked up when first used: CFG's demo tools reach this bean back through the jobs. */
    private final ObjectProvider<DemoMailRecipients> recipients;

    EmailOutbox(JdbcClient jdbc, UserDirectory users, MailProperties props, ObjectProvider<DemoMailRecipients> recipients) {
        this.jdbc = jdbc;
        this.users = users;
        this.props = props;
        this.recipients = recipients;
    }

    /** A fictional account outside the demo scenarios, while emails go to the demo mailbox: no email. */
    private boolean skipped(String toEmail, boolean demo) {
        return demo && props.redirecting() && !recipients.getObject().mailable(toEmail);
    }

    @Override
    @Transactional(readOnly = true)
    public Backlog backlog() {
        return jdbc.sql("""
                SELECT count(*) FILTER (WHERE status = 'PENDING') AS pending, count(*) FILTER (WHERE status = 'FAILED') AS failed,
                       min(created_at) FILTER (WHERE status = 'PENDING') AS oldest
                FROM ntf_email_outbox
                """).query((rs, i) -> new Backlog(rs.getLong("pending"), rs.getLong("failed"),
                        rs.getTimestamp("oldest") == null ? null : rs.getTimestamp("oldest").toInstant())).single();
    }

    /** Renders the template in {@code locale} ({@code vi} or {@code en}, ADR-25); English where a Vietnamese text is missing. */
    @Transactional(propagation = Propagation.MANDATORY)
    void enqueue(String templateKey, String toEmail, String locale, Map<String, String> values) {
        boolean vi = Locales.VI.equals(locale);
        var template = jdbc.sql("SELECT subject, body_html, subject_vi, body_html_vi FROM ntf_email_template WHERE key = :key")
                .param("key", templateKey)
                .query((rs, i) -> new String[] {
                        vi && rs.getString("subject_vi") != null ? rs.getString("subject_vi") : rs.getString("subject"),
                        vi && rs.getString("body_html_vi") != null ? rs.getString("body_html_vi") : rs.getString("body_html") })
                .optional()
                .orElseThrow(() -> new IllegalStateException("Missing email template " + templateKey));
        boolean demo = demo(toEmail);
        if (skipped(toEmail, demo)) {
            return;
        }
        jdbc.sql("""
                INSERT INTO ntf_email_outbox (to_email, subject, body_html, demo_recipient)
                VALUES (:to, :subject, :body, :demo)
                """)
                .param("to", toEmail)
                .param("subject", Templates.render(template[0], values, false))
                .param("body", Templates.render(template[1], values, true))
                .param("demo", demo)
                .update();
    }

    /**
     * Queues an email already rendered (an Admin campaign), sent from {@code notBefore}; {@code demo}: the address
     * belongs to a fictional account (the campaign reads them all at once).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    void enqueue(long campaignId, String toEmail, String subject, String bodyHtml, Instant notBefore, boolean demo) {
        if (skipped(toEmail, demo)) {
            return;
        }
        jdbc.sql("""
                INSERT INTO ntf_email_outbox (campaign_id, to_email, subject, body_html, not_before, demo_recipient)
                VALUES (:campaign, :to, :subject, :body, :notBefore, :demo)
                """)
                .param("campaign", campaignId).param("to", toEmail).param("subject", subject).param("body", bodyHtml)
                .param("notBefore", Timestamp.from(notBefore)).param("demo", demo).update();
    }

    private boolean demo(String toEmail) {
        return !users.demoEmails(List.of(toEmail)).isEmpty();
    }
}
