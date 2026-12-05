package vn.fpt.campusstay.service.assignment;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

/** The rule-based engine alone, without a database (TC-ASG-001…006). */
class AssignmentEngineTest {

    private static final long TWO_BED = 1;
    private static final long FOUR_BED = 2;
    private static final long STANDARD = 7;
    private static final Instant T0 = Instant.parse("2031-01-01T00:00:00Z");

    private static AssignmentEngine.Settings settings() {
        Map<String, BigDecimal> weights = new LinkedHashMap<>();
        weights.put("MAJOR", new BigDecimal("0.5"));
        weights.put("COHORT", new BigDecimal("0.3"));
        weights.put("REGION", new BigDecimal("0.2"));
        return new AssignmentEngine.Settings(List.of("PRIORITY_GROUP", "SUBMITTED_AT"), weights, new BigDecimal("1.2"));
    }

    private static List<AssignmentEngine.Bed> room(long roomId, String code, String gender, long type, int beds,
            long firstBedId) {
        return IntStream.range(0, beds)
                .mapToObj(i -> new AssignmentEngine.Bed(firstBedId + i, String.valueOf((char) ('A' + i)), roomId, code, 10,
                        gender, beds, type, STANDARD))
                .toList();
    }

    private static AssignmentEngine.Applicant applicant(long id, long type, Long partner, int minutes, int rank,
            String major, String ineligible) {
        return new AssignmentEngine.Applicant(id, 100 + id, "M", type, STANDARD, partner, T0.plusSeconds(60L * minutes),
                rank, new AssignmentEngine.Profile(major, "K19", "NORTH", "S3"), Map.of(), ineligible, false);
    }

    private static Map<Long, AssignmentEngine.Placement> byApp(List<AssignmentEngine.Placement> placements) {
        return placements.stream().collect(Collectors.toMap(AssignmentEngine.Placement::applicationId,
                Function.identity()));
    }

    /**
     * TC-ASG-001 (Round 1 since 05/12/2026): an invited pair shares an empty 2-bed Room; a single student alone cannot
     * fill a Room and no empty Room is left: left out with NO_ROOM.
     */
    @Test
    void pairFirstIntoEmptyTwoBedRoom() {
        AssignmentEngine engine = new AssignmentEngine(settings(), room(1, "A-101", "M", TWO_BED, 2, 1), Map.of());
        Map<Long, AssignmentEngine.Placement> result = byApp(engine.runRound1(List.of(
                applicant(3, TWO_BED, null, 9, Integer.MAX_VALUE, "SE", null),
                applicant(1, TWO_BED, 2L, 5, Integer.MAX_VALUE, "SE", null),
                applicant(2, TWO_BED, 1L, 6, Integer.MAX_VALUE, "AI", null))));

        assertThat(result.get(1L).bedId()).isEqualTo(1L);
        assertThat(result.get(2L).bedId()).isEqualTo(2L);
        assertThat(result.get(3L).bedId()).isNull();
        assertThat(result.get(3L).issue()).isEqualTo("NO_ROOM");
        assertThat(result.get(3L).leftOut()).isTrue();
    }

    /** TC-ASG-002: a student who is no longer eligible is flagged and never placed. */
    @Test
    void ineligibleStudentIsFlagged() {
        AssignmentEngine engine = new AssignmentEngine(settings(), room(1, "A-105", "M", FOUR_BED, 4, 1), Map.of());
        AssignmentEngine.Placement p = engine.runRound1(List.of(
                applicant(1, FOUR_BED, null, 0, 0, "SE", "Has an overdue Invoice."))).getFirst();

        assertThat(p.bedId()).isNull();
        assertThat(p.issue()).isEqualTo("NOT_ELIGIBLE");
        assertThat(p.tone()).isEqualTo("DANGER");
        assertThat(p.reason()).isEqualTo("Has an overdue Invoice.");
    }

    /** TC-ASG-003: an invited partner who is not in the run blocks the pair (PARTNER_NOT_READY). */
    @Test
    void partnerNotReady() {
        AssignmentEngine engine = new AssignmentEngine(settings(), room(1, "A-101", "M", TWO_BED, 2, 1), Map.of());
        AssignmentEngine.Placement p = engine.runRound1(List.of(applicant(1, TWO_BED, 99L, 0, 0, "SE", null))).getFirst();

        assertThat(p.bedId()).isNull();
        assertThat(p.issue()).isEqualTo("PARTNER_NOT_READY");
    }

