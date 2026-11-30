package vn.fpt.campusstay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.fpt.campusstay.TestAuth.ADMIN;
import static vn.fpt.campusstay.TestAuth.MANAGER_A;
import static vn.fpt.campusstay.TestAuth.bearer;

import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import com.jayway.jsonpath.JsonPath;

import vn.fpt.campusstay.service.setting.DemoAccountsService;

/** The live states of the demo scenario accounts (spec "demo page tabs"): Admin › Demo data › Route. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(PostgresTestcontainer.class)
@TestPropertySource(properties = "campusstay.demo.tools=true")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class DemoAccountsIT {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DemoAccountsService accounts;

    private String body() throws Exception {
        return mvc.perform(get("/admin/demo/accounts").header(HttpHeaders.AUTHORIZATION, bearer(mvc, ADMIN)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    /** TC-CFG-634: only the Admin reads the scenario accounts. */
    @Test
    void onlyAdmin() throws Exception {
        mvc.perform(get("/admin/demo/accounts").header(HttpHeaders.AUTHORIZATION, bearer(mvc, MANAGER_A)))
                .andExpect(status().isForbidden());
        mvc.perform(get("/admin/demo/accounts").header(HttpHeaders.AUTHORIZATION, bearer(mvc, ADMIN)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isNotEmpty());
    }

    /** TC-CFG-635: back-office accounts are listed without records. */
    @Test
    void backOfficeAccountsHaveNoRecords() throws Exception {
        List<List<Object>> records = JsonPath.read(body(), "$.items[?(@.account == 'manager01')].records");
        assertThat(records).isNotEmpty().allMatch(List::isEmpty);
    }

    /** TC-CFG-636: a placeholder not filled (no stage D) is not taken for an account. */
    @Test
    void placeholdersAreNotStudents() throws Exception {
        List<String> names = JsonPath.read(body(), "$.items[*].account");
        assertThat(names).noneMatch(a -> a.contains("{") || a.contains("(") || a.contains("@"));
    }

    /** TC-CFG-637: a student code with no account here has no records, and no error. */
    @Test
    void unknownStudentHasNoRecords() throws Exception {
        List<List<Object>> records = JsonPath.read(body(), "$.items[?(@.account == 'se220001')].records");
        assertThat(records).isNotEmpty().allMatch(List::isEmpty);
    }

    /** TC-CFG-638: a student's records come from the features' StudentRecords (here the Application). */
    @Test
    void studentRecordsAreRead() throws Exception {
        ApplyFlow flow = new ApplyFlow(mvc, jdbc);
        flow.openTerm();
        flow.apply(bearer(mvc, "se190031@student.campusstay.test"), "4-bed", "Basic", null);
        assertThat(accounts.recordsOf("se190031")).anyMatch(i -> i.kind().equals("application"));
    }

    /** TC-CFG-640: a real (not demo) student who took a scenario code shows no records on the demo page. */
    @Test
    void realStudentIsNotShown() throws Exception {
        ApplyFlow flow = new ApplyFlow(mvc, jdbc);
        flow.openTerm();
        flow.apply(bearer(mvc, "se190032@student.campusstay.test"), "4-bed", "Basic", null);
        String real = "UPDATE auth_user SET demo = :demo WHERE email = 'se190032@student.campusstay.test'";
        jdbc.sql(real).param("demo", false).update();
        try {
            assertThat(accounts.recordsOf("se190032")).isEmpty();
        } finally {
            jdbc.sql(real).param("demo", true).update();
        }
    }
}
