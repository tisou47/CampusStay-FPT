package vn.fpt.campusstay.service.assignment;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The rule-based assignment engine (architecture §12; two rounds, spec 2026-12-04). Deterministic: the same input
 * gives the same proposal. No database access, so it is unit-tested alone.
 * <ul>
 * <li>Eligibility: not enrolled or an overdue Invoice → {@code NOT_ELIGIBLE}; partner not ready →
 * {@code PARTNER_NOT_READY}. Both must be resolved by the Manager.</li>
 * <li>{@link #runRound1}: whole empty Rooms only, rank decides who gets in, fit splits them; the rest are left out
 * ({@code NO_GROUP}, {@code NO_ROOM}).</li>
 * <li>{@link #runRound2}: free Beds in Rooms someone holds first, then empty Rooms; students from Round 1 first; the
 * rest are left out ({@code NO_BED}).</li>
 * </ul>
 * Fit with the other occupants = weighted share of matching attributes (major, cohort, region), averaged, × the boost
 * when the student's Roommate preferences match, capped at 1; below {@link #LOW_FIT} it is marked (information only).
 */
final class AssignmentEngine {

    static final BigDecimal LOW_FIT = new BigDecimal("0.30");

    /**
     * A student to place. {@code preferences}: REGION, SEMESTER, MAJOR codes keyed region, semester, major.
     * {@code fromRound1}: a Round-2 student Round 1 could not place (placed before new Round-2 students).
     */
    record Applicant(long applicationId, long studentId, String gender, long roomTypeId, long roomClassId,
            Long partnerApplicationId, Instant submittedAt, int priorityRank, Profile profile,
            Map<String, String> preferences, String ineligibleReason, boolean fromRound1) {
    }

    /** What the fit compares. {@code semester} is {@code S<n>}. */
    record Profile(String major, String cohort, String region, String semester) {
    }

    record Bed(long bedId, String label, long roomId, String roomCode, long buildingId, String gender, int roomBeds,
            long roomTypeId, long roomClassId) {
    }

    record Settings(List<String> order, Map<String, BigDecimal> weights, BigDecimal boost) {
    }

    /** {@code leftOut}: the round has no Bed for the student (NO_GROUP, NO_ROOM, NO_BED): settled at publication. */
    record Placement(long applicationId, Long bedId, Long buildingId, BigDecimal fit, String issue, String tone,
            String reason, boolean leftOut) {

        static Placement issue(long applicationId, String issue, String tone, String reason) {
            return new Placement(applicationId, null, null, null, issue, tone, reason, false);
        }

        static Placement left(long applicationId, String issue, String reason) {
            return new Placement(applicationId, null, null, null, issue, "WARNING", reason, true);
        }
    }

    static final String NO_GROUP = "Not enough students chose this kind of Room to fill one.";
    static final String NO_ROOM = "No empty Room of this kind is left.";

    private final Settings settings;
    private final Map<Long, List<Bed>> bedsByRoom = new LinkedHashMap<>();
    private final Set<Long> taken = new HashSet<>();
    /** Room → profiles of the people already there or proposed there in this run. */
    private final Map<Long, List<Profile>> occupants = new HashMap<>();
    /** Rooms someone held when the engine was built (Round 2 fills their free Beds first). */
    private final Set<Long> heldRooms = new HashSet<>();

    /**
     * @param freeBeds  Beds that may be proposed (in service, not allocated in the Term)
     * @param occupied  Room → profiles of students already allocated there in the Term
     */
    AssignmentEngine(Settings settings, List<Bed> freeBeds, Map<Long, List<Profile>> occupied) {
        this.settings = settings;
        freeBeds.stream().sorted(Comparator.comparing(Bed::roomCode).thenComparing(Bed::label))
                .forEach(b -> bedsByRoom.computeIfAbsent(b.roomId(), k -> new ArrayList<>()).add(b));
        occupied.forEach((room, list) -> occupants.put(room, new ArrayList<>(list)));
        occupied.forEach((room, list) -> {
            if (!list.isEmpty()) {
                heldRooms.add(room);
            }
        });
    }

    /** A student alone, or an invited pair placed together in a 2-bed Room. */
    private record Unit(List<Applicant> members) {

        Applicant first() {
            return members.getFirst();
        }

        String kind() {
            Applicant a = first();
            return a.gender() + "|" + a.roomTypeId() + "|" + a.roomClassId();
        }
    }

    /**
     * Round 1 (spec §6): per gender × Room Type × Room Class, whole empty Rooms only. Who gets in is decided by rank
     * (a pair ranks by its later member); fit only splits the chosen students into Rooms.
     */
    List<Placement> runRound1(List<Applicant> applicants) {
        Map<Long, Placement> result = new LinkedHashMap<>();
        Map<String, List<Unit>> byKind = new LinkedHashMap<>();
        units(applicants, order(), result).forEach(u -> byKind.computeIfAbsent(u.kind(), k -> new ArrayList<>()).add(u));
        byKind.values().forEach(units -> fillEmptyRooms(units, result));
        return List.copyOf(result.values());
    }

    static final String NO_BED = "No free Bed of the chosen kind was left.";

    /**
     * Round 2 (spec §6): students moved from Round 1 first, then new ones, each by rank. A student takes the
     * best-fitting free Bed in a Room someone holds, else a Bed in an empty Room (Rooms opened in this run first);
     * a pair needs an empty 2-bed Room.
     */
    List<Placement> runRound2(List<Applicant> applicants) {
        Map<Long, Placement> result = new LinkedHashMap<>();
        Comparator<Applicant> movers = Comparator.comparing(a -> !a.fromRound1());
        for (Unit unit : units(applicants, movers.thenComparing(order()), result)) {
            Applicant a = unit.first();
            if (unit.members().size() == 2) {
                List<List<Bed>> empty = emptyRooms(a.gender(), a.roomTypeId(), a.roomClassId());
                if (empty.isEmpty()) {
                    unit.members().forEach(m -> result.put(m.applicationId(), Placement.left(m.applicationId(), "NO_BED",
                            NO_BED)));
                    continue;
                }
                Applicant b = unit.members().get(1);
                BigDecimal fit = pairFit(a.profile(), b.profile());
                result.put(a.applicationId(), take(a, empty.getFirst().get(0), fit));
                result.put(b.applicationId(), take(b, empty.getFirst().get(1), fit));
                continue;
            }
            result.put(a.applicationId(), freeBed(a).orElseGet(() -> Placement.left(a.applicationId(), "NO_BED", NO_BED)));
        }
        return List.copyOf(result.values());
    }

    /** Phase A: held Rooms by best fit; phase B: Rooms opened in this run by best fit, then empty Rooms by code. */
    private Optional<Placement> freeBed(Applicant a) {
        record Option(List<Bed> free, boolean held, boolean opened, BigDecimal fit, String code) {
        }
        List<Option> options = new ArrayList<>();
        for (List<Bed> room : bedsByRoom.values()) {
            Bed first = room.getFirst();
            if (first.roomTypeId() != a.roomTypeId() || first.roomClassId() != a.roomClassId()
                    || !first.gender().equals(a.gender())) {
                continue;
            }
            List<Bed> free = room.stream().filter(b -> !taken.contains(b.bedId())).toList();
            if (free.isEmpty()) {
                continue;
            }
            List<Profile> people = occupants.getOrDefault(first.roomId(), List.of());
            options.add(new Option(free, heldRooms.contains(first.roomId()), !people.isEmpty(),
                    people.isEmpty() ? null : fit(a, people), first.roomCode()));
        }
        Comparator<Option> best = Comparator.comparing(Option::held).thenComparing(Option::opened)
                .thenComparing(Option::fit, Comparator.nullsFirst(Comparator.naturalOrder()))
                .thenComparing(Option::code, Comparator.reverseOrder());
        return options.stream().max(best).map(o -> take(a, o.free().getFirst(), o.fit()));
    }

    private void fillEmptyRooms(List<Unit> units, Map<Long, Placement> result) {
        Applicant sample = units.getFirst().first();
        List<List<Bed>> empty = emptyRooms(sample.gender(), sample.roomTypeId(), sample.roomClassId());
        int size = empty.isEmpty() ? 0 : empty.getFirst().getFirst().roomBeds();
        int roomsLeft = empty.size();
        List<Unit> pairs = new ArrayList<>();
        List<Applicant> singles = new ArrayList<>();
        List<Applicant> buffer = new ArrayList<>();
        for (Unit unit : units) {
            if (roomsLeft == 0) {
                unit.members().forEach(a -> result.put(a.applicationId(), Placement.left(a.applicationId(), "NO_ROOM", NO_ROOM)));
                continue;
            }
            if (unit.members().size() == 2) {
                pairs.add(unit);
                roomsLeft--;
                continue;
            }
            buffer.add(unit.first());
            if (buffer.size() == size) {
                singles.addAll(buffer);
                buffer.clear();
                roomsLeft--;
            }
        }
        String code = roomsLeft == 0 ? "NO_ROOM" : "NO_GROUP";
        buffer.forEach(a -> result.put(a.applicationId(), Placement.left(a.applicationId(), code,
                code.equals("NO_ROOM") ? NO_ROOM : NO_GROUP)));
        int next = 0;
        for (Unit pair : pairs) {
            List<Bed> room = empty.get(next++);
            BigDecimal fit = pairFit(pair.members().get(0).profile(), pair.members().get(1).profile());
            result.put(pair.members().get(0).applicationId(), take(pair.members().get(0), room.get(0), fit));
            result.put(pair.members().get(1).applicationId(), take(pair.members().get(1), room.get(1), fit));
        }
        List<Applicant> waiting = new ArrayList<>(singles);
        while (!waiting.isEmpty()) {
            List<Bed> room = empty.get(next++);
            List<Applicant> members = new ArrayList<>(List.of(waiting.removeFirst()));
            while (members.size() < size) {
                List<Profile> profiles = members.stream().map(Applicant::profile).toList();
                Applicant best = null;
                BigDecimal bestFit = null;
                for (Applicant c : waiting) { // in rank order: a later student wins only with a strictly better fit
                    BigDecimal f = fit(c, profiles);
                    if (bestFit == null || f.compareTo(bestFit) > 0) {
                        best = c;
                        bestFit = f;
                    }
                }
                waiting.remove(best);
                members.add(best);
            }
            List<BigDecimal> fits = new ArrayList<>();
            for (Applicant m : members) {
                List<Profile> others = members.stream().filter(o -> o != m).map(Applicant::profile).toList();
                fits.add(others.isEmpty() ? null : fit(m, others));
            }
            for (int i = 0; i < members.size(); i++) {
                result.put(members.get(i).applicationId(), take(members.get(i), room.get(i), fits.get(i)));
            }
        }
    }

    /**
     * The round's units in order: ineligible students and pairs without a ready partner are settled in
     * {@code result}; a pair ranks by its later member; a pair outside 2-bed Room Types is two students.
     */
    private List<Unit> units(List<Applicant> applicants, Comparator<Applicant> order, Map<Long, Placement> result) {
        Map<Long, Applicant> byId = new HashMap<>();
        applicants.forEach(a -> byId.put(a.applicationId(), a));
        List<Applicant> ordered = applicants.stream().sorted(order).toList();
        for (Applicant a : ordered) {
            if (a.ineligibleReason() != null) {
                result.put(a.applicationId(), Placement.issue(a.applicationId(), "NOT_ELIGIBLE", "DANGER",
                        a.ineligibleReason()));
            }
        }
        List<Unit> units = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (Applicant a : ordered) {
            if (result.containsKey(a.applicationId())) {
                continue;
            }
            seen.add(a.applicationId());
            if (a.partnerApplicationId() == null || bedsOfType(a.roomTypeId()) != 2) {
                units.add(new Unit(List.of(a)));
                continue;
            }
            Applicant partner = byId.get(a.partnerApplicationId());
            if (partner == null || result.containsKey(partner.applicationId())) {
                result.put(a.applicationId(), Placement.issue(a.applicationId(), "PARTNER_NOT_READY", "WARNING",
                        "The invited roommate's Application is not ready for assignment."));
                continue;
            }
            if (seen.contains(partner.applicationId())) { // the later member: the pair takes its place in the order
                units.add(new Unit(List.of(partner, a)));
            }
        }
        return units;
    }

    /** Beds per Room of a Room Type, as the Beds offered say; 0 when none of that type is offered. */
    private int bedsOfType(long roomTypeId) {
        return bedsByRoom.values().stream().map(List::getFirst).filter(b -> b.roomTypeId() == roomTypeId)
                .mapToInt(Bed::roomBeds).findFirst().orElse(0);
    }

    /** Rooms of a kind with every Bed free and nobody in them, by Room code. */
    private List<List<Bed>> emptyRooms(String gender, long roomTypeId, long roomClassId) {
        return bedsByRoom.values().stream()
                .filter(room -> {
                    Bed first = room.getFirst();
                    return first.roomTypeId() == roomTypeId && first.roomClassId() == roomClassId
                            && first.gender().equals(gender) && room.size() == first.roomBeds()
                            && room.stream().noneMatch(b -> taken.contains(b.bedId()))
                            && occupants.getOrDefault(first.roomId(), List.of()).isEmpty();
                })
                .toList();
    }

    /** Free Beds of a kind for a gender, after what this engine has placed. */
    int freeBeds(String gender, long roomTypeId, long roomClassId) {
        return (int) bedsByRoom.values().stream().flatMap(List::stream)
                .filter(b -> b.gender().equals(gender) && b.roomTypeId() == roomTypeId && b.roomClassId() == roomClassId
                        && !taken.contains(b.bedId()))
                .count();
    }

    /** The best free Bed for one student in Rooms of the given Room Type and Room Class (used to resolve conflicts too). */
    Optional<Placement> placeSingle(Applicant a, long roomTypeId, long roomClassId) {
        // tier: 2 = a started Room the student fits (fit ≥ LOW_FIT), 1 = an empty Room, 0 = a started Room of
        // strangers. Started Rooms fill before empty ones are opened (BE-ASG-25), keeping empty Rooms for pairs and
        // Round 2; gender and Block are fixed by the Beds offered, not by the score.
        record Option(List<Bed> free, int tier, BigDecimal score, int people, String code, BigDecimal fit) {
        }
        List<Option> options = new ArrayList<>();
        for (List<Bed> room : bedsByRoom.values()) {
            Bed first = room.getFirst();
            if (first.roomTypeId() != roomTypeId || first.roomClassId() != roomClassId
                    || !first.gender().equals(a.gender())) {
                continue;
            }
            List<Bed> free = room.stream().filter(b -> !taken.contains(b.bedId())).toList();
            if (free.isEmpty()) {
                continue;
            }
            List<Profile> people = occupants.getOrDefault(first.roomId(), List.of());
            BigDecimal fit = people.isEmpty() ? null : fit(a, people);
            BigDecimal score = fit == null ? new BigDecimal("0.5") : fit;
            int tier = fit == null ? 1 : fit.compareTo(LOW_FIT) >= 0 ? 2 : 0;
            options.add(new Option(free, tier, score, people.size(), first.roomCode(), fit));
        }
        return options.stream()
                .max(Comparator.comparingInt(Option::tier).thenComparing(Option::score).thenComparing(Option::people)
                        .thenComparing(Option::code, Comparator.reverseOrder()))
                .map(o -> take(a, o.free().getFirst(), o.fit()));
    }

    private Placement take(Applicant a, Bed bed, BigDecimal fit) {
        taken.add(bed.bedId());
        occupants.computeIfAbsent(bed.roomId(), k -> new ArrayList<>()).add(a.profile());
        boolean low = fit != null && fit.compareTo(LOW_FIT) < 0;
        return new Placement(a.applicationId(), bed.bedId(), bed.buildingId(), fit, low ? "LOW_FIT" : null,
                low ? "INFO" : null, low ? "Few shared attributes with the roommates." : null, false);
    }

    /** Average weighted match with each occupant, boosted when the student's preferences match them all. */
    private BigDecimal fit(Applicant a, List<Profile> people) {
        BigDecimal total = BigDecimal.ZERO;
        for (Profile other : people) {
            total = total.add(match(a.profile(), other));
        }
        BigDecimal fit = total.divide(BigDecimal.valueOf(people.size()), 4, RoundingMode.HALF_UP);
        if (!a.preferences().isEmpty() && people.stream().allMatch(o -> prefers(a.preferences(), o))) {
            fit = fit.multiply(settings.boost()).min(BigDecimal.ONE).setScale(4, RoundingMode.HALF_UP);
        }
        return fit;
    }

    private BigDecimal pairFit(Profile a, Profile b) {
        return match(a, b).setScale(4, RoundingMode.HALF_UP);
    }

    private BigDecimal match(Profile a, Profile b) {
        BigDecimal sum = BigDecimal.ZERO;
        for (Map.Entry<String, BigDecimal> w : settings.weights().entrySet()) {
            boolean same = switch (w.getKey()) {
                case "MAJOR" -> Objects.equals(a.major(), b.major());
                case "COHORT" -> Objects.equals(a.cohort(), b.cohort());
                case "REGION" -> Objects.equals(a.region(), b.region());
                case "SEMESTER" -> Objects.equals(a.semester(), b.semester());
                default -> false;
            };
            if (same) {
                sum = sum.add(w.getValue());
            }
        }
        return sum.min(BigDecimal.ONE);
    }

    private static boolean prefers(Map<String, String> preferences, Profile other) {
        return (preferences.get("region") == null || preferences.get("region").equals(other.region()))
                && (preferences.get("semester") == null || preferences.get("semester").equals(other.semester()))
                && (preferences.get("major") == null || preferences.get("major").equals(other.major()));
    }

    private Comparator<Applicant> order() {
        Comparator<Applicant> c = (x, y) -> 0;
        for (String key : settings.order()) {
            c = switch (key) {
                case "PRIORITY_GROUP" -> c.thenComparingInt(Applicant::priorityRank);
                case "SUBMITTED_AT" -> c.thenComparing(Applicant::submittedAt,
                        Comparator.nullsLast(Comparator.naturalOrder()));
                default -> c;
            };
        }
        return c.thenComparingLong(Applicant::applicationId);
    }
}