    // ---------------------------------------------------------------- Round 2: free Beds first, then empty Rooms

    private static AssignmentEngine.Applicant mover(long id, long type, int rank) {
        return new AssignmentEngine.Applicant(id, 100 + id, "M", type, STANDARD, null, T0.plusSeconds(60L * id), rank,
                new AssignmentEngine.Profile("SE", "K19", "NORTH", "S3"), Map.of(), null, true);
    }

    /** TC-ASG-004 (Round 2): among Rooms someone holds, a student joins the one whose occupant fits best. */
    @Test
    void bestFitRoom() {
        List<AssignmentEngine.Bed> beds = new ArrayList<>(room(1, "A-105", "M", FOUR_BED, 4, 1).subList(1, 4));
        beds.addAll(room(2, "A-106", "M", FOUR_BED, 4, 11).subList(1, 4));
        Map<Long, List<AssignmentEngine.Profile>> occupied = Map.of(
                1L, List.of(new AssignmentEngine.Profile("BA", "K21", "MEKONG", "S5")),
                2L, List.of(new AssignmentEngine.Profile("SE", "K19", "NORTH", "S3")));
        AssignmentEngine.Placement p = new AssignmentEngine(settings(), beds, occupied)
                .runRound2(List.of(applicant(1, FOUR_BED, null, 0, 0, "SE", null))).getFirst();

        assertThat(p.bedId()).isEqualTo(12L);
        assertThat(p.fit()).isEqualByComparingTo("1.0000");
        assertThat(p.issue()).isNull();
    }

    /** TC-ASG-400 (Round 2): a free Bed in a held Room is used before an empty Room, even with a low fit. */
    @Test
    void startedRoomsFillBeforeEmptyOnes() {
        List<AssignmentEngine.Bed> beds = new ArrayList<>(room(1, "A-105", "M", FOUR_BED, 4, 1).subList(1, 4));
        beds.addAll(room(2, "A-106", "M", FOUR_BED, 4, 11));
        Map<Long, List<AssignmentEngine.Profile>> stranger = Map.of(
                1L, List.of(new AssignmentEngine.Profile("BA", "K21", "MEKONG", "S5")));
        AssignmentEngine.Placement p = new AssignmentEngine(settings(), beds, stranger)
                .runRound2(List.of(applicant(1, FOUR_BED, null, 0, 0, "SE", null))).getFirst();

        assertThat(p.bedId()).isEqualTo(2L);
        assertThat(p.issue()).isEqualTo("LOW_FIT");
    }

    /** TC-ASG-725: a 4-bed Room with three occupants is filled before an empty 4-bed Room is opened. */
    @Test
    void round2FillsHeldRoomsBeforeEmptyOnes() {
        List<AssignmentEngine.Bed> beds = new ArrayList<>(room(1, "A-105", "M", FOUR_BED, 4, 1).subList(3, 4));
        beds.addAll(room(2, "A-106", "M", FOUR_BED, 4, 11));
        AssignmentEngine.Profile p = new AssignmentEngine.Profile("SE", "K19", "NORTH", "S3");
        AssignmentEngine.Placement placed = new AssignmentEngine(settings(), beds, Map.of(1L, List.of(p, p, p)))
                .runRound2(List.of(applicant(1, FOUR_BED, null, 0, 0, "SE", null))).getFirst();

        assertThat(placed.bedId()).isEqualTo(4L);
    }

    /** TC-ASG-726: Round 2 may open an empty Room for one student (partly filled). */
    @Test
    void round2OpensAnEmptyRoomPartly() {
        AssignmentEngine.Placement placed = new AssignmentEngine(settings(), room(1, "A-105", "M", FOUR_BED, 4, 1),
                Map.of()).runRound2(List.of(applicant(1, FOUR_BED, null, 0, 0, "SE", null))).getFirst();

        assertThat(placed.bedId()).isEqualTo(1L);
        assertThat(placed.leftOut()).isFalse();
    }

