package vn.fpt.campusstay;

import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.fpt.campusstay.TestAuth.MANAGER_A;
import static vn.fpt.campusstay.TestAuth.STAFF_B2;
import static vn.fpt.campusstay.TestAuth.bearer;

import java.time.Instant;
import java.util.List;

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
import org.springframework.test.web.servlet.ResultActions;

import com.jayway.jsonpath.JsonPath;

/**
 * Change Specification v2 phase 7 "Operations": SLA deadlines and furniture on Maintenance Requests, the Room hub,
 * the Term hub's requests window and staff workload next to the routing rules.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(PostgresTestcontainer.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class OperationsIT {

    private static final String STAFF_A2 = "staff.a2@campusstay.test";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    long termId;
    StayFlow stay;

    @BeforeEach
    void openTerm() {
        ApplyFlow flow = new ApplyFlow(mvc, jdbc);
        termId = flow.openTerm();
        stay = new StayFlow(mvc, jdbc, flow, termId);
    }

    private ResultActions getAs(String path, String auth) throws Exception {
        return mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, auth));
    }

    private ResultActions patchAs(String path, String auth, String body) throws Exception {
        return mvc.perform(patch(path).header(HttpHeaders.AUTHORIZATION, auth).contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private boolean livesNowhere(int n) {
        return jdbc.sql("""
                SELECT count(*) FROM asg_allocation a JOIN auth_user u ON u.id = a.student_id
                WHERE u.email = :e AND a.status = 'ACTIVE'
                """).param("e", StayFlow.student(n)).query(Long.class).single() == 0;
    }

    private String furnitureOf(String room, String type) {
        return jdbc.sql("""
                SELECT i.id::text FROM inv_furniture_item i JOIN inv_room r ON r.id = i.room_id
                JOIN inv_furniture_type t ON t.id = i.furniture_type_id
                WHERE r.code = :room AND t.code = :type ORDER BY i.asset_code LIMIT 1
                """).param("room", room).param("type", type).query(String.class).single();
    }

    private String report(String auth, String urgency, String furnitureItemId) throws Exception {
        var request = multipart("/maintenance-requests");
        request.header(HttpHeaders.AUTHORIZATION, auth);
        request.param("title", "Air conditioner drips").param("description", "Water drips from the unit at night.")
                .param("category", "Air conditioning").param("location", "Room").param("urgency", urgency);
        if (furnitureItemId != null) {
            request.param("furnitureItemId", furnitureItemId);
        }
        return JsonPath.read(mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(), "$.id");
    }

    /**
     * TC-MNT-008: a new Maintenance Request gets its SLA deadline from the Block's timer (urgent sooner than normal)
     * and may name a furniture item of the Room, which the queue and the detail show; the item's history keeps the
     * repair, reported and resolved; an item of another Room is refused.
     */
    @Test
    void slaDeadlineAndFurnitureItem() throws Exception {
        if (livesNowhere(31)) {
            stay.livesIn(31, "A-501", "A", true);
        }
        String student = bearer(mvc, StayFlow.student(31));
        String ac = furnitureOf("A-501", "AC");
        getAs("/maintenance-requests/options?for=student", student)
                .andExpect(jsonPath("$.furniture[*].id", hasItem(ac)));

        var wrong = multipart("/maintenance-requests");
        wrong.header(HttpHeaders.AUTHORIZATION, student);
        wrong.param("title", "Fan").param("description", "Broken").param("category", "Air conditioning")
                .param("location", "Room").param("urgency", "Normal").param("furnitureItemId", furnitureOf("A-502", "AC"));
        mvc.perform(wrong).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.fields.furnitureItemId").value("Choose an item of this Room."));

        Instant before = Instant.now();
        String urgent = report(student, "Urgent", ac);
        String normal = report(student, "Normal", null);
        // Unassigned requests are the Managers': Staff see only the ones assigned to them (TC-MNT-009).
        String staff = bearer(mvc, MANAGER_A);
        String detail = getAs("/maintenance-requests/" + urgent, staff).andExpect(status().isOk())
                .andExpect(jsonPath("$.furnitureItem.id").value(ac))
                .andExpect(jsonPath("$.furnitureOptions[*].id", hasItem(ac)))
                .andReturn().getResponse().getContentAsString();
        Instant urgentDue = Instant.parse(JsonPath.read(detail, "$.slaDueAt"));
        Instant normalDue = Instant.parse(JsonPath.read(getAs("/maintenance-requests/" + normal, staff)
                .andReturn().getResponse().getContentAsString(), "$.slaDueAt"));
        org.assertj.core.api.Assertions.assertThat(urgentDue).isAfter(before).isBefore(normalDue);
        getAs("/maintenance-requests?block=A&q=" + urgent, staff)
                .andExpect(jsonPath("$.items[0].slaDueAt").isString());

        long a2 = stay.userId(STAFF_A2);
        patchAs("/maintenance-requests/" + urgent, bearer(mvc, MANAGER_A), "{\"assigneeId\":\"%d\"}".formatted(a2))
                .andExpect(status().isNoContent());
        // The person in charge does the work (TC-MNT-009).
        String assignee = bearer(mvc, STAFF_A2);
        String visit = java.time.LocalDate.now(vn.fpt.campusstay.config.TimeConfig.CAMPUS_ZONE).plusDays(1)
                .format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy"));
        patchAs("/maintenance-requests/" + urgent, assignee, "{\"status\":\"In progress\",\"visitWindow\":\"%s 09:00 - 10:00\"}".formatted(visit))
                .andExpect(status().isNoContent());
        patchAs("/maintenance-requests/" + urgent, assignee, "{\"status\":\"Resolved\"}").andExpect(status().isNoContent());
        getAs("/furniture/" + ac, staff).andExpect(status().isOk())
                .andExpect(jsonPath("$.history[?(@.kind == 'Repair')].from", hasItem(urgent)))
                .andExpect(jsonPath("$.history[?(@.kind == 'Repair')].to", hasItem("Resolved")))
                .andExpect(jsonPath("$.history[?(@.kind == 'Repair')].to", hasItem("Reported")));
        patchAs("/maintenance-requests/" + normal, staff, "{\"furnitureItemId\":\"" + furnitureOf("A-502", "AC") + "\"}")
                .andExpect(status().isBadRequest());
    }

    /**
     * TC-MNT-511: the student form lists each item with the categories it belongs to and where it stands, and the
     * locations in two groups (in the Room, outside it); an item of another category is refused, and a request about
     * an item is where the item stands (the water heater: the bathroom), whatever location was sent (V196).
     */
    @Test
    void furnitureFollowsTheCategory() throws Exception {
        if (livesNowhere(31)) {
            stay.livesIn(31, "A-501", "A", true);
        }
        String student = bearer(mvc, StayFlow.student(31));
        String ac = furnitureOf("A-501", "AC");
        String heater = furnitureOf("A-501", "WH");
        getAs("/maintenance-requests/options?for=student", student).andExpect(status().isOk())
                .andExpect(jsonPath("$.furniture[?(@.id == '" + ac + "')].categories[*]", hasItem("Air conditioning")))
                .andExpect(jsonPath("$.furniture[?(@.id == '" + heater + "')].categories[*]", hasItem("Plumbing")))
                .andExpect(jsonPath("$.furniture[?(@.id == '" + heater + "')].location", hasItem("Bathroom")))
                .andExpect(jsonPath("$.locationGroups[0].inRoom").value(true))
                .andExpect(jsonPath("$.locationGroups[0].locations", hasItem("Sleeping and study area")))
                .andExpect(jsonPath("$.locationGroups[1].locations", hasItem("Corridor")));

        var wrong = multipart("/maintenance-requests");
        wrong.header(HttpHeaders.AUTHORIZATION, student);
        wrong.param("title", "Bed").param("description", "Broken slat").param("category", "Furniture")
                .param("location", "Room").param("urgency", "Normal").param("furnitureItemId", ac);
        mvc.perform(wrong).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.fields.furnitureItemId").value("Choose an item of this category."));

        var right = multipart("/maintenance-requests");
        right.header(HttpHeaders.AUTHORIZATION, student);
        right.param("title", "No hot water").param("description", "The heater leaks.").param("category", "Plumbing")
                .param("location", "Corridor").param("urgency", "Normal").param("furnitureItemId", heater);
        String code = JsonPath.read(mvc.perform(right).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(), "$.id");
        String location = jdbc.sql("SELECT location FROM mnt_request WHERE code = :c").param("c", code)
                .query(String.class).single();
        org.junit.jupiter.api.Assertions.assertEquals("BATHROOM", location);
    }

    /**
     * TC-INV-024: the Room hub lists the Room's residents, Maintenance Requests, meter readings and inspections next
     * to its class, furniture and door code; Staff of another Block may not open it.
     */
    @Test
    void roomHub() throws Exception {
        if (livesNowhere(32)) {
            stay.livesIn(32, "A-503", "B", true);
        }
        String code = report(bearer(mvc, StayFlow.student(32)), "Normal", null);
        String manager = bearer(mvc, MANAGER_A);
        getAs("/inventory/rooms/A-503/hub", manager).andExpect(status().isOk())
                .andExpect(jsonPath("$.details.room").value("A-503"))
                .andExpect(jsonPath("$.details.furniture").isArray())
                .andExpect(jsonPath("$.sections.residents[*].detail", hasItem("Bed B · " + ApplyFlow.TERM_NAME)))
                .andExpect(jsonPath("$.sections.residents[0].kind").value("student"))
                .andExpect(jsonPath("$.sections.maintenance[*].id", hasItem(code)))
                .andExpect(jsonPath("$.sections.meterReadings").isArray())
                .andExpect(jsonPath("$.sections.inspections").isArray());
        getAs("/inventory/rooms/A-503/hub", bearer(mvc, STAFF_B2)).andExpect(status().isForbidden());
        getAs("/inventory/rooms/Z-999/hub", manager).andExpect(status().isNotFound());
    }

    /** TC-REQ-022: the routing rules page lists the Block's staff with their open and finished work. */
    @Test
    void routingShowsWorkload() throws Exception {
        if (livesNowhere(34)) {
            stay.livesIn(34, "A-505", "A", true);
        }
        String code = report(bearer(mvc, StayFlow.student(34)), "Normal", null);
        long a2 = stay.userId(STAFF_A2);
        patchAs("/maintenance-requests/" + code, bearer(mvc, MANAGER_A), "{\"assigneeId\":\"%d\"}".formatted(a2))
                .andExpect(status().isNoContent());
        String page = getAs("/routing-rules?block=A", bearer(mvc, MANAGER_A)).andExpect(status().isOk())
                .andExpect(jsonPath("$.staff[*].name", hasItem("Vo Thanh Tung")))
                .andReturn().getResponse().getContentAsString();
        List<Integer> open = JsonPath.read(page, "$.staff[?(@.id == '%d')].open".formatted(a2));
        org.assertj.core.api.Assertions.assertThat(open.getFirst()).isGreaterThanOrEqualTo(1);
    }

    /**
     * TC-RPT-014: the Term hub shows the requests window once it opened (open requests, Continuing residents,
     * next-Term fees issued and paid, Beds released) and nothing before.
     */
    @Test
    void termHubTransition() throws Exception {
        String manager = bearer(mvc, MANAGER_A);
        getAs("/dashboards/term?termId=" + termId, manager).andExpect(status().isOk())
                .andExpect(jsonPath("$.transition").doesNotExist());
        RenewalFlow renewal = new RenewalFlow(jdbc, stay);
        long next = renewal.openNextTerm();
        jdbc.sql("""
                INSERT INTO asg_renewal (term_id, previous_term_id, opened_at) VALUES (:next, :term, now())
                ON CONFLICT (term_id) DO NOTHING
                """).param("next", next).param("term", termId).update();
        getAs("/dashboards/term?termId=" + next, manager).andExpect(status().isOk())
                .andExpect(jsonPath("$.transition.requestsOpen").isNumber())
                .andExpect(jsonPath("$.transition.feesIssued").value(0))
                .andExpect(jsonPath("$.transition.released").value(0));
        jdbc.sql("DELETE FROM asg_renewal WHERE term_id = :next").param("next", next).update();
    }
}
