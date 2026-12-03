package vn.fpt.campusstay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.fpt.campusstay.StayFlow.student;
import static vn.fpt.campusstay.TestAuth.MANAGER_A;
import static vn.fpt.campusstay.TestAuth.STAFF_A;
import static vn.fpt.campusstay.TestAuth.bearer;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import vn.fpt.campusstay.config.TimeConfig;
import vn.fpt.campusstay.service.assignment.RenewalService;

/** Field and id checks of moves, terminations, late check-ins, room readings and check-out charges (TC-ASG-710…715). */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(PostgresTestcontainer.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AssignmentRulesIT {

    private static final byte[] PNG = { (byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0x0D, 'I', 'H',
            'D', 'R' };
    private static final String[] NOT_IDS = { "\"\"", "\"abc\"", "\"1234567890123456789\"", "null" };

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    RenewalService renewals;

    StayFlow stay;
    RenewalFlow renewal;
    String manager;
    String staff;

    @BeforeEach
    void openTerm() throws Exception {
        ApplyFlow flow = new ApplyFlow(mvc, jdbc);
        stay = new StayFlow(mvc, jdbc, flow, flow.openTerm());
        renewal = new RenewalFlow(jdbc, stay);
        renewal.openNextTerm();
        renewal.reset();
        manager = bearer(mvc, MANAGER_A);
        staff = bearer(mvc, STAFF_A);
    }

    private static String day(int plusDays) {
        return LocalDate.now(TimeConfig.CAMPUS_ZONE).plusDays(plusDays).toString();
    }

    private ResultActions getAs(String path, String auth) throws Exception {
        return mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, auth));
    }

    private ResultActions refused(ResultActions result, String field) throws Exception {
        return result.andExpect(status().isBadRequest()).andExpect(jsonPath("$.details.fields." + field).exists());
    }

    /** TC-ASG-710: an operational move checks the Bed, the reason, the note and what happens to the next-Term Bed. */
    @Test
    void operationalMoveFields() throws Exception {
        renewal.resident(3, "A-101", "A", 2);
        renewals.openDue();
        String allocation = JsonPath.read(getAs("/operational-moves/options?q=SE190003", staff)
                .andReturn().getResponse().getContentAsString(), "$.allocationId");
        getAs("/operational-moves/options", staff).andExpect(status().is4xxClientError());
        getAs("/operational-moves/options?q=SE199999", staff).andExpect(status().isNotFound());
        String move = "{\"allocationId\":\"" + allocation + "\",\"bedId\":%s,\"reason\":\"Safety\",\"note\":%s,"
                + "\"nextTerm\":%s,\"fromElectricity\":10,\"fromWater\":1,\"toElectricity\":20,\"toWater\":2}";
        for (String bad : NOT_IDS) {
            stay.postJson("/operational-moves", staff, "{\"allocationId\":" + bad
                    + ",\"bedId\":\"A-102-A\",\"reason\":\"Safety\"}").andExpect(status().is4xxClientError());
        }
        for (String bad : new String[] { "null", "\" \"" }) {
            refused(stay.postJson("/operational-moves", staff, move.formatted(bad, "null", "null")), "bedId");
        }
        refused(stay.postJson("/operational-moves", staff, move.formatted("\"A-102-A\"", "\"" + "x".repeat(501) + "\"",
                "null")), "note");
        refused(stay.postJson("/operational-moves", staff, move.formatted("\"A-102-A\"", "null", "\"maybe\"")), "nextTerm");
        // Not a Bed of another free Room.
        stay.postJson("/operational-moves", staff, move.formatted("\"A-101-B\"", "null", "null"))
                .andExpect(status().is4xxClientError());
        stay.postJson("/operational-moves", staff, move.formatted("\"Z-999-Z\"", "null", "null"))
                .andExpect(status().is4xxClientError());
        stay.postJson("/operational-moves", staff, move.formatted("\"a-102-a\"", "\"Water leak\"", "\"keep\""))
                .andExpect(status().isOk()).andExpect(jsonPath("$.nextTerm").value("Kept"));
        getAs("/students/me/allocation", bearer(mvc, student(3)))
                .andExpect(jsonPath("$.allocation.room").value("A-102"))
                .andExpect(jsonPath("$.nextTerm.room").value("A-101"));
        getAs("/operational-moves?termId=" + stay.termId(), staff).andExpect(jsonPath("$.total").value(1));
    }

    /** TC-ASG-711: a termination checks its reason and note, and can only be cancelled by its own id. */
    @Test
    void terminationFields() throws Exception {
        stay.livesIn(11, "A-109", "A", true);
        refused(stay.postJson("/terminations", manager, "{\"studentCode\":\"SE190011\",\"reason\":\"Boredom\"}"), "reason");
        refused(stay.postJson("/terminations", manager, "{\"studentCode\":\"SE190011\",\"reason\":\"MANAGER\",\"note\":\"%s\"}"
                .formatted("x".repeat(501))), "note");
        stay.postJson("/terminations", manager, "{\"reason\":\"NOT_ENROLLED\"}").andExpect(status().is4xxClientError());
        stay.postJson("/terminations", manager, "{\"studentCode\":\"SE199999\",\"reason\":\"not enrolled\"}")
                .andExpect(status().isNotFound());
        String id = JsonPath.read(stay.postJson("/terminations", manager,
                "{\"studentCode\":\"SE190011\",\"reason\":\"not_enrolled\",\"note\":\" \"}").andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(), "$.id");
        getAs("/students/me/allocation", bearer(mvc, student(11)))
                .andExpect(jsonPath("$.termination.reason").value("Not enrolled"))
                .andExpect(jsonPath("$.termination.note").value((Object) null));
        getAs("/terminations?status=", manager).andExpect(jsonPath("$.total").value(1));
        getAs("/terminations?status=Cancelled", manager).andExpect(jsonPath("$.total").value(0));
        for (String bad : new String[] { "abc", "1234567890123456789", "999999" }) {
            stay.postJson("/terminations/" + bad + "/cancel", manager, "{\"reason\":\"Mistake\"}")
                    .andExpect(status().isNotFound());
        }
        stay.postJson("/terminations/" + id + "/cancel", manager, "{\"reason\":\"%s\"}".formatted("x".repeat(501)))
                .andExpect(status().isBadRequest());
        stay.postJson("/terminations/" + id + "/cancel", manager, "{\"reason\":\"Mistake\"}")
                .andExpect(status().isNoContent());
    }

    /** TC-ASG-712: a late check-in request and its decision are checked field by field. */
    @Test
    void lateCheckInFields() throws Exception {
        stay.livesIn(17, "A-302", "B", false);
        String auth = bearer(mvc, student(17));
        for (String[] bad : new String[][] { { "", day(2), "reason" }, { "Visa", "soon", "requestedFor" },
                { "Visa", day(-1), "requestedFor" } }) {
            refused(mvc.perform(multipart("/students/me/late-check-in").param("reason", bad[0]).param("requestedFor", bad[1])
                    .file(new MockMultipartFile("evidence", "a.png", "image/png", PNG))
                    .header(HttpHeaders.AUTHORIZATION, auth)), bad[2]);
            refused(mvc.perform(multipart("/late-check-ins").param("studentCode", "SE190017").param("reason", bad[0])
                    .param("requestedFor", bad[1]).header(HttpHeaders.AUTHORIZATION, staff)), bad[2]);
        }
        refused(mvc.perform(multipart("/students/me/late-check-in").param("reason", "Visa").param("requestedFor", day(2))
                .file(new MockMultipartFile("evidence", "a.png", "image/png", new byte[0]))
                .header(HttpHeaders.AUTHORIZATION, auth)), "evidence");
        mvc.perform(multipart("/late-check-ins").param("studentCode", "SE199999").param("reason", "Visa")
                .param("requestedFor", day(2)).header(HttpHeaders.AUTHORIZATION, staff)).andExpect(status().is4xxClientError());
        String id = JsonPath.read(mvc.perform(multipart("/late-check-ins").param("studentCode", "SE190017")
                .param("reason", "Visa").param("requestedFor", day(2)).header(HttpHeaders.AUTHORIZATION, staff))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.id");

        String path = "/late-check-ins/" + id + "/decision";
        for (String bad : new String[] { "abc", "1234567890123456789", "999999" }) {
            stay.postJson("/late-check-ins/" + bad + "/decision", manager, "{\"decision\":\"Rejected\",\"reason\":\"No\"}")
                    .andExpect(status().isNotFound());
        }
        stay.postJson(path, manager, "{}").andExpect(status().isBadRequest());
        stay.postJson(path, manager, "{\"decision\":\"Maybe\"}").andExpect(status().isBadRequest());
        for (String bad : new String[] { " ", "soon", day(-1) }) {
            refused(stay.postJson(path, manager, "{\"decision\":\"Approved\",\"deadline\":\"" + bad + "\"}"), "deadline");
        }
        for (String bad : new String[] { "null", "\" \"" }) {
            refused(stay.postJson(path, manager, "{\"decision\":\"Rejected\",\"reason\":" + bad + "}"), "reason");
        }
        refused(stay.postJson(path, manager, "{\"decision\":\"Approved\",\"deadline\":\"" + day(3)
                + "\",\"balanceDue\":\"soon\"}"), "balanceDue");
        jdbc.sql("UPDATE asg_allocation SET status = 'ENDED', ended_at = now() WHERE student_id = :s AND term_id = :t")
                .param("s", stay.userId(student(17))).param("t", stay.termId()).update();
        stay.postJson(path, manager, "{\"decision\":\"Approved\",\"deadline\":\"" + day(3) + "\"}")
                .andExpect(status().isConflict());
    }

    /** TC-ASG-713: the file of final meter readings reports each line it cannot use and saves the rest. */
    @Test
    void readingsFile() throws Exception {
        stay.livesIn(12, "A-108", "A", true);
        refused(readings(""), "file");
        refused(readings("room,water\nA-108,3\n"), "file");
        refused(readings("electricity,water\n1,3\n"), "file");
        refused(readings("room,electricity\nA-108,3\n"), "file");
        readings("phong,dien,nuoc\n,1,1\nA-108,,\nA-108,abc,3\nA-108,5\nA-108,-1,3\nA-999,1,1\n")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rooms").value(0))
                .andExpect(jsonPath("$.problems.length()").value(4));
        readings("room,electricity,water\na-108,\"10,5\",2\n").andExpect(status().isOk())
                .andExpect(jsonPath("$.rooms").value(1)).andExpect(jsonPath("$.students").value(1));
        getAs("/check-out/readings?termId=" + stay.termId(), staff)
                .andExpect(jsonPath("$.items[?(@.room == 'A-108')].electricity").value(10.5));
    }

    /**
     * TC-ASG-714: charges the student did not accept: kept before the check-out is completed, the charge counts in the
     * settlement; kept afterwards, it becomes a DAMAGE Invoice; dropped, nobody pays. Each is decided once.
     */
    @Test
    void managerDecidesCheckOutCharges() throws Exception {
        stay.livesIn(14, "A-205", "A", true);
        long allocation = jdbc.sql("SELECT id FROM asg_allocation WHERE student_id = :s AND status = 'ACTIVE'")
                .param("s", stay.userId(student(14))).query(Long.class).single();
        List<String> items = new ArrayList<>();
        for (int i = 1; i <= 3; i++) {
            items.add("furniture-" + jdbc.sql("""
                    INSERT INTO inv_furniture_item (asset_code, furniture_type_id, status, room_id, bed_id)
                    SELECT :code, t.id, 'IN_USE', r.id, b.id
                    FROM inv_furniture_type t, inv_room r JOIN inv_bed b ON b.room_id = r.id AND b.label = 'A'
                    WHERE t.code = 'DESK' AND r.code = 'A-205' RETURNING id
                    """).param("code", "DESK-TEST-A205-" + i).query(Long.class).single());
        }
        String item = "{\"itemId\":\"%s\",\"condition\":\"Damaged\",\"managerReview\":true}";
        record(allocation, item.formatted(items.get(0)) + "," + item.formatted(items.get(1)) + ","
                + item.formatted(items.get(2))).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0));
        getAs("/check-out-reviews?block=A", manager).andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.room == 'A-205')]", hasSize(3)));

        String path = "/check-out-reviews/" + allocation + "/";
        for (String note : new String[] { "", "x".repeat(301) }) {
            stay.postJson(path + items.get(0), manager, "{\"keep\":true,\"note\":\"" + note + "\"}")
                    .andExpect(status().isBadRequest());
        }
        stay.postJson(path + items.get(0), staff, "{\"keep\":true,\"note\":\"Seen\"}").andExpect(status().isForbidden());
        long price = jdbc.sql("SELECT unit_price FROM inv_furniture_type WHERE code = 'DESK'").query(Long.class).single();
        stay.postJson(path + items.get(0), manager, "{\"keep\":true,\"note\":\"Seen\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(price / 2));
        stay.postJson(path + items.get(0), manager, "{\"keep\":false,\"note\":\"Again\"}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NOTHING_TO_REVIEW"));
        stay.postJson(path + items.get(1), manager, "{\"keep\":false,\"note\":\"Old scratch\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(price / 2));

        stay.postJson("/check-out/" + allocation, staff,
                "{\"electricity\":10,\"water\":1,\"conditionGood\":false,\"keyReturned\":true,\"draft\":false}")
                .andExpect(status().isOk());
        stay.postJson(path + items.get(2), manager, "{\"keep\":true,\"note\":\"Seen\"}").andExpect(status().isOk());
        assertThat(jdbc.sql("SELECT amount FROM bil_invoice WHERE reference = :r AND type = 'DAMAGE'")
                .param("r", "CHECK_OUT-" + allocation + "-" + items.get(2).substring("furniture-".length()))
                .query(Long.class).single()).isEqualTo(price / 2);
        assertThat(jdbc.sql("SELECT count(*) FROM bil_invoice WHERE reference LIKE :r")
                .param("r", "CHECK_OUT-" + allocation + "-%").query(Long.class).single()).isEqualTo(1);
        record(allocation, "").andExpect(status().isConflict());
        for (String query : new String[] { "", "&q=SE190014", "&q=A-205", "&q=nobody", "&status=Completed", "&status=Draft",
                "&status=Overdue", "&reason=Termination", "&reason=End of Term" }) {
            getAs("/check-out?termId=" + stay.termId() + query, staff).andExpect(status().isOk());
        }
        refused(getAs("/check-out?termId=" + stay.termId() + "&reason=Dragons", staff), "reason");
    }

    /** TC-ASG-715: what the desk records on an item at check-out is checked. */
    @Test
    void checkOutFurnitureFields() throws Exception {
        stay.livesIn(15, "A-204", "A", true);
        long allocation = jdbc.sql("SELECT id FROM asg_allocation WHERE student_id = :s AND status = 'ACTIVE'")
                .param("s", stay.userId(student(15))).query(Long.class).single();
        long id = jdbc.sql("""
                INSERT INTO inv_furniture_item (asset_code, furniture_type_id, status, room_id, bed_id)
                SELECT 'DESK-TEST-A204', t.id, 'IN_USE', r.id, b.id
                FROM inv_furniture_type t, inv_room r JOIN inv_bed b ON b.room_id = r.id AND b.label = 'A'
                WHERE t.code = 'DESK' AND r.code = 'A-204' RETURNING id
                """).query(Long.class).single();
        String item = "{\"itemId\":\"furniture-" + id + "\",\"condition\":\"Damaged\"%s}";
        for (String bad : new String[] { ",\"amount\":5", ",\"amount\":5,\"overrideReason\":\" \"",
                ",\"amount\":5,\"overrideReason\":\"" + "x".repeat(301) + "\"", ",\"amount\":-1,\"overrideReason\":\"y\"",
                ",\"amount\":2000000000,\"overrideReason\":\"y\"", ",\"note\":\"" + "x".repeat(301) + "\"" }) {
            refused(record(allocation, item.formatted(bad)), "items");
        }
        refused(record(allocation, "{\"itemId\":\"furniture-999999\",\"condition\":\"Damaged\"}"), "items");
        record(allocation, item.formatted(",\"amount\":5000,\"overrideReason\":\"Small scratch\",\"note\":\" \""))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(5000));
        String claims = "/check-outs/" + allocation + "/damage-claims";
        String claim = "{\"itemId\":\"%s\",\"condition\":\"%s\"}";
        refused(stay.postJson(claims, staff, claim.formatted("furniture-" + id, "Good")), "condition");
        refused(stay.postJson(claims, staff, claim.formatted("furniture-999999", "Missing")), "itemId");
        refused(stay.postJson(claims, staff, claim.formatted("furniture-" + id, "Missing")), "itemId");
        String detail = "/check-out/" + allocation;
        getAs(detail + "?electricity=20&water=2", staff).andExpect(status().isOk());
        getAs(detail + "?electricity=20", staff).andExpect(status().isOk());
        for (String damage : new String[] { "{\"itemId\":\"abc\"}", "{\"itemId\":\"999999\",\"amount\":1}",
                "{\"itemId\":\"" + id + "\",\"amount\":-1}", "{\"itemId\":\"" + id + "\",\"amount\":2000000000}",
                "{\"itemId\":\"" + id + "\",\"note\":\"" + "x".repeat(301) + "\"}" }) {
            refused(stay.postJson(detail, staff, "{\"electricity\":10,\"water\":1,\"conditionGood\":false,"
                    + "\"keyReturned\":true,\"draft\":true,\"damages\":[" + damage + "]}"), "damages");
        }
    }

    private ResultActions record(long allocation, String items) throws Exception {
        return mvc.perform(put("/check-outs/" + allocation + "/furniture").header(HttpHeaders.AUTHORIZATION, staff)
                .contentType(MediaType.APPLICATION_JSON).content("{\"items\":[" + items + "],\"studentPresent\":false}"));
    }

    private ResultActions readings(String csv) throws Exception {
        return mvc.perform(multipart("/check-out/readings?termId=" + stay.termId())
                .file(new MockMultipartFile("file", "readings.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8)))
                .header(HttpHeaders.AUTHORIZATION, staff));
    }
}