    /** TC-ASG-727: students moved from Round 1 go before new Round-2 students, whatever their rank and Deposit time. */
    @Test
    void round2PlacesMoversBeforeNewStudents() {
        Map<Long, AssignmentEngine.Placement> result = byApp(new AssignmentEngine(settings(),
                room(1, "A-101", "M", TWO_BED, 2, 1).subList(1, 2),
                Map.of(1L, List.of(new AssignmentEngine.Profile("SE", "K19", "NORTH", "S3"))))
                .runRound2(List.of(applicant(1, TWO_BED, null, 0, 0, "SE", null), mover(9, TWO_BED, 5))));

        assertThat(result.get(9L).bedId()).isEqualTo(2L);
        assertThat(result.get(1L).issue()).isEqualTo("NO_BED");
        assertThat(result.get(1L).leftOut()).isTrue();
    }

    /** TC-ASG-728: two students and two empty 4-bed Rooms: the Room opened first is filled first (lowest code). */
    @Test
    void round2KeepsOpenedRoomsTogether() {
        List<AssignmentEngine.Bed> beds = new ArrayList<>(room(1, "A-105", "M", FOUR_BED, 4, 1));
        beds.addAll(room(2, "A-106", "M", FOUR_BED, 4, 11));
        Map<Long, AssignmentEngine.Placement> result = byApp(new AssignmentEngine(settings(), beds, Map.of())
                .runRound2(List.of(applicant(1, FOUR_BED, null, 0, 0, "SE", null),
                        applicant(2, FOUR_BED, null, 1, 0, "AI", null))));

        assertThat(result.get(1L).bedId()).isBetween(1L, 4L);
        assertThat(result.get(2L).bedId()).isBetween(1L, 4L);
    }

    /** TC-ASG-729: a pair needs a whole empty 2-bed Room, also in Round 2. */
    @Test
    void round2PairNeedsAnEmptyTwoBedRoom() {
        Map<Long, AssignmentEngine.Placement> result = byApp(new AssignmentEngine(settings(),
                room(1, "A-101", "M", TWO_BED, 2, 1).subList(1, 2),
                Map.of(1L, List.of(new AssignmentEngine.Profile("SE", "K19", "NORTH", "S3"))))
                .runRound2(List.of(applicant(1, TWO_BED, 2L, 0, 0, "SE", null),
                        applicant(2, TWO_BED, 1L, 1, 0, "SE", null))));

        assertThat(result.get(1L).issue()).isEqualTo("NO_BED");
        assertThat(result.get(2L).issue()).isEqualTo("NO_BED");
    }

    /** TC-ASG-005: the same input gives the same proposal. */
    @Test
    void determinism() {
        List<AssignmentEngine.Applicant> applicants = List.of(
                applicant(1, TWO_BED, null, 0, Integer.MAX_VALUE, "SE", null),
                applicant(2, TWO_BED, null, 9, 0, "AI", null),
                applicant(3, TWO_BED, null, 4, 1, "SE", null));
        List<AssignmentEngine.Placement> first = new AssignmentEngine(settings(),
                room(1, "A-101", "M", TWO_BED, 2, 1), Map.of()).runRound1(applicants);
        List<AssignmentEngine.Placement> second = new AssignmentEngine(settings(),
                room(1, "A-101", "M", TWO_BED, 2, 1), Map.of()).runRound1(applicants);

        assertThat(second).isEqualTo(first);
    }

    /** TC-ASG-006: a full group with few shared attributes is kept and marked LOW_FIT (information only). */
    @Test
    void lowFitIsInformation() {
        AssignmentEngine engine = new AssignmentEngine(settings(), room(1, "A-101", "M", TWO_BED, 2, 1), Map.of());
        AssignmentEngine.Placement p = engine.runRound1(List.of(applicant(1, TWO_BED, null, 0, 0, "SE", null),
                new AssignmentEngine.Applicant(2, 102, "M", TWO_BED, STANDARD, null, T0, 1,
                        new AssignmentEngine.Profile("BA", "K21", "MEKONG", "S5"), Map.of(), null, false)))
                .getFirst();

        assertThat(p.bedId()).isNotNull();
        assertThat(p.issue()).isEqualTo("LOW_FIT");
        assertThat(p.tone()).isEqualTo("INFO");
        assertThat(engine.freeBeds("M", TWO_BED, STANDARD)).isZero();
    }

