package vn.fpt.campusstay.service.setting;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import vn.fpt.campusstay.config.DemoProperties;
import vn.fpt.campusstay.exception.ApiException;
import vn.fpt.campusstay.security.CurrentUser;
import vn.fpt.campusstay.security.Permission;
import vn.fpt.campusstay.service.auth.StudentRecords;

/**
 * The scenario accounts of the demo, each with its live records (spec "demo page tabs"): Admin › Demo data shows under
 * every step of the route who is in which state now, so a jump of the demo clock shows its effect. A student's records
 * come from the features' {@link StudentRecords} (the same as Manager › Students); back-office accounts have none.
 */
@Service
public class DemoAccountsService {

    /** One account of a scenario; {@code role} is the scenario's role column. */
    public record Account(String scenario, String account, String role, List<StudentRecords.Item> records) {
    }

    public record Accounts(List<Account> items) {
    }

    private static final Pattern STUDENT = Pattern.compile("^[a-z]{2}\\d{6}$");
    /** A back-office account ends with digits (manager01, staffa01); words such as "any student" are not one. */
    private static final Pattern ACCOUNT = Pattern.compile("^[a-z]+\\d+$");
    private static final List<String> SECTIONS = List.of("applications", "allocations", "invoices", "requests");

    private final DemoResetService reset;
    private final JdbcClient jdbc;
    private final List<StudentRecords> sources;
    private final CurrentUser currentUser;
    private final DemoProperties properties;

    DemoAccountsService(DemoResetService reset, JdbcClient jdbc, List<StudentRecords> sources, CurrentUser currentUser,
            DemoProperties properties) {
        this.reset = reset;
        this.jdbc = jdbc;
        this.sources = sources.stream().sorted(Comparator.comparingInt(s -> SECTIONS.indexOf(s.section()))).toList();
        this.currentUser = currentUser;
        this.properties = properties;
    }

    @Transactional(readOnly = true)
    public Accounts accounts() {
        currentUser.require(Permission.CONFIGURE);
        if (!properties.tools()) {
            throw ApiException.conflict("DEMO_TOOLS_OFF", "The demo tools are off on this server.");
        }
        List<Account> out = new ArrayList<>();
        for (DemoResetService.Scenario s : reset.scenariosWithAccounts()) {
            for (String account : accountsOf(s.account())) {
                out.add(new Account(s.id(), account, s.role(),
                        STUDENT.matcher(account).matches() ? recordsOf(account) : List.of()));
            }
        }
        return new Accounts(out);
    }

    /**
     * The accounts of a scenario's account column, e.g. {@code se220001 · se220003 (@fpt.edu.vn) · manager01}: the
     * part before "@" of each piece; placeholders left by another stage ("(load stage D)", "{S40}") are skipped.
     */
    static List<String> accountsOf(String column) {
        List<String> out = new ArrayList<>();
        for (String piece : column.split("·")) {
            String name = piece.replaceAll("\\(@[^)]*\\)", "").trim();
            int at = name.indexOf('@');
            if (at >= 0) {
                name = name.substring(0, at);
            }
            // A piece may carry a Room after the code: "se220001 (A-901)".
            name = name.split("\\s+")[0].toLowerCase(Locale.ROOT);
            if (ACCOUNT.matcher(name).matches() && !out.contains(name)) {
                out.add(name);
            }
        }
        return out;
    }

    /** The student's latest records: one per section, two Invoices; none when no student has this code. */
    public List<StudentRecords.Item> recordsOf(String code) {
        Long id = jdbc.sql("SELECT user_id FROM auth_student WHERE lower(student_code) = :code")
                .param("code", code.toLowerCase(Locale.ROOT)).query(Long.class).optional().orElse(null);
        if (id == null) {
            return List.of();
        }
        List<StudentRecords.Item> out = new ArrayList<>();
        for (StudentRecords source : sources) {
            out.addAll(source.of(id, source.section().equals("invoices") ? 2 : 1));
        }
        return out;
    }
}
