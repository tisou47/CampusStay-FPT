package vn.fpt.campusstay;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.empty;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.fpt.campusstay.TestAuth.STAFF_A;
import static vn.fpt.campusstay.TestAuth.STUDENT;
import static vn.fpt.campusstay.TestAuth.bearer;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/** The Blocks on the student campus map ({@code GET /campus/blocks}). */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(PostgresTestcontainer.class)
class CampusBlocksIT {

    @Autowired
    MockMvc mvc;

    /**
     * TC-INV-036: a student reads every Block's gender, Floors, Room Classes by Floor and Room Types (test seed: Block A
     * for male students, B for female, five Floors each); general facts only, no occupancy.
     */
    @Test
    void studentReadsTheBlocks() throws Exception {
        mvc.perform(get("/campus/blocks").header(HttpHeaders.AUTHORIZATION, bearer(mvc, STUDENT)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.code == 'A')].gender", contains("Male")))
                .andExpect(jsonPath("$.items[?(@.code == 'B')].gender", contains("Female")))
                .andExpect(jsonPath("$.items[?(@.code == 'A')].floors", contains(greaterThanOrEqualTo(5))))
                .andExpect(jsonPath("$.items[?(@.code == 'A')].classes[*].roomClass", hasItem("Basic")))
                .andExpect(jsonPath("$.items[?(@.code == 'A')].classes[0].floors[0]", contains(1)))
                .andExpect(jsonPath("$.items[?(@.code == 'A')].roomTypes[*].roomType", hasItem("2-bed")))
                .andExpect(jsonPath("$.items[0].classes[0].roomClassId").isString())
                .andExpect(jsonPath("$.items[*].beds", everyItem(greaterThanOrEqualTo(0))))
                .andExpect(jsonPath("$.items[0].occupied").doesNotExist())
                .andExpect(jsonPath("$.items", not(empty())));
    }

    /** TC-INV-037: the back office reads the same list; without a sign-in the answer is 401. */
    @Test
    void backOfficeReadsItAndAnonymousCannot() throws Exception {
        mvc.perform(get("/campus/blocks").header(HttpHeaders.AUTHORIZATION, bearer(mvc, STAFF_A)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.code == 'A')].code", contains("A")));
        mvc.perform(get("/campus/blocks")).andExpect(status().isUnauthorized());
    }
}