    // ---------------------------------------------------------------- Round 1: full groups in empty Rooms

    private static List<AssignmentEngine.Bed> rooms(int count, long type, int beds) {
        List<AssignmentEngine.Bed> all = new ArrayList<>();
        for (int r = 1; r <= count; r++) {
            all.addAll(room(r, "A-1%02d".formatted(r), "M", type, beds, r * 10L));
        }
        return all;
    }

    private static Map<Long, Long> roomOf(List<AssignmentEngine.Bed> beds) {
        return beds.stream().collect(Collectors.toMap(AssignmentEngine.Bed::bedId, AssignmentEngine.Bed::roomId));
    }

    /** TC-ASG-719: five students for 2-bed Rooms: two full Rooms, the last-ranked one is left out (NO_GROUP). */
    @Test
    void round1PlacesOnlyFullGroups() {
        List<AssignmentEngine.Applicant> five = IntStream.rangeClosed(1, 5)
                .mapToObj(i -> applicant(i, TWO_BED, null, i, 0, "SE", null)).toList();
        Map<Long, AssignmentEngine.Placement> result = byApp(new AssignmentEngine(settings(), rooms(3, TWO_BED, 2),
                Map.of()).runRound1(five));

        assertThat(result.values().stream().filter(p -> p.bedId() != null).count()).isEqualTo(4);
        assertThat(result.get(5L).issue()).isEqualTo("NO_GROUP");
        assertThat(result.get(5L).leftOut()).isTrue();
        assertThat(result.get(5L).tone()).isEqualTo("WARNING");
    }

    /** TC-ASG-720: Round 1 never uses a Room someone holds for the Term. */
    @Test
    void round1SkipsRoomsSomeoneHolds() {
        Map<Long, List<AssignmentEngine.Profile>> occupied = Map.of(
                1L, List.of(new AssignmentEngine.Profile("SE", "K19", "NORTH", "S3")));
        Map<Long, AssignmentEngine.Placement> result = byApp(new AssignmentEngine(settings(),
                room(1, "A-101", "M", FOUR_BED, 4, 1).subList(1, 4), occupied).runRound1(List.of(
                        applicant(1, FOUR_BED, null, 0, 0, "SE", null), applicant(2, FOUR_BED, null, 1, 0, "SE", null))));

        assertThat(result.values()).allMatch(p -> p.bedId() == null && "NO_ROOM".equals(p.issue()) && p.leftOut());
    }

    /** TC-ASG-721: six students, two empty 2-bed Rooms: the first four by rank get in, the last two NO_ROOM. */
    @Test
    void round1LeavesTheLastRankedWhenRoomsRunOut() {
        List<AssignmentEngine.Applicant> six = IntStream.rangeClosed(1, 6)
                .mapToObj(i -> applicant(i, TWO_BED, null, 0, i, "SE", null)).toList();
        Map<Long, AssignmentEngine.Placement> result = byApp(new AssignmentEngine(settings(), rooms(2, TWO_BED, 2),
                Map.of()).runRound1(six));

        assertThat(List.of(1L, 2L, 3L, 4L)).allMatch(id -> result.get(id).bedId() != null);
        assertThat(List.of(5L, 6L)).allMatch(id -> "NO_ROOM".equals(result.get(id).issue()));
    }

    /** TC-ASG-722: a pair ranks by its later-ranked member, so two better-ranked singles take the only Room. */
    @Test
    void round1RanksAPairByItsLaterMember() {
        Map<Long, AssignmentEngine.Placement> result = byApp(new AssignmentEngine(settings(), rooms(1, TWO_BED, 2),
                Map.of()).runRound1(List.of(
                        applicant(1, TWO_BED, null, 0, 1, "SE", null),
                        applicant(2, TWO_BED, null, 0, 2, "SE", null),
                        applicant(3, TWO_BED, 4L, 0, 0, "SE", null),
                        applicant(4, TWO_BED, 3L, 0, 3, "SE", null))));

        assertThat(result.get(1L).bedId()).isNotNull();
        assertThat(result.get(2L).bedId()).isNotNull();
        assertThat(result.get(3L).issue()).isEqualTo("NO_ROOM");
        assertThat(result.get(4L).issue()).isEqualTo("NO_ROOM");
    }

