package vn.fpt.campusstay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.fpt.campusstay.TestAuth.ADMIN;
import static vn.fpt.campusstay.TestAuth.MANAGER_A;
import static vn.fpt.campusstay.TestAuth.STAFF_A;
import static vn.fpt.campusstay.TestAuth.STUDENT;
import static vn.fpt.campusstay.TestAuth.bearer;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.jayway.jsonpath.JsonPath;

import tools.jackson.databind.json.JsonMapper;
import vn.fpt.campusstay.service.maintenance.MaintenanceLevels;

/** Admin › Maintenance levels: priority levels, severity levels and priority rules (V161; TC-MNT-501…505). */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(PostgresTestcontainer.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class MaintenanceLevelsIT {

    private static final String SEEDED_PRIORITIES = """
            {"items":[
              {"code":"HIGH","name":"High","nameVi":"Cao","tone":"Danger","urgent":true},
              {"code":"MEDIUM","name":"Medium","nameVi":"Trung bình","tone":"Warning"},
              {"code":"LOW","name":"Low","nameVi":"Thấp","tone":"Neutral"}]}""";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    MaintenanceLevels levels;

    private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String auth, String body) {
        return request.header(HttpHeaders.AUTHORIZATION, auth).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private final JsonMapper mapper = JsonMapper.builder().build();

    /** The levels as each test found them (the V161/V163 seeds), put back after it. */
    private String snapshot;

    @BeforeEach
    void snapshot() throws Exception {
        snapshot = mvc.perform(get("/admin/maintenance-levels").header(HttpHeaders.AUTHORIZATION, bearer(mvc, ADMIN)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    @AfterEach
    void restore() throws Exception {
        String admin = bearer(mvc, ADMIN);
        List<Object> priorities = JsonPath.read(snapshot, "$.priorities");
        List<Object> severities = JsonPath.read(snapshot, "$.severities");
        Map<String, Object> rules = JsonPath.read(snapshot, "$.rules");
        List<Object> signs = JsonPath.read(snapshot, "$.signs");
        mvc.perform(json(put("/admin/maintenance-levels/priorities"), admin,
                mapper.writeValueAsString(Map.of("items", priorities)))).andExpect(status().isNoContent());
        mvc.perform(json(put("/admin/maintenance-levels/severities"), admin,
                mapper.writeValueAsString(Map.of("items", severities)))).andExpect(status().isOk());
        mvc.perform(json(put("/admin/maintenance-levels/rules"), admin, mapper.writeValueAsString(rules)))
                .andExpect(status().isOk());
        mvc.perform(json(put("/admin/maintenance-levels/signs"), admin,
                mapper.writeValueAsString(Map.of("items", signs)))).andExpect(status().isNoContent());
    }

    /** An open request opened by a student of A-401, as the desk would have it. */
    private long openStudentRequest(String category, String urgency, String priority) {
        long reporter = jdbc.sql("SELECT id FROM auth_user WHERE email = :e").param("e", STAFF_A)
                .query(Long.class).single();
        return jdbc.sql("""
                WITH next AS (SELECT nextval(pg_get_serial_sequence('mnt_request', 'id')) AS id)
                INSERT INTO mnt_request (id, code, room_id, building_id, room_code, reporter_id, source, title,
                                         description, category, location, urgency, priority, staff_may_enter,
                                         reported_at, status)
                OVERRIDING SYSTEM VALUE
                SELECT next.id, 'MR-' || lpad(next.id::text, 6, '0'), r.id, r.building_id, r.code, :reporter,
                       'STUDENT', 'Socket sparks', 'It sparks.', :category, 'ROOM', :urgency, :priority, TRUE, now(),
                       'SUBMITTED'
                FROM next, inv_room r WHERE r.code = 'A-401'
                RETURNING id
                """).param("reporter", reporter).param("category", category).param("urgency", urgency)
                .param("priority", priority).query(Long.class).single();
    }

    private long typeId(String code) {
        return jdbc.sql("SELECT id FROM inv_furniture_type WHERE code = :c").param("c", code).query(Long.class).single();
    }

    /**
     * TC-MNT-501: the Admin reads the seeded levels (the former fixed lists) and rules; any signed-in user reads the
     * labels; a Manager cannot open the Admin page.
     */
    @Test
    void readsSeededLevels() throws Exception {
        String admin = bearer(mvc, ADMIN);
        mvc.perform(get("/admin/maintenance-levels").header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.priorities[*].code", contains("HIGH", "MEDIUM", "LOW")))
                .andExpect(jsonPath("$.priorities[0].urgent").value(true))
                .andExpect(jsonPath("$.priorities[0].removable").value(false))
                .andExpect(jsonPath("$.severities[*].code", contains("CRITICAL", "MAJOR", "MINOR", "TRIVIAL")))
                .andExpect(jsonPath("$.severities[0].priority").value("HIGH"))
                .andExpect(jsonPath("$.severities[0].removable").value(false))
                .andExpect(jsonPath("$.rules.studentUrgent").value("HIGH"))
                .andExpect(jsonPath("$.rules.studentNormal").value("MEDIUM"))
                .andExpect(jsonPath("$.rules.furniture", hasSize(6)))
                .andExpect(jsonPath("$.rules.categories[?(@.category == 'ELECTRICAL')].normal", contains("HIGH")))
                .andExpect(jsonPath("$.priorities[0].description").isNotEmpty())
                .andExpect(jsonPath("$.severities[0].description").isNotEmpty())
                .andExpect(jsonPath("$.categories[*].code", hasItem("PLUMBING")))
                .andExpect(jsonPath("$.signs", hasSize(24)))
                .andExpect(jsonPath("$.conditions[*].code", contains("WORN", "DAMAGED", "MISSING")))
                .andExpect(jsonPath("$.furnitureTypes[*].code", hasItem("AC")));
        mvc.perform(get("/maintenance-requests/levels").header(HttpHeaders.AUTHORIZATION, bearer(mvc, STUDENT)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.priorities[1].nameVi").value("Trung bình"))
                .andExpect(jsonPath("$.severities[3].nameVi").value("Không đáng kể"));
        mvc.perform(get("/admin/maintenance-levels").header(HttpHeaders.AUTHORIZATION, bearer(mvc, MANAGER_A)))
                .andExpect(status().isForbidden());
    }

    /**
     * TC-MNT-502: the Admin adds an urgent level on top and renames one; a level that rules use cannot be removed or
     * turned off; two levels cannot share a name.
     */
    @Test
    void managesPriorityLevels() throws Exception {
        String admin = bearer(mvc, ADMIN);
        try {
            mvc.perform(json(put("/admin/maintenance-levels/priorities"), admin, """
                            {"items":[
                              {"name":"Emergency","nameVi":"Khẩn cấp","tone":"Danger","urgent":true},
                              {"code":"HIGH","name":"High","nameVi":"Cao","tone":"Danger","urgent":true},
                              {"code":"MEDIUM","name":"Medium","nameVi":"Vừa","tone":"Warning"},
                              {"code":"LOW","name":"Low","nameVi":"Thấp","tone":"Info"}]}"""))
                    .andExpect(status().isNoContent());
            assertThat(levels.priorities()).extracting(MaintenanceLevels.Priority::code)
                    .containsExactly("P1", "HIGH", "MEDIUM", "LOW");
            assertThat(levels.priorityLabel("P1")).isEqualTo("Emergency");
            assertThat(levels.isUrgent("P1")).isTrue();
            assertThat(levels.priorityCode("Vừa")).contains("MEDIUM");
            mvc.perform(get("/maintenance-requests/options?for=staff").header(HttpHeaders.AUTHORIZATION, admin))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.priorities", contains("Emergency", "High", "Medium", "Low")));

            mvc.perform(json(put("/admin/maintenance-levels/priorities"), admin, """
                            {"items":[{"code":"MEDIUM","name":"Medium","nameVi":"Vừa","tone":"Warning"},
                                      {"code":"LOW","name":"Low","nameVi":"Thấp","tone":"Info"}]}"""))
                    .andExpect(status().isBadRequest());
            mvc.perform(json(put("/admin/maintenance-levels/priorities"), admin, """
                            {"items":[{"code":"HIGH","name":"High","nameVi":"Cao","tone":"Danger","urgent":true},
                                      {"code":"MEDIUM","name":"Medium","nameVi":"Vừa","tone":"Warning","active":false},
                                      {"code":"LOW","name":"Low","nameVi":"Thấp","tone":"Info"}]}"""))
                    .andExpect(status().isBadRequest());
            mvc.perform(json(put("/admin/maintenance-levels/priorities"), admin, """
                            {"items":[{"code":"HIGH","name":"High","nameVi":"Cao","tone":"Danger"},
                                      {"code":"MEDIUM","name":"high","nameVi":"Vừa","tone":"Warning"},
                                      {"code":"LOW","name":"Low","nameVi":"Thấp","tone":"Pink"}]}"""))
                    .andExpect(status().isBadRequest());
        } finally {
            mvc.perform(json(put("/admin/maintenance-levels/priorities"), admin, SEEDED_PRIORITIES))
                    .andExpect(status().isNoContent());
        }
        assertThat(levels.priorities()).extracting(MaintenanceLevels.Priority::code)
                .containsExactly("HIGH", "MEDIUM", "LOW");
    }

    /**
     * TC-MNT-503: a new severity level gives its priority and shows in the checklist editor; one checklist items use
     * cannot be removed, an unused one can.
     */
    @Test
    void managesSeverityLevels() throws Exception {
        String admin = bearer(mvc, ADMIN);
        mvc.perform(json(put("/admin/maintenance-levels/severities"), admin, """
                        {"items":[
                          {"code":"CRITICAL","name":"Critical","nameVi":"Nghiêm trọng","priority":"HIGH"},
                          {"code":"MAJOR","name":"Major","nameVi":"Lớn","priority":"MEDIUM"},
                          {"name":"Moderate","nameVi":"Vừa phải","priority":"Medium"},
                          {"code":"MINOR","name":"Minor","nameVi":"Nhẹ","priority":"LOW"},
                          {"code":"TRIVIAL","name":"Trivial","nameVi":"Không đáng kể","priority":"LOW"}]}"""))
                .andExpect(status().isOk());
        assertThat(levels.priorityForSeverity("S1")).isEqualTo("MEDIUM");
        mvc.perform(get("/inspection-checklists").header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.severities", contains("Critical", "Major", "Moderate", "Minor", "Trivial")));

        mvc.perform(json(put("/admin/maintenance-levels/severities"), admin, """
                        {"items":[{"code":"MAJOR","name":"Major","nameVi":"Lớn","priority":"MEDIUM"},
                                  {"code":"MINOR","name":"Minor","nameVi":"Nhẹ","priority":"LOW"},
                                  {"code":"TRIVIAL","name":"Trivial","nameVi":"Không đáng kể","priority":"LOW"}]}"""))
                .andExpect(status().isBadRequest());
        mvc.perform(json(put("/admin/maintenance-levels/severities"), admin, """
                        {"items":[{"code":"CRITICAL","name":"Critical","nameVi":"Nghiêm trọng","priority":"nope"}]}"""))
                .andExpect(status().isBadRequest());
        mvc.perform(json(put("/admin/maintenance-levels/severities"), admin, """
                        {"items":[
                          {"code":"CRITICAL","name":"Critical","nameVi":"Nghiêm trọng","priority":"HIGH"},
                          {"code":"MAJOR","name":"Major","nameVi":"Lớn","priority":"MEDIUM"},
                          {"code":"MINOR","name":"Minor","nameVi":"Nhẹ","priority":"LOW"},
                          {"code":"TRIVIAL","name":"Trivial","nameVi":"Không đáng kể","priority":"LOW"}]}"""))
                .andExpect(status().isOk());
        assertThat(levels.severities()).extracting(MaintenanceLevels.Severity::code)
                .containsExactly("CRITICAL", "MAJOR", "MINOR", "TRIVIAL");
    }

    /**
     * TC-MNT-504: the rules give a student's request and a furniture finding their priority; the rule of the item's
     * own type wins over the one for any type, and the rules for any type cannot be left out.
     */
    @Test
    void appliesPriorityRules() throws Exception {
        String admin = bearer(mvc, ADMIN);
        long ac = typeId("AC");
        mvc.perform(json(put("/admin/maintenance-levels/rules"), admin, """
                        {"studentNormal":"LOW","studentUrgent":"High","furniture":[
                          {"condition":"WORN","priority":"LOW"},
                          {"condition":"DAMAGED","priority":"MEDIUM"},
                          {"condition":"MISSING","priority":"MEDIUM"},
                          {"furnitureTypeId":"%d","condition":"DAMAGED","priority":"HIGH"}]}""".formatted(ac)))
                .andExpect(status().isOk());
        assertThat(levels.priorityForStudent("NORMAL")).isEqualTo("LOW");
        assertThat(levels.priorityForStudent("URGENT")).isEqualTo("HIGH");
        assertThat(levels.priorityForFurniture(ac, "DAMAGED")).isEqualTo("HIGH");
        assertThat(levels.priorityForFurniture(typeId("BED"), "DAMAGED")).isEqualTo("MEDIUM");
        assertThat(levels.priorityForFurniture(ac, "WORN")).isEqualTo("LOW");

        mvc.perform(json(put("/admin/maintenance-levels/rules"), admin, """
                        {"studentNormal":"LOW","studentUrgent":"HIGH","furniture":[
                          {"condition":"DAMAGED","priority":"MEDIUM"},{"condition":"MISSING","priority":"MEDIUM"}]}"""))
                .andExpect(status().isBadRequest());
        mvc.perform(json(put("/admin/maintenance-levels/rules"), admin, """
                        {"studentNormal":"LOW","studentUrgent":"HIGH","furniture":[
                          {"condition":"WORN","priority":"LOW"},{"condition":"DAMAGED","priority":"MEDIUM"},
                          {"condition":"MISSING","priority":"MEDIUM"},{"furnitureTypeId":"999999","condition":"WORN",
                          "priority":"LOW"}]}"""))
                .andExpect(status().isBadRequest());

        mvc.perform(json(put("/admin/maintenance-levels/rules"), admin, """
                        {"studentNormal":"MEDIUM","studentUrgent":"HIGH","furniture":[
                          {"condition":"WORN","priority":"MEDIUM"},{"condition":"DAMAGED","priority":"MEDIUM"},
                          {"condition":"MISSING","priority":"MEDIUM"}]}"""))
                .andExpect(status().isOk());
        assertThat(levels.priorityForFurniture(ac, "DAMAGED")).isEqualTo("MEDIUM");
    }

    /**
     * TC-MNT-506: a student's request is ranked by its repair category (the category's rule wins over any category);
     * saving the rules re-applies them to the open requests, with a line in their history, and leaves closed ones.
     */
    @Test
    void rulesByCategoryApplyToOpenRequests() throws Exception {
        assertThat(levels.priorityForStudent("ELECTRICAL", "NORMAL")).isEqualTo("HIGH");
        assertThat(levels.priorityForStudent("CLEANING", "NORMAL")).isEqualTo("LOW");
        assertThat(levels.priorityForStudent("CLEANING", "URGENT")).isEqualTo("MEDIUM");
        assertThat(levels.priorityForStudent("NO_SUCH", "URGENT")).isEqualTo("HIGH");
        long open = openStudentRequest("CLEANING", "NORMAL", "LOW");
        long closed = openStudentRequest("CLEANING", "NORMAL", "LOW");
        jdbc.sql("UPDATE mnt_request SET status = 'CLOSED', closed_at = now() WHERE id = :id").param("id", closed)
                .update();

        String admin = bearer(mvc, ADMIN);
        mvc.perform(json(put("/admin/maintenance-levels/rules"), admin, """
                        {"studentNormal":"MEDIUM","studentUrgent":"HIGH",
                         "categories":[{"category":"Cleaning","normal":"HIGH","urgent":""}],
                         "furniture":[{"condition":"WORN","priority":"LOW"},{"condition":"DAMAGED","priority":"MEDIUM"},
                                      {"condition":"MISSING","priority":"MEDIUM"}]}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.openRequestsUpdated").isNumber());
        assertThat(levels.priorityForStudent("CLEANING", "NORMAL")).isEqualTo("HIGH");
        assertThat(levels.priorityForStudent("CLEANING", "URGENT")).isEqualTo("HIGH");
        assertThat(jdbc.sql("SELECT priority FROM mnt_request WHERE id = :id").param("id", open)
                .query(String.class).single()).isEqualTo("HIGH");
        assertThat(jdbc.sql("SELECT priority FROM mnt_request WHERE id = :id").param("id", closed)
                .query(String.class).single()).isEqualTo("LOW");
        assertThat(jdbc.sql("SELECT count(*) FROM mnt_request_event WHERE request_id = :id AND internal "
                + "AND text LIKE 'Priority set to High%'").param("id", open).query(Long.class).single()).isEqualTo(1);

        mvc.perform(json(put("/admin/maintenance-levels/rules"), admin, """
                        {"studentNormal":"MEDIUM","studentUrgent":"HIGH",
                         "categories":[{"category":"Nope","normal":"HIGH"}],
                         "furniture":[{"condition":"WORN","priority":"LOW"},{"condition":"DAMAGED","priority":"MEDIUM"},
                                      {"condition":"MISSING","priority":"MEDIUM"}]}"""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.fields.categories").isString());
    }

    /**
     * TC-MNT-507: Staff and Managers read the guide — every level with its criteria, the category rules, furniture by
     * type and condition with its signs, and the published checklist items with the priority a Fail gives; students
     * cannot. Signs are saved per type, a blank one falls back to any type.
     */
    @Test
    void staffReadTheGuide() throws Exception {
        String admin = bearer(mvc, ADMIN);
        long bed = typeId("BED");
        mvc.perform(json(put("/admin/maintenance-levels/signs"), admin, """
                        {"items":[{"condition":"WORN","description":"Scratches only."},
                                  {"condition":"DAMAGED","description":"Broken in part."},
                                  {"furnitureTypeId":"%d","condition":"DAMAGED","description":"Cracked slats."},
                                  {"furnitureTypeId":"%d","condition":"MISSING","description":"   "}]}""".formatted(bed, bed)))
                .andExpect(status().isNoContent());
        for (String who : List.of(STAFF_A, MANAGER_A, ADMIN)) {
            mvc.perform(get("/maintenance-requests/level-guide").header(HttpHeaders.AUTHORIZATION, bearer(mvc, who)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.priorities[0].code").value("HIGH"))
                    .andExpect(jsonPath("$.priorities[0].description").isNotEmpty())
                    .andExpect(jsonPath("$.severities[0].priority").value("HIGH"))
                    .andExpect(jsonPath("$.conditions[0].sign").value("Scratches only."))
                    .andExpect(jsonPath("$.categories[?(@.code == 'PLUMBING')].normal", contains("HIGH")))
                    .andExpect(jsonPath("$.furniture[?(@.code == 'BED')].cells[1].sign", contains("Cracked slats.")))
                    .andExpect(jsonPath("$.furniture[?(@.code == 'BED')].cells[1].ownSign", contains(true)))
                    .andExpect(jsonPath("$.furniture[?(@.code == 'WH')].cells[1].priority", contains("HIGH")))
                    .andExpect(jsonPath("$.checklistItems").isArray());
        }
        mvc.perform(get("/maintenance-requests/level-guide").header(HttpHeaders.AUTHORIZATION, bearer(mvc, STUDENT)))
                .andExpect(status().isForbidden());
    }

    /** TC-MNT-505: only Admins change the levels. */
    @Test
    void onlyAdminsChangeLevels() throws Exception {
        mvc.perform(json(put("/admin/maintenance-levels/priorities"), bearer(mvc, MANAGER_A), SEEDED_PRIORITIES))
                .andExpect(status().isForbidden());
    }
}
