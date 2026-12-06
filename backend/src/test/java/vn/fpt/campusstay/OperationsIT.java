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
                .param("category", "Electrical").param("location", "Room").param("urgency", urgency);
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
        wrong.param("title", "Fan").param("description", "Broken").param("category", "Electrical")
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
        patchAs("/maintenance-requests/" + urgent, assignee, "{\"status\":\"In progress\"}").andExpect(status().isNoContent());
        // A repaired item needs its cause (spec 2026-12-06, Maintenance charges): wear by age is free.
        patchAs("/maintenance-requests/" + urgent, assignee, "{\"status\":\"Resolved\"}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.fields.cause").value("Choose the cause of the damage."));
        patchAs("/maintenance-requests/" + urgent, assignee, "{\"status\":\"Resolved\",\"cause\":\"WEAR\"}")
                .andExpect(status().isNoContent());
        getAs("/furniture/" + ac, staff).andExpect(status().isOk())
                .andExpect(jsonPath("$.history[?(@.kind == 'Repair')].from", hasItem(urgent)))
                .andExpect(jsonPath("$.history[?(@.kind == 'Repair')].to", hasItem("Resolved")))
                .andExpect(jsonPath("$.history[?(@.kind == 'Repair')].to", hasItem("Reported")));
        patchAs("/maintenance-requests/" + normal, staff, "{\"furnitureItemId\":\"" + furnitureOf("A-502", "AC") + "\"}")
                .andExpect(status().isBadRequest());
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

    /**
     * TC-MNT-502: a repair Staff resolve as student damage charges who lived with the item since its last record
     * (Good) a DAMAGE Invoice; resolved as wear, nobody pays.
     */
    @Test
    void repairOfStudentDamageIsCharged() throws Exception {
        if (livesNowhere(35)) {
            stay.livesIn(35, "A-506", "A", true);
        }
        long allocation = jdbc.sql("""
                SELECT a.id FROM asg_allocation a JOIN auth_user u ON u.id = a.student_id
                WHERE u.email = :e AND a.status = 'ACTIVE'
                """).param("e", StayFlow.student(35)).query(Long.class).single();
        jdbc.sql("UPDATE asg_allocation SET resident_at = now() - interval '10 days' WHERE id = :a").param("a", allocation)
                .update();
        String ac = furnitureOf("A-506", "AC");
        long record = jdbc.sql("""
                INSERT INTO asg_handover (allocation_id, room_id, status, source, opened_at, due_at, finalized_at)
                SELECT :a, id, 'FINAL', 'STUDENT', now() - interval '9 days', now() - interval '8 days',
                       now() - interval '8 days' FROM inv_room WHERE code = 'A-506' RETURNING id
                """).param("a", allocation).query(Long.class).single();
        jdbc.sql("INSERT INTO asg_handover_item (handover_id, furniture_item_id, condition) VALUES (:h, :i, 'GOOD')")
                .param("h", record).param("i", Long.parseLong(ac)).update();
        String student = bearer(mvc, StayFlow.student(35));
        String request = report(student, "Normal", ac);
        String assignee = bearer(mvc, STAFF_A2);
        patchAs("/maintenance-requests/" + request, bearer(mvc, MANAGER_A),
                "{\"assigneeId\":\"%d\"}".formatted(stay.userId(STAFF_A2))).andExpect(status().isNoContent());
        patchAs("/maintenance-requests/" + request, assignee, "{\"status\":\"In progress\"}")
                .andExpect(status().isNoContent());

        patchAs("/maintenance-requests/" + request, assignee,
                "{\"status\":\"Resolved\",\"cause\":\"STUDENT_DAMAGE\"}").andExpect(status().isNoContent());

        org.assertj.core.api.Assertions.assertThat(jdbc.sql("""
                SELECT count(*) FROM bil_invoice WHERE allocation_id = :a AND type = 'DAMAGE' AND amount > 0
                  AND reference LIKE 'ITEM-MAINTENANCE-%'
                """).param("a", allocation).query(Long.class).single()).isOne();
    }
}