    /** TC-ASG-723: the chosen students are split into Rooms by fit, not by rank. */
    @Test
    void round1SplitsByFitNotByRank() {
        List<AssignmentEngine.Bed> beds = rooms(2, TWO_BED, 2);
        Map<Long, AssignmentEngine.Placement> result = byApp(new AssignmentEngine(settings(), beds, Map.of())
                .runRound1(List.of(
                        applicant(1, TWO_BED, null, 0, 0, "SE", null),
                        applicant(2, TWO_BED, null, 0, 1, "AI", null),
                        applicant(3, TWO_BED, null, 0, 2, "SE", null),
                        applicant(4, TWO_BED, null, 0, 3, "AI", null))));
        Map<Long, Long> room = roomOf(beds);

        assertThat(room.get(result.get(1L).bedId())).isEqualTo(room.get(result.get(3L).bedId()));
        assertThat(room.get(result.get(2L).bedId())).isEqualTo(room.get(result.get(4L).bedId()));
        assertThat(room.get(result.get(1L).bedId())).isNotEqualTo(room.get(result.get(2L).bedId()));
    }

    /** TC-ASG-724: who gets in is decided by rank; a better fit with the first student does not jump the queue. */
    @Test
    void round1PriorityDecidesWhoGetsIn() {
        Map<Long, AssignmentEngine.Placement> result = byApp(new AssignmentEngine(settings(), rooms(1, TWO_BED, 2),
                Map.of()).runRound1(List.of(
                        applicant(1, TWO_BED, null, 0, 0, "SE", null),
                        applicant(2, TWO_BED, null, 0, 1, "AI", null),
                        applicant(3, TWO_BED, null, 0, 2, "SE", null))));

        assertThat(result.get(1L).bedId()).isNotNull();
        assertThat(result.get(2L).bedId()).isNotNull();
        assertThat(result.get(3L).leftOut()).isTrue();
    }

    // ---------------------------------------------------------------- gender and Block separation (BE-ASG-24)

    private static final long BLOCK_A = 10; // room() puts every Bed in building 10
    private static final long BLOCK_B = 20;

    /** A Room of another Block: same as {@link #room} with its own building id. */
    private static List<AssignmentEngine.Bed> roomIn(long buildingId, long roomId, String code, String gender, long type,
            int beds, long firstBedId) {
        return IntStream.range(0, beds)
                .mapToObj(i -> new AssignmentEngine.Bed(firstBedId + i, String.valueOf((char) ('A' + i)), roomId, code,
                        buildingId, gender, beds, type, STANDARD))
                .toList();
    }

    private static AssignmentEngine.Applicant of(long id, String gender, long type, Long partner) {
        return new AssignmentEngine.Applicant(id, 100 + id, gender, type, STANDARD, partner, T0.plusSeconds(60L * id),
                Integer.MAX_VALUE, new AssignmentEngine.Profile("SE", "K19", "NORTH", "S3"), Map.of(), null, false);
    }

    /** TC-ASG-600: a female applicant next to free male-Block Beds only is never placed there (Round 1: NO_ROOM). */
    @Test
    void femaleApplicantNeverGetsAMaleBlockBed() {
        AssignmentEngine engine = new AssignmentEngine(settings(), room(1, "A-105", "M", FOUR_BED, 4, 1), Map.of());
        AssignmentEngine.Placement p = engine.runRound1(List.of(of(1, "F", FOUR_BED, null))).getFirst();

        assertThat(p.bedId()).isNull();
        assertThat(p.buildingId()).isNull();
        assertThat(p.issue()).isEqualTo("NO_ROOM");
        assertThat(engine.freeBeds("M", FOUR_BED, STANDARD)).isEqualTo(4);
        assertThat(engine.freeBeds("F", FOUR_BED, STANDARD)).isZero();
    }

