package vn.fpt.campusstay.service.auth;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import vn.fpt.campusstay.common.demo.DemoData;
import vn.fpt.campusstay.common.demo.DemoScripts;

/**
 * Accounts' demo part: enrollment reconciliations and student list imports are cleared; accounts stay, and
 * the fictional students get back their verified and enrolled state (one waits for verification).
 */
@Component
class AuthDemoData implements DemoData {

    private final JdbcTemplate jdbc;

    AuthDemoData(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public int order() {
        return 30;
    }

    @Override
    public void clear() {
        jdbc.execute("DELETE FROM auth_reconciliation_item");
        jdbc.execute("DELETE FROM auth_reconciliation");
        jdbc.execute("DELETE FROM auth_student_import_row");
        jdbc.execute("DELETE FROM auth_student_import");
        jdbc.execute("DELETE FROM auth_erasure_request"); // W3-D3; an approved erasure itself is not undone
        jdbc.execute("DELETE FROM auth_consent");
        jdbc.execute("DELETE FROM auth_staff_activity"); // shifts stay: a Manager set them, like handles
        // Fictional students go back to their base state (active, verified, enrolled); real accounts are never touched.
        jdbc.execute("UPDATE auth_user SET status = 'ACTIVE', failed_attempts = 0, locked_until = NULL WHERE demo AND role = 'STUDENT' AND (status <> 'ACTIVE' OR failed_attempts > 0 OR locked_until IS NOT NULL)");
        jdbc.execute("UPDATE auth_student s SET verification = 'VERIFIED', verification_note = NULL, enrollment_status = 'ENROLLED' FROM auth_user u WHERE u.id = s.user_id AND u.demo AND (s.verification <> 'VERIFIED' OR s.enrollment_status <> 'ENROLLED' OR s.verification_note IS NOT NULL)");
        firstSignInAgain();
    }

    /**
     * Real accounts used while trying the system go back to their first sign-in, so the demo can show it again
     * (user decision 01/12/2026): a Google student is Invited with no password and no student record (Set a password,
     * then the sign-up form); a Staff member or Manager is Invited with no password and no Google link (the invitation
     * link or Google, then Set a password). They are signed out. Real Admins and disabled accounts are left alone.
     * Accounts and the Audit Log are never deleted.
     */
    private void firstSignInAgain() {
        String students = "SELECT id FROM auth_user WHERE NOT demo AND status <> 'DISABLED'"
                + " AND role = 'STUDENT' AND google_sub IS NOT NULL";
        String who = students + " UNION SELECT id FROM auth_user WHERE NOT demo AND status <> 'DISABLED'"
                + " AND role IN ('STAFF', 'MANAGER')";
        jdbc.execute("UPDATE auth_session SET revoked_at = now() WHERE revoked_at IS NULL AND user_id IN (" + who + ")");
        jdbc.execute("DELETE FROM auth_student WHERE user_id IN (" + students + ")");
        jdbc.execute("UPDATE auth_user SET status = 'INVITED', password_hash = NULL, failed_attempts = 0, locked_until = NULL,"
                + " last_sign_in_at = NULL, google_sub = CASE WHEN role = 'STUDENT' THEN google_sub END WHERE id IN (" + who + ")");
    }

    @Override
    public void load(Stage stage) {
        DemoScripts.run(jdbc, "auth.sql", stage);
    }
}
