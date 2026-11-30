package vn.fpt.campusstay.service.setting;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** How a scenario's account column is read (spec "demo page tabs"). */
class DemoAccountsTest {

    @Test
    void readsCodesEmailsAndBackOfficeAccounts() {
        assertThat(DemoAccountsService.accountsOf("se220001 · se220003 · se220008 (@fpt.edu.vn) · manager01"))
                .containsExactly("se220001", "se220003", "se220008", "manager01");
        assertThat(DemoAccountsService.accountsOf("staffa01@fpt.edu.vn · se210004 · se210006"))
                .containsExactly("staffa01", "se210004", "se210006");
    }

    @Test
    void skipsWordsAndPlaceholders() {
        assertThat(DemoAccountsService.accountsOf("any student · manager01 · admin01")).containsExactly("manager01", "admin01");
        assertThat(DemoAccountsService.accountsOf("(load stage D) · {S40} · se220007 (@fpt.edu.vn)")).containsExactly("se220007");
    }

    @Test
    void readsTwoCodesWrittenAsOne() {
        assertThat(DemoAccountsService.accountsOf("se210007 · se210012/13 · staffa01"))
                .containsExactly("se210007", "se210012", "se210013", "staffa01");
    }

    @Test
    void readsACodeFollowedByItsRoom() {
        assertThat(DemoAccountsService.accountsOf("se210031 (A-501) · se210032 (A-502) (@fpt.edu.vn)"))
                .containsExactly("se210031", "se210032");
    }
}