    /**
     * TC-ASG-601: mixed applicants (singles and an invited pair of each gender) over two Blocks: everyone lands in the
     * Block of their gender, nobody shares a Room with the other gender, and the overflow of one gender is left out
     * even though the other Block still has free Beds.
     */
    @Test
    void mixedApplicantsStayInTheBlockOfTheirGender() {
        List<AssignmentEngine.Bed> beds = new ArrayList<>();
        beds.addAll(roomIn(BLOCK_A, 1, "A-101", "M", TWO_BED, 2, 1));
        beds.addAll(roomIn(BLOCK_A, 2, "A-105", "M", FOUR_BED, 4, 11));
        beds.addAll(roomIn(BLOCK_B, 3, "B-101", "F", TWO_BED, 2, 21));
        beds.addAll(roomIn(BLOCK_B, 4, "B-105", "F", FOUR_BED, 4, 31));
        Map<Long, String> genderOfBed = new java.util.HashMap<>();
        Map<Long, Long> roomOfBed = new java.util.HashMap<>();
        beds.forEach(b -> {
            genderOfBed.put(b.bedId(), b.gender());
            roomOfBed.put(b.bedId(), b.roomId());
        });
        List<AssignmentEngine.Applicant> applicants = new ArrayList<>(List.of(
                of(1, "M", TWO_BED, 2L), of(2, "M", TWO_BED, 1L), of(3, "F", TWO_BED, 4L), of(4, "F", TWO_BED, 3L)));
        // Six women for four 4-bed Beds in Block B (two too many); two men for four in Block A.
        for (long id = 5; id <= 10; id++) {
            applicants.add(of(id, "F", FOUR_BED, null));
        }
        applicants.add(of(11, "M", FOUR_BED, null));
        applicants.add(of(12, "M", FOUR_BED, null));
        Map<Long, String> genderOfApp = new java.util.HashMap<>();
        applicants.forEach(a -> genderOfApp.put(a.applicationId(), a.gender()));

        Map<Long, AssignmentEngine.Placement> result = byApp(new AssignmentEngine(settings(), beds, Map.of())
                .runRound1(applicants));

        Map<Long, java.util.Set<String>> gendersPerRoom = new java.util.HashMap<>();
        result.values().stream().filter(p -> p.bedId() != null).forEach(p -> {
            String gender = genderOfApp.get(p.applicationId());
            assertThat(genderOfBed.get(p.bedId())).as("Bed of application %d", p.applicationId()).isEqualTo(gender);
            assertThat(p.buildingId()).isEqualTo(gender.equals("M") ? BLOCK_A : BLOCK_B);
            gendersPerRoom.computeIfAbsent(roomOfBed.get(p.bedId()), k -> new java.util.HashSet<>()).add(gender);
        });
        assertThat(gendersPerRoom.values()).allMatch(g -> g.size() == 1);
        assertThat(result.get(1L).bedId()).isIn(1L, 2L);
        assertThat(result.get(3L).bedId()).isIn(21L, 22L);
        // Round 1: four of the six women fill B-105, two are left with no Room; two men cannot fill A-105.
        assertThat(result.values().stream().filter(p -> p.bedId() != null).count()).isEqualTo(8);
        assertThat(result.values().stream().filter(p -> "NO_ROOM".equals(p.issue())))
                .extracting(p -> genderOfApp.get(p.applicationId())).containsExactly("F", "F");
        assertThat(result.values().stream().filter(p -> "NO_GROUP".equals(p.issue())))
                .extracting(p -> genderOfApp.get(p.applicationId())).containsExactly("M", "M");
    }

    /**
     * TC-ASG-602: resolving one conflict ({@code placeSingle}, the Manager's "another Room Type") also keeps the
     * gender: a female student asking for a 2-bed Room gets nothing while only male 2-bed Rooms are free.
     */
    @Test
    void conflictResolutionKeepsTheGender() {
        List<AssignmentEngine.Bed> beds = new ArrayList<>(roomIn(BLOCK_A, 1, "A-101", "M", TWO_BED, 2, 1));
        beds.addAll(roomIn(BLOCK_B, 3, "B-105", "F", FOUR_BED, 4, 31));
        AssignmentEngine engine = new AssignmentEngine(settings(), beds, Map.of());

        assertThat(engine.placeSingle(of(1, "F", FOUR_BED, null), TWO_BED, STANDARD)).isEmpty();
        AssignmentEngine.Placement fourBed = engine.placeSingle(of(1, "F", FOUR_BED, null), FOUR_BED, STANDARD).orElseThrow();
        assertThat(fourBed.bedId()).isBetween(31L, 34L);
        assertThat(fourBed.buildingId()).isEqualTo(BLOCK_B);
    }
}
