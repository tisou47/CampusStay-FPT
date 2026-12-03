package vn.fpt.campusstay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.fpt.campusstay.TestAuth.MANAGER_A;
import static vn.fpt.campusstay.TestAuth.STAFF_A;
import static vn.fpt.campusstay.TestAuth.bearer;

import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.jayway.jsonpath.JsonPath;

import vn.fpt.campusstay.config.TimeConfig;
import vn.fpt.campusstay.event.FurnitureDamaged;
import vn.fpt.campusstay.service.visitor.VisitorDeskService;

/** Rules R11–R14 and R17 and the furniture gaps FU1–FU4 (plan 2026-12; TC-OPS-700…708). */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(PostgresTestcontainer.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class OperationsRulesIT {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    VisitorDeskService visitors;

    @Autowired
    ApplicationEventPublisher events;

    StayFlow stay;
    String manager;
    String staff;

    @BeforeEach
    void setUp() throws Exception {
        ApplyFlow flow = new ApplyFlow(mvc, jdbc);
        stay = new StayFlow(mvc, jdbc, flow, flow.openTerm());
        manager = bearer(mvc, MANAGER_A);
        staff = bearer(mvc, STAFF_A);
    }

    private ResultActions getAs(String path, String auth) throws Exception {
        return mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, auth));
    }

    private ResultActions putAs(String path, String auth, String body) throws Exception {
        return mvc.perform(put(path).header(HttpHeaders.AUTHORIZATION, auth).contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private static String read(ResultActions result, String path) throws Exception {
        return JsonPath.read(result.andReturn().getResponse().getContentAsString(), path);
    }

    private static String tomorrow(int hour) {
        return ZonedDateTime.now(TimeConfig.CAMPUS_ZONE).plusDays(1).truncatedTo(ChronoUnit.DAYS).withHour(hour)
                .toInstant().toString();
    }

    private ResultActions familyDay(String starts, String ends) throws Exception {
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        return stay.postJson("/family-days", manager, """
                {"block":"A","title":"Day","area":"Lobby","maxGuests":4,"registrationOpensAt":"%s",
                 "registrationClosesAt":"%s","slots":[{"startsAt":"%s","endsAt":"%s","capacity":5}]}"""
                .formatted(now.minus(Duration.ofHours(1)), now.plus(Duration.ofMinutes(1)), starts, ends));
    }

    private ResultActions register(int student, String day, String slot, String guest) throws Exception {
        return stay.postJson("/students/me/family-days/" + day + "/registration", bearer(mvc, StayFlow.student(student)),
                "{\"slotId\":\"%s\",\"guests\":[{\"fullName\":\"%s\",\"relationship\":\"Parent\",\"birthYear\":1975}]}"
                        .formatted(slot, guest));
    }

    private record Visit(String day, String slot, String guest) {
    }

    /** A published Family Day whose only time slot has just started, with one guest of the student. */
    private Visit visit(int student) throws Exception {
        String day = read(familyDay(tomorrow(9), tomorrow(11)).andExpect(status().isCreated()), "$.id");
        stay.postJson("/family-days/" + day + "/publish", manager, "{}").andExpect(status().isOk());
        String slot = read(getAs("/family-days/" + day, manager), "$.slots[0].id");
        String guest = read(register(student, day, slot, "Nguyễn Thị O'Hà-My").andExpect(status().isCreated()),
                "$.registration.guests[0].id");
        slot(slot, "-10 minutes", "1 hour");
        return new Visit(day, slot, guest);
    }

    private void slot(String slot, String starts, String ends) {
        jdbc.sql("""
                UPDATE vis_time_slot SET starts_at = now() + CAST(:s AS interval), ends_at = now() + CAST(:e AS interval)
                WHERE id = :id
                """).param("s", starts).param("e", ends).param("id", Long.parseLong(slot)).update();
    }

    private ResultActions checkIn(Visit v) throws Exception {
        return stay.postJson("/family-day-visitors/" + v.guest() + "/check-in", staff, "{\"identityChecked\":true}");
    }

    private void leaves(int student) {
        jdbc.sql("""
                UPDATE asg_allocation SET status = 'ENDED', ended_at = now(), end_reason = 'CHECK_OUT', version = version + 1
                WHERE status = 'ACTIVE' AND student_id = (SELECT id FROM auth_user WHERE email = :e)
                """).param("e", StayFlow.student(student)).update();
    }

    /** TC-OPS-700 (R11): the pass of a student who left the Block does not work, and their registration is given up. */
    @Test
    void passOfAStudentWhoLeft() throws Exception {
        stay.livesIn(21, "A-301", "A", true);
        Visit v = visit(21);
        leaves(21);
        checkIn(v).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("VISITOR_HOST_LEFT"));
        assertThat(visitors.cancelOfLeavers()).isEqualTo(1);
        assertThat(visitors.cancelOfLeavers()).isZero();
        getAs("/family-days/" + v.day(), manager).andExpect(jsonPath("$.slots[0].booked").value(0));
    }

    /** TC-OPS-701 (R11): a guest already inside is left alone when the student leaves. */
    @Test
    void guestInsideStays() throws Exception {
        stay.livesIn(22, "A-302", "A", true);
        Visit v = visit(22);
        checkIn(v).andExpect(status().isOk());
        leaves(22);
        assertThat(visitors.cancelOfLeavers()).isZero();
        stay.postJson("/family-day-visitors/" + v.guest() + "/check-out", staff, "{}").andExpect(status().isOk());
    }

    /** TC-OPS-702 (R14): the first reminder goes out by itself 15 minutes after the time slot, once. */
    @Test
    void overdueGuestsAreRemindedAutomatically() throws Exception {
        stay.livesIn(23, "A-303", "A", true);
        Visit v = visit(23);
        checkIn(v).andExpect(status().isOk());
        slot(v.slot(), "-2 hours", "-10 minutes");
        assertThat(visitors.remindDue()).isZero();
        slot(v.slot(), "-2 hours", "-20 minutes");
        assertThat(visitors.remindDue()).isEqualTo(1);
        assertThat(visitors.remindDue()).isZero();
    }

    /** TC-OPS-703 (R17): a time slot stays in one day within the opening hours; a guest's name has only letters. */
    @Test
    void familyDayHoursAndNames() throws Exception {
        familyDay(tomorrow(21), Instant.parse(tomorrow(21)).plus(Duration.ofHours(2)).toString())
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$['details']['fields']['slots[0].endsAt']")
                        .value("A time slot is within one day, from 6:00 to 22:00."));
        familyDay(tomorrow(5), tomorrow(8)).andExpect(status().isBadRequest());
        familyDay(tomorrow(20), Instant.parse(tomorrow(20)).plus(Duration.ofHours(8)).toString())
                .andExpect(status().isBadRequest());
        familyDay(tomorrow(6), tomorrow(22)).andExpect(status().isCreated());
        stay.livesIn(24, "A-304", "A", true);
        Visit v = visit(24);
        slot(v.slot(), "1 day", "25 hours");
        stay.livesIn(25, "A-304", "B", true);
        register(25, v.day(), v.slot(), "R2-D2 ^^").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$['details']['fields']['guests[0].fullName']")
                        .value("A name has only letters, spaces, apostrophes and hyphens."));
    }

    /** TC-OPS-704 (R12): reopening starts a new deadline; the student withdraws a request nobody started. */
    @Test
    void reopenAndWithdraw() throws Exception {
        stay.livesIn(26, "A-305", "A", true);
        stay.livesIn(27, "A-306", "A", true);
        String student = bearer(mvc, StayFlow.student(26));
        String code = report(student);
        jdbc.sql("""
                UPDATE mnt_request SET assignee_id = (SELECT min(id) FROM auth_user), status = 'RESOLVED',
                       resolved_at = now(), sla_due_at = now() - interval '1 day' WHERE code = :c
                """).param("c", code).update();
        stay.postJson("/maintenance-requests/" + code + "/confirm", student, "{\"fixed\":false}")
                .andExpect(status().isNoContent());
        assertThat(jdbc.sql("SELECT sla_due_at > now() AND status = 'ASSIGNED' FROM mnt_request WHERE code = :c")
                .param("c", code).query(Boolean.class).single()).isTrue();
        stay.postJson("/maintenance-requests/" + code + "/withdraw", bearer(mvc, StayFlow.student(27)), "{}")
                .andExpect(status().isNotFound());
        stay.postJson("/maintenance-requests/" + code + "/withdraw", student, "{}").andExpect(status().isNoContent());
        getAs("/maintenance-requests/" + code, student).andExpect(jsonPath("$.status").value("Closed"));
        String started = report(student);
        jdbc.sql("UPDATE mnt_request SET assignee_id = (SELECT min(id) FROM auth_user), status = 'IN_PROGRESS' WHERE code = :c")
                .param("c", started).update();
        stay.postJson("/maintenance-requests/" + started + "/withdraw", student, "{}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REQUEST_STARTED"));
    }

    private String report(String student) throws Exception {
        return read(mvc.perform(multipart("/maintenance-requests").header(HttpHeaders.AUTHORIZATION, student)
                .param("title", "Tap").param("description", "Leaks").param("location", "Bathroom")
                .param("urgency", "Normal").param("category", "Plumbing")).andExpect(status().isOk()), "$.id");
    }

    /** TC-OPS-705 (R13, FU1): a saved Room opens again before the run is sent; the Rooms left out become a follow-up. */
    @Test
    void inspectionFollowUp() throws Exception {
        long me = stay.userId(STAFF_A);
        stay.postJson("/inspection-schedules", manager, """
                {"block":"A","name":"Floor 5","checklistId":"CL-ROOM","scope":"FLOOR_5","repeat":"WEEKLY",
                 "assignee":"%d","dueWithinDays":3,"createRequests":true,"notifyResidents":false}""".formatted(me))
                .andExpect(status().isOk());
        String run = read(getAs("/inspection-runs?block=A", staff), "$.items[0].id");
        String room = read(getAs("/inspection-runs/" + run + "/rooms?pageSize=100", staff), "$.items[0].room");
        String path = "/inspection-runs/" + run + "/rooms/" + room;
        stay.postJson(path + "/reopen", staff, "{}").andExpect(status().isConflict());
        stay.postJson(path + "/unreachable", staff, "{}").andExpect(status().isNoContent());
        stay.postJson(path + "/reopen", staff, "{}").andExpect(status().isNoContent());
        getAs("/inspection-runs/" + run + "/rooms?pageSize=100", staff)
                .andExpect(jsonPath("$.items[0].status").value("To do"));
        stay.postJson("/inspection-runs/" + run + "/submit", staff, "{\"confirmed\":true}").andExpect(status().isNoContent());
        List<Long> followUps = jdbc.sql("SELECT id FROM mnt_inspection_run WHERE follow_up_of = :r")
                .param("r", Long.parseLong(run.substring(4))).query(Long.class).list();
        assertThat(followUps).hasSize(1);
        String next = "INS-" + followUps.getFirst();
        getAs("/inspection-runs/" + next + "/rooms?pageSize=100", staff).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].room").value(room));
        stay.postJson("/inspection-runs/" + next + "/submit", staff, "{\"confirmed\":true}").andExpect(status().isNoContent());
        assertThat(jdbc.sql("SELECT count(*) FROM mnt_inspection_run WHERE follow_up_of = :r")
                .param("r", followUps.getFirst()).query(Long.class).single()).isZero();
    }

    private long item(String asset) {
        return jdbc.sql("SELECT id FROM inv_furniture_item WHERE asset_code = :c").param("c", asset)
                .query(Long.class).single();
    }

    /** TC-OPS-706 (FU2): an item found good again is In use again, with its history. */
    @Test
    void foundGoodAgain() throws Exception {
        long item = item("WH-A302-1");
        long by = stay.userId(STAFF_A);
        events.publishEvent(new FurnitureDamaged(item, "DAMAGED", "Broken", by));
        events.publishEvent(new FurnitureDamaged(item, "GOOD", "Works again", by));
        getAs("/furniture/" + item, staff).andExpect(jsonPath("$.item.status").value("In use"))
                .andExpect(jsonPath("$.history[0].to").value("In use"));
    }

    /** TC-OPS-707 (FU3): an item is disposed with a reason. */
    @Test
    void disposedWithAReason() throws Exception {
        putAs("/furniture/" + item("WH-A303-1"), staff, "{\"status\":\"Disposed\"}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.fields.reason").value("Write why this item is disposed."));
    }

    /** TC-OPS-708 (FU4): a planned move into a Room no longer used cannot be finished. */
    @Test
    void moveIntoARetiredRoom() throws Exception {
        long item = item("WH-A304-1");
        stay.postJson("/furniture/moves", staff,
                "{\"items\":[\"%d\"],\"toRoom\":\"A-310\",\"reason\":\"Swap\",\"planned\":true}".formatted(item))
                .andExpect(status().isOk());
        long move = jdbc.sql("SELECT id FROM inv_furniture_move WHERE item_id = :i AND status = 'PLANNED'").param("i", item)
                .query(Long.class).single();
        jdbc.sql("UPDATE inv_room SET status = 'RETIRED' WHERE code = 'A-310'").update();
        try {
            stay.postJson("/furniture/moves/" + move + "/done", staff, "{}").andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("ROOM_RETIRED"));
        } finally {
            jdbc.sql("UPDATE inv_room SET status = 'IN_SERVICE' WHERE code = 'A-310'").update();
        }
    }
}
