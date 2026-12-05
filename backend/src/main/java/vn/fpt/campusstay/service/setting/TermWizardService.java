package vn.fpt.campusstay.service.setting;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import vn.fpt.campusstay.common.audit.AuditLog;
import vn.fpt.campusstay.event.PolicyChanged;
import vn.fpt.campusstay.event.TermPublished;
import vn.fpt.campusstay.event.ValueChange;
import vn.fpt.campusstay.exception.ApiException;
import vn.fpt.campusstay.exception.FieldErrors;
import vn.fpt.campusstay.security.CurrentUser;
import vn.fpt.campusstay.security.Permission;
import vn.fpt.campusstay.security.Role;
import vn.fpt.campusstay.service.auth.UserDirectory;

/**
 * Admin › Registration periods › Terms: the step-by-step wizard (spec §6.4, ADR-20). A Draft is saved after each step
 * (General, Timeline, Rooms and places, Prices, Rules, Information) and published from the Review step. Publishing
 * fixes what the Term opened with: its price table (missing lines take the default price), Deposit, Utility Deposit,
 * eligibility switches, priority-group order and matching snapshot. After publishing, money and policy fields stay
 * editable within spec §5.2 (a date that has passed is fixed, an open deadline only moves later, money is locked once
 * an Invoice of the Term exists); every saved change needs a reason and becomes a change announcement.
 * <p>A Term built from a Manager's request needs a reason for every value that differs from the request.
 */
@Service
public class TermWizardService {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    public record General(String code, String name, LocalDate stayStart, LocalDate stayEnd) {
    }

    /**
     * @param fixed      fields that have passed and cannot change any more
     * @param extendOnly open deadlines, which can only move later
     */
    public record Milestones(TermPlan.Timeline values, String previousTerm, LocalDate previousStayEnd,
            LocalDate previousCheckOutBy, List<String> fixed, List<String> extendOnly) {
    }

    public record BlockOption(String id, String code, String name, String gender, int rooms, int beds, boolean used) {
    }

    /** A Room Type or Room Class the Term may offer; {@code used}: it does. */
    public record OfferOption(String id, String name, boolean used) {
    }

    /**
     * Supply and demand of one Room Type × Room Class × gender (spec §6.4 step 3).
     *
     * @param roomsNotMatching Rooms whose furniture does not match their class in this Term
     * @param requested        places the Manager's request asked for, null without a request line
     * @param applications     live Applications of the Term with this choice
     */
    public record SupplyRow(String roomTypeId, String roomType, String roomClassId, String roomClass, String gender,
            int rooms, int beds, int roomsNotMatching, Integer requested, long applications) {
    }

    /**
     * {@code reservedBeds}: Beds kept for new students (D-29). {@code roomTypes}, {@code roomClasses}: what the Term
     * offers (review R-03); {@code offerFixed}: it is published and keeps them.
     */
    public record Rooms(List<BlockOption> blocks, boolean allBlocks, List<String> excludedRooms,
            BigDecimal reservedNewPercent, List<SupplyRow> supply, int beds, int reservedBeds,
            List<OfferOption> roomTypes, List<OfferOption> roomClasses, boolean offerFixed) {
    }

    public record PriceRow(String roomTypeId, String roomType, String roomClassId, String roomClass, long price,
            Long defaultPrice, Long previousPrice, Long requested) {
    }

    /** {@code locked}: an Invoice of the Term exists, so the money can no longer change (spec §5.2). */
    public record Prices(List<PriceRow> rows, BigDecimal depositPercent, long utilityDeposit,
            BigDecimal defaultDepositPercent, long defaultUtilityDeposit, String previousTerm, boolean locked) {
    }

    public record Weight(String label, String level) {
    }

    public record RefundRuleView(String when, BigDecimal refundPercent, String approver) {
    }

    /** {@code fixed}: the Term is published and keeps these rules. */
    public record Rules(boolean fixed, List<String> eligibility, List<String> priorityGroups, String matching,
            List<Weight> weights, BigDecimal boost, List<RefundRuleView> refundRules) {
    }

    public record Information(String houseRules, List<TermPlan.Faq> faq, List<TermPlan.Document> documents) {
    }

    /** The Manager's request the Term is built from, with what it proposed. */
    public record RequestRef(String id, String code, String requestedBy, String status, String termName,
            LocalDate stayStart, LocalDate stayEnd, TermPlan.Proposal proposal) {
    }

    /** Something to fix before publishing; {@code step}: general, timeline, rooms, prices, rules, information. */
    public record Check(String step, String field, String message) {
    }

    /** Which steps can still be saved. */
    public record Editable(boolean general, boolean timeline, boolean rooms, boolean prices, boolean rules,
            boolean information) {
    }

    public record Wizard(String id, String code, String name, String status, boolean published, int step,
            Instant publishedAt, RequestRef request, General general, Milestones timeline, Rooms rooms, Prices prices,
            Rules rules, Information information, List<TermPlan.Difference> differences, List<Check> checks,
            Editable editable) {
    }

    /** A new Draft: {@code requestId} builds it from a Manager's request (its values fill the Draft). */
    public record DraftBody(String name, LocalDate stayStart, LocalDate stayEnd, String requestId) {
    }

    /**
     * One step's values (each step reads its own fields).
     *
     * @param reasons      field → why the Admin changed the Manager's value
     * @param changeReason why a published Term changes (shown in the change announcement)
     */
    public record StepBody(String name, LocalDate stayStart, LocalDate stayEnd, TermPlan.Timeline timeline,
            List<String> blockIds, List<String> excludedRooms, BigDecimal reservedNewPercent,
            List<String> roomTypeIds, List<String> roomClassIds, List<TermPlan.Price> prices, BigDecimal depositPercent, Long utilityDeposit, String houseRules,
            List<TermPlan.Faq> faq, List<TermPlan.Document> documents, Map<String, String> reasons,
            String changeReason) {
    }

    private static final long MAX_PRICE = 1_000_000_000L;

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final TermDrafts drafts;
    private final TermDifferences differences;
    private final TermRequestService requests;
    private final TermSupply supply;
    private final FeePolicy fees;
    private final EligibilityRules eligibility;
    private final MatchingCriteria matching;
    private final Parameters parameters;
    private final UserDirectory users;
    private final CurrentUser currentUser;
    private final AuditLog audit;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final TermWizardStore store;

    public TermWizardService(JdbcClient jdbc, JsonMapper json, TermDrafts drafts, TermDifferences differences,
            TermRequestService requests, TermSupply supply, FeePolicy fees, EligibilityRules eligibility,
            MatchingCriteria matching, Parameters parameters, UserDirectory users, CurrentUser currentUser,
            AuditLog audit, ApplicationEventPublisher events, Clock clock, TermWizardStore store) {
        this.jdbc = jdbc;
        this.json = json;
        this.drafts = drafts;
        this.differences = differences;
        this.requests = requests;
        this.supply = supply;
        this.fees = fees;
        this.eligibility = eligibility;
        this.matching = matching;
        this.parameters = parameters;
        this.users = users;
        this.currentUser = currentUser;
        this.audit = audit;
        this.events = events;
        this.clock = clock;
        this.store = store;
    }

    // ---------------------------------------------------------------- a new Draft

    @Transactional
    public long createDraft(DraftBody body) {
        currentUser.require(Permission.CONFIGURE);
        Long requestId = id(body == null ? null : body.requestId());
        TermRequestService.Built request = requestId == null ? null : requests.forBuilding(requestId);
        if (request != null && request.termId() != null && drafts.find(request.termId()).isPresent()) {
            return request.termId();
        }
        String name = text(body == null ? null : body.name());
        LocalDate stayStart = body == null ? null : body.stayStart();
        LocalDate stayEnd = body == null ? null : body.stayEnd();
        if (request != null) {
            name = name == null ? request.termName() : name;
            stayStart = stayStart == null ? request.stayStart() : stayStart;
            stayEnd = stayEnd == null ? request.stayEnd() : stayEnd;
        }
        FieldErrors errors = new FieldErrors();
        TermWizardStore.checkGeneral(name, stayStart, stayEnd, errors);
        errors.throwIfAny();

        Optional<TermDrafts.Term> previous = store.previousTerm(stayStart, null);
        TermPlan.Proposal proposal = request == null ? null : request.proposal();
        TermPlan.Timeline timeline = proposal != null && proposal.timeline() != null ? proposal.timeline()
                : TermPlan.Timeline.empty();
        Integer roommate = timeline.roommateHours() != null ? timeline.roommateHours()
                : previous.map(p -> p.timeline().roommateHours()).orElse(null);
        Integer deposit = timeline.depositHours() != null ? timeline.depositHours()
                : jdbc.sql("SELECT deposit_hours FROM cfg_fee_policy WHERE id = 1").query(Integer.class).single();
        timeline = new TermPlan.Timeline(timeline.publishAt(), timeline.requestsOpenAt(), timeline.requestsCloseAt(),
                timeline.decisionsDueAt(), timeline.reconciliationDueAt(), timeline.feesIssueAt(), timeline.feesDueAt(),
                timeline.registrationOpensAt(), timeline.registrationClosesAt(), timeline.resultsPublishedAt(),
                timeline.round2ClosesAt(), timeline.round2ResultsBy(),
                roommate, deposit, timeline.balanceDueAt(), timeline.checkInStart(), timeline.checkInEnd(),
                timeline.checkOutBy());

        String finalName = name;
        String code = AdminTermService.uniqueCode(finalName, stayStart, c -> jdbc.sql(
                "SELECT count(*) FROM cfg_term WHERE code = :c").param("c", c).query(Long.class).single() > 0);
        BigDecimal reservedNew = proposal != null && proposal.reservedNewPercent() != null
                ? proposal.reservedNewPercent()
                : BigDecimal.valueOf(parameters.intValue("stay.reserved_new_percent"));
        long id = jdbc.sql("""
                INSERT INTO cfg_term (code, name, status, stay_start, stay_end, wizard_step, reserved_new_percent)
                VALUES (:code, :name, 'DRAFT', :start, :end, 1, :reserved)
                RETURNING id
                """)
                .param("code", code).param("name", finalName).param("start", stayStart).param("end", stayEnd)
                .param("reserved", reservedNew)
                .query(Long.class).single();
        drafts.writeTimeline(id, timeline);
        Set<Long> offeredTypes = proposal == null ? Set.of() : ids(proposal.roomTypes(), store.typeNames().keySet());
        Set<Long> offeredClasses = proposal == null ? Set.of() : ids(proposal.roomClasses(), store.classNames().keySet());
        drafts.writeOffer(id, offeredTypes, offeredClasses);

        Map<String, Long> requested = new HashMap<>();
        if (proposal != null && proposal.prices() != null) {
            proposal.prices().forEach(p -> requested.put(p.roomTypeId() + ":" + p.roomClassId(), p.price()));
        }
        Map<String, Long> prices = new LinkedHashMap<>();
        for (Catalog.RoomTypeInfo t : TermWizardStore.offered(store.activeTypes(), offeredTypes, Catalog.RoomTypeInfo::id)) {
            for (Catalog.RoomClassInfo c : TermWizardStore.offered(store.activeClasses(), offeredClasses, Catalog.RoomClassInfo::id)) {
                String key = t.id() + ":" + c.id();
                Long price = requested.get(key);
                if (price == null && previous.isPresent()) {
                    price = previous.get().prices().get(key);
                }
                if (price == null) {
                    OptionalLong standard = fees.defaultTermPrice(t.id(), c.id());
                    price = standard.isPresent() ? standard.getAsLong() : null;
                }
                if (price != null) {
                    prices.put(key, price);
                }
            }
        }
        drafts.writePrices(id, prices,
                proposal != null && proposal.depositPercent() != null ? proposal.depositPercent()
                        : fees.depositRate().movePointRight(2),
                proposal != null && proposal.utilityDeposit() != null ? proposal.utilityDeposit() : fees.utilityDeposit());

        if (proposal != null) {
            Map<String, Long> blockIds = supply.blocks().stream()
                    .collect(Collectors.toMap(b -> b.code().toUpperCase(Locale.ROOT), TermSupply.Block::id));
            Set<Long> blocks = new LinkedHashSet<>();
            (proposal.blocks() == null ? List.<String>of() : proposal.blocks())
                    .forEach(c -> Optional.ofNullable(blockIds.get(c.toUpperCase(Locale.ROOT))).ifPresent(blocks::add));
            Set<Long> rooms = supply.roomsByCode(proposal.excludedRooms() == null ? List.of() : proposal.excludedRooms())
                    .values().stream().map(TermSupply.Room::id).collect(Collectors.toCollection(LinkedHashSet::new));
            drafts.writeRooms(id, blocks, rooms, reservedNew);
        }
        String houseRules = proposal != null && proposal.houseRules() != null ? proposal.houseRules()
                : previous.map(TermDrafts.Term::houseRules).orElse(null);
        List<TermPlan.Faq> faq = proposal != null && proposal.faq() != null ? proposal.faq()
                : previous.map(TermDrafts.Term::faq).orElse(List.of());
        if (houseRules != null || !faq.isEmpty() || previous.isPresent()) {
            drafts.writeInformation(id, houseRules, faq, previous.map(TermDrafts.Term::documents).orElse(List.of()));
        }
        if (request != null) {
            requests.built(request.id(), id);
        }
        audit.record("TERM_CREATED", AuditLog.Tone.INFO, "Term", id, finalName,
                request == null ? null : Map.of("request", request.code()));
        return id;
    }

    // ---------------------------------------------------------------- saving a step

    @Transactional
    public long save(long id, String step, StepBody body) {
        currentUser.require(Permission.CONFIGURE);
        int stepNo = TermWizardStore.STEPS.indexOf(step == null ? "" : step.trim().toLowerCase(Locale.ROOT)) + 1;
        if (stepNo == 0) {
            throw ApiException.notFound("This wizard step does not exist.");
        }
        StepBody b = body == null ? new StepBody(null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null) : body;
        TermDrafts.Term before = drafts.lock(id);
        Instant now = Instant.now(clock);
        boolean published = !before.draft();
        if (published && TermWizardStore.today(now).isAfter(before.stayEnd())) {
            throw ApiException.conflict("TERM_CLOSED", "This Term has ended and can no longer be changed.");
        }
        FieldErrors errors = new FieldErrors();
        String category = "REGISTRATION";
        Set<String> stepFields = Set.of();
        switch (stepNo) {
            case 1 -> {
                stepFields = TermWizardStore.GENERAL_FIELDS;
                String name = text(b.name());
                TermWizardStore.checkGeneral(name, b.stayStart(), b.stayEnd(), errors);
                // New stay dates against the timeline already saved (the DB checks ck_term_checkin/checkout, BE-PLT-09).
                TermPlan.Timeline saved = before.timeline();
                if (saved != null && b.stayEnd() != null && saved.checkInEnd() != null) {
                    errors.check(!saved.checkInEnd().isAfter(b.stayEnd()), "stayEnd", "The stay must end on or after "
                            + "the last Check-in day saved in the timeline (" + DAY.format(saved.checkInEnd()) + ").");
                }
                if (saved != null && b.stayStart() != null && saved.checkOutBy() != null) {
                    errors.check(!saved.checkOutBy().isBefore(b.stayStart()), "stayStart", "The stay must start on "
                            + "or before the Check-out deadline saved in the timeline (" + DAY.format(saved.checkOutBy())
                            + ").");
                }
                if (published) {
                    boolean started = !TermWizardStore.today(now).isBefore(before.stayStart());
                    errors.check(!started || Objects.equals(b.stayStart(), before.stayStart())
                            && Objects.equals(b.stayEnd(), before.stayEnd()), "stayStart",
                            "The stay has started, so its dates cannot change.");
                    drafts.overlapping(b.stayStart(), b.stayEnd(), id).ifPresent(other -> errors.add("stayStart",
                            "The stay dates overlap " + other + ". Published Terms cannot overlap."));
                }
                errors.throwIfAny();
                jdbc.sql("""
                        UPDATE cfg_term SET name = :name, stay_start = :start, stay_end = :end, updated_at = app_now(),
                               version = version + 1
                        WHERE id = :id
                        """)
                        .param("name", name).param("start", b.stayStart()).param("end", b.stayEnd()).param("id", id)
                        .update();
            }
            case 2 -> {
                stepFields = TermWizardStore.TIMELINE_FIELDS;
                TermPlan.Timeline timeline = b.timeline() == null ? TermPlan.Timeline.empty() : b.timeline();
                TermTimelines.Previous previous = drafts.previous(before.stayStart(), id).orElse(null);
                FieldErrors order = new FieldErrors();
                TermTimelines.check(timeline, before.stayStart(), before.stayEnd(), previous, true, order);
                FieldErrors kept = new FieldErrors();
                if (published) { // a Term published before a rule keeps what it already breaks
                    TermTimelines.check(before.timeline(), before.stayStart(), before.stayEnd(), previous, true, kept);
                }
                order.messages().forEach((field, message) -> errors.check(
                        message.equals(kept.messages().get(field)), field, message));
                if (published) {
                    checkPublishedTimeline(before, timeline, now, errors);
                }
                errors.throwIfAny();
                drafts.writeTimeline(id, timeline);
            }
            case 3 -> {
                stepFields = TermWizardStore.ROOM_FIELDS;
                Map<Long, TermSupply.Block> blocks = supply.blocks().stream()
                        .collect(Collectors.toMap(TermSupply.Block::id, Function.identity()));
                Set<Long> used = new LinkedHashSet<>();
                // No Block chosen must not be saved as "every Block" (WEB-ADM-22).
                errors.check(b.blockIds() != null && !b.blockIds().isEmpty(), "blockIds", "Choose at least one Block.");
                for (String raw : b.blockIds() == null ? List.<String>of() : b.blockIds()) {
                    Long blockId = id(raw);
                    if (blockId == null || !blocks.containsKey(blockId)) {
                        errors.add("blockIds", "Choose active Blocks only.");
                    } else {
                        used.add(blockId);
                    }
                }
                if (used.size() == blocks.size()) {
                    used.clear(); // every Block: stored as "all", so new Blocks join too
                }
                List<String> codes = b.excludedRooms() == null ? List.of() : b.excludedRooms().stream()
                        .filter(c -> c != null && !c.isBlank()).map(c -> c.trim().toUpperCase(Locale.ROOT)).distinct()
                        .toList();
                Map<String, TermSupply.Room> known = supply.roomsByCode(codes);
                codes.forEach(c -> errors.check(known.containsKey(c), "excludedRooms", "Room " + c + " does not exist."));
                BigDecimal reserved = b.reservedNewPercent() == null ? BigDecimal.ZERO : b.reservedNewPercent();
                errors.check(reserved.signum() >= 0 && reserved.compareTo(TermWizardStore.HUNDRED) <= 0, "reservedNewPercent",
                        "Enter a share from 0 to 100%.");
                Set<Long> activeTypeIds = store.activeTypes().stream().map(Catalog.RoomTypeInfo::id)
                        .collect(Collectors.toSet());
                Set<Long> activeClassIds = store.activeClasses().stream().map(Catalog.RoomClassInfo::id)
                        .collect(Collectors.toSet());
                Set<Long> offeredTypes = offerIds(b.roomTypeIds(), activeTypeIds, "roomTypeIds",
                        "Choose at least one active Room Type.", errors);
                Set<Long> offeredClasses = offerIds(b.roomClassIds(), activeClassIds, "roomClassIds",
                        "Choose at least one active Room Class.", errors);
                if (published && (!offeredTypes.equals(before.roomTypes())
                        || !offeredClasses.equals(before.roomClasses()))) {
                    errors.add("roomTypeIds", "A published Term keeps the Room Types and Room Classes it offers.");
                }
                errors.throwIfAny();
                drafts.writeOffer(id, offeredTypes, offeredClasses);
                drafts.writeRooms(id, used, known.values().stream().map(TermSupply.Room::id)
                        .collect(Collectors.toCollection(LinkedHashSet::new)), reserved.setScale(2, RoundingMode.HALF_UP));
            }
            case 4 -> {
                category = "FINANCE";
                if (published && store.invoicesExist(id)) {
                    throw ApiException.conflict("PRICES_LOCKED",
                            "Invoices of this Term exist, so its prices, Deposit and Utility Deposit can no longer change.");
                }
                Map<String, Long> prices = new LinkedHashMap<>();
                Set<String> wanted = new LinkedHashSet<>();
                TermWizardStore.offered(store.activeTypes(), before.roomTypes(), Catalog.RoomTypeInfo::id)
                        .forEach(t -> TermWizardStore.offered(store.activeClasses(), before.roomClasses(), Catalog.RoomClassInfo::id)
                                .forEach(c -> wanted.add(t.id() + ":" + c.id())));
                for (TermPlan.Price p : b.prices() == null ? List.<TermPlan.Price>of() : b.prices()) {
                    String key = id(p.roomTypeId()) + ":" + id(p.roomClassId());
                    if (!wanted.contains(key)) {
                        errors.add("prices", "Choose an active Room Type and Room Class for each price.");
                    } else if (p.price() == null || p.price() <= 0 || p.price() > MAX_PRICE) {
                        errors.add("prices", "Enter each price per Bed as a whole amount above 0 VND.");
                    } else {
                        prices.put(key, p.price());
                    }
                }
                errors.check(prices.keySet().containsAll(wanted), "prices",
                        "Enter a price for every Room Type and Room Class the Term offers.");
                BigDecimal percent = b.depositPercent();
                errors.check(percent != null && percent.signum() > 0 && percent.compareTo(TermWizardStore.HUNDRED) <= 0,
                        "depositPercent", "Enter a deposit rate above 0 and up to 100.");
                errors.check(b.utilityDeposit() != null && b.utilityDeposit() >= 0 && b.utilityDeposit() <= MAX_PRICE,
                        "utilityDeposit", "Enter the Utility Deposit as a whole amount of 0 VND or more.");
                errors.throwIfAny();
                drafts.writePrices(id, prices, percent.setScale(2, RoundingMode.HALF_UP), b.utilityDeposit());
                stepFields = prices.keySet().stream().map(k -> "price:" + k).collect(Collectors.toSet());
                stepFields.add("depositPercent");
                stepFields.add("utilityDeposit");
            }
            case 5 -> {
                if (published) {
                    throw ApiException.conflict("RULES_FIXED", "A published Term keeps the rules it opened with.");
                }
            }
            default -> {
                category = "RULES";
                stepFields = TermWizardStore.INFORMATION_FIELDS;
                String rules = b.houseRules() == null || b.houseRules().isBlank() ? null : b.houseRules().trim();
                errors.check(rules == null || rules.length() <= 10_000, "houseRules",
                        "Keep the house rules under 10,000 characters.");
                List<TermPlan.Faq> faq = new ArrayList<>();
                for (TermPlan.Faq f : b.faq() == null ? List.<TermPlan.Faq>of() : b.faq()) {
                    String q = text(f.question());
                    String a = text(f.answer());
                    if (q == null && a == null) {
                        continue;
                    }
                    if (q == null || a == null || q.length() > 300 || a.length() > 2000) {
                        errors.add("faq", "Write each question (up to 300 characters) with its answer (up to 2,000).");
                    } else {
                        faq.add(new TermPlan.Faq(q, a));
                    }
                }
                errors.check(faq.size() <= 30, "faq", "Keep at most 30 questions.");
                List<TermPlan.Document> documents = new ArrayList<>();
                for (TermPlan.Document d : b.documents() == null ? List.<TermPlan.Document>of() : b.documents()) {
                    String title = text(d.title());
                    String url = text(d.url());
                    if (title == null && url == null) {
                        continue;
                    }
                    if (title == null || title.length() > 150 || url == null || url.length() > 500
                            || !url.matches("(?i)https?://\\S+")) {
                        errors.add("documents", "Give each document a title and a link that starts with https://.");
                    } else {
                        documents.add(new TermPlan.Document(title, url));
                    }
                }
                errors.check(documents.size() <= 20, "documents", "Keep at most 20 documents.");
                errors.throwIfAny();
                drafts.writeInformation(id, rules, faq, documents);
            }
        }

        TermDrafts.Term after = drafts.get(id);
        checkReasons(after, stepFields, b.reasons());
        drafts.writeStep(id, stepNo);
        List<ValueChange> changes = changes(before, after, stepNo);
        String changeReason = text(b.changeReason());
        if (published && !changes.isEmpty()) {
            if (changeReason == null || changeReason.length() > 500) {
                throw FieldErrors.single("changeReason",
                        "Say in up to 500 characters why you change a published Term; students read it in the announcement.");
            }
            List<ValueChange> announced = stepNo == 6
                    ? changes.stream().filter(c -> c.field().equals("House rules")).toList()
                    : changes;
            if (!announced.isEmpty()) {
                events.publishEvent(new PolicyChanged(category, after.name(), id, null, announced, changeReason));
            }
        }
        if (!changes.isEmpty()) {
            Map<String, Object> change = new LinkedHashMap<>();
            changes.forEach(c -> change.put(c.field(), shortPair(c)));
            if (changeReason != null) {
                change.put("reason", changeReason);
            }
            audit.record("TERM_UPDATED", AuditLog.Tone.INFO, "Term", id, after.name(), change);
        }
        return id;
    }

    // ---------------------------------------------------------------- publishing

    /** Draft → Published (spec §6.4 step 7): fixes the Term's money and rules, tells Managers and students. */
    @Transactional
    public long publish(long id) {
        currentUser.require(Permission.CONFIGURE);
        TermDrafts.Term t = drafts.lock(id);
        if (!t.draft()) {
            throw ApiException.conflict("TERM_ALREADY_PUBLISHED", "This Term is already published.");
        }
        Optional<String> overlap = drafts.overlapping(t.stayStart(), t.stayEnd(), id);
        if (overlap.isPresent()) {
            throw ApiException.conflict("TERM_OVERLAP",
                    "The stay dates overlap " + overlap.get() + ". Published Terms cannot overlap.");
        }
        Instant now = Instant.now(clock);
        List<TermPlan.Difference> changed = requests.ofTerm(id)
                .map(r -> differences.of(t, r.termName(), r.stayStart(), r.stayEnd(), r.proposal()))
                .orElse(List.of());
        List<Check> checks = store.checks(t, drafts.previous(t.stayStart(), id).orElse(null), changed, now);
        if (!checks.isEmpty()) {
            throw new ApiException(HttpStatus.CONFLICT, "TERM_NOT_READY",
                    "This Term is not ready to publish. The Review step lists what to fix.", Map.of("checks", checks));
        }
        // The money the Term opens with: lines added since the prices step take the default price.
        Map<String, Long> prices = new LinkedHashMap<>();
        for (Catalog.RoomTypeInfo type : TermWizardStore.offered(store.activeTypes(), t.roomTypes(), Catalog.RoomTypeInfo::id)) {
            for (Catalog.RoomClassInfo c : TermWizardStore.offered(store.activeClasses(), t.roomClasses(), Catalog.RoomClassInfo::id)) {
                String key = type.id() + ":" + c.id();
                if (t.prices().containsKey(key)) {
                    prices.put(key, t.prices().get(key));
                } else {
                    fees.defaultTermPrice(type.id(), c.id()).ifPresent(p -> prices.put(key, p));
                }
            }
        }
        drafts.writePrices(id, prices,
                t.depositPercent() != null ? t.depositPercent() : fees.depositRate().movePointRight(2),
                t.utilityDeposit() != null ? t.utilityDeposit() : fees.utilityDeposit());
        // The rules it opens with (ADR-20): later edits apply to the Terms published after them.
        jdbc.sql("""
                UPDATE cfg_term SET status = 'PUBLISHED', published_at = :now, wizard_step = 7,
                       matching_snapshot_id = :snapshot, eligibility_keys = CAST(:eligibility AS jsonb),
                       priority_group_keys = CAST(:groups AS jsonb), updated_at = :now, version = version + 1
                WHERE id = :id
                """)
                .param("now", Timestamp.from(now)).param("snapshot", matching.active().id())
                .param("eligibility", json.writeValueAsString(eligibility.enabled().stream()
                        .map(EligibilityRules.Criterion::key).toList()))
                .param("groups", json.writeValueAsString(eligibility.priorityGroupKeys()))
                .param("id", id)
                .update();
        requests.done(id);
        audit.record("TERM_PUBLISHED", AuditLog.Tone.SUCCESS, "Term", id, t.name(), null);
        long fromPrice = prices.values().stream().mapToLong(Long::longValue).min().orElse(0);
        events.publishEvent(new TermPublished(id, t.name(), t.stayStart(), t.stayEnd(),
                t.timeline().registrationOpensAt(), t.timeline().registrationClosesAt(), fromPrice,
                users.activeUserIds(Role.MANAGER.name())));
        return id;
    }

    /** Merges the reasons sent with the stored ones; every value of the step that differs from the request needs one. */
    private void checkReasons(TermDrafts.Term t, Set<String> stepFields, Map<String, String> sent) {
        Optional<TermRequestService.Built> request = requests.ofTerm(t.id());
        if (request.isEmpty()) {
            return;
        }
        TermRequestService.Built r = request.get();
        Map<String, String> reasons = new LinkedHashMap<>(t.changeReasons());
        if (sent != null) {
            sent.forEach((field, reason) -> {
                String value = text(reason);
                if (value == null) {
                    reasons.remove(field);
                } else {
                    reasons.put(field, value.length() > 500 ? value.substring(0, 500) : value);
                }
            });
        }
        TermDrafts.Term withReasons = new TermDrafts.Term(t.id(), t.code(), t.name(), t.status(), t.stayStart(),
                t.stayEnd(), t.timeline(), t.reservedNewPercent(), t.depositPercent(), t.utilityDeposit(),
                t.matchingSnapshotId(), t.eligibilityKeys(), t.priorityGroupKeys(), t.houseRules(), t.faq(),
                t.documents(), t.wizardStep(), reasons, t.publishedAt(), t.blocks(), t.excludedRooms(), t.prices(),
                t.roomTypes(), t.roomClasses());
        List<TermPlan.Difference> changed = differences.of(withReasons, r.termName(), r.stayStart(), r.stayEnd(),
                r.proposal());
        Set<String> differing = changed.stream().map(TermPlan.Difference::field).collect(Collectors.toSet());
        reasons.keySet().removeIf(field -> !differing.contains(field));
        FieldErrors errors = new FieldErrors();
        for (TermPlan.Difference d : changed) {
            if (stepFields.contains(d.field()) && (d.reason() == null || d.reason().isBlank())) {
                errors.add(d.field(), "Give a reason for changing the Manager's value.");
            }
        }
        errors.throwIfAny();
        drafts.writeReasons(t.id(), reasons);
    }

    /** After publishing: a date that has passed is fixed; a deadline whose window is open only moves later. */
    private void checkPublishedTimeline(TermDrafts.Term t, TermPlan.Timeline next, Instant now, FieldErrors errors) {
        List<String> fixed = new ArrayList<>();
        List<String> extendOnly = new ArrayList<>();
        store.limits(t, now, fixed, extendOnly);
        Map<String, Object> old = TermWizardStore.timelineValues(t.timeline());
        Map<String, Object> neu = TermWizardStore.timelineValues(next);
        for (String field : fixed) {
            if (!Objects.equals(old.get(field), neu.get(field))) {
                errors.add(field, "This date has passed, so it cannot change.");
            }
        }
        for (String field : extendOnly) {
            Object before = old.get(field);
            Object after = neu.get(field);
            if (before != null && (after == null || compare(after, before) < 0)) {
                errors.add(field, "This deadline is open: it can be extended but never shortened.");
            }
        }
    }

    private List<ValueChange> changes(TermDrafts.Term before, TermDrafts.Term after, int step) {
        List<ValueChange> out = new ArrayList<>();
        switch (step) {
            case 1 -> {
                change(out, "name", before.name(), after.name());
                change(out, "stayStart", before.stayStart(), after.stayStart());
                change(out, "stayEnd", before.stayEnd(), after.stayEnd());
            }
            case 2 -> {
                Map<String, Object> old = TermWizardStore.timelineValues(before.timeline());
                Map<String, Object> neu = TermWizardStore.timelineValues(after.timeline());
                old.keySet().forEach(field -> change(out, field, old.get(field), neu.get(field)));
            }
            case 3 -> {
                Map<Long, String> codes = supply.blocks().stream()
                        .collect(Collectors.toMap(TermSupply.Block::id, TermSupply.Block::code));
                change(out, "blocks", blockText(before.blocks(), codes), blockText(after.blocks(), codes));
                change(out, "excludedRooms", TermDifferences.codes(supply.roomCodes(before.excludedRooms()).values()),
                        TermDifferences.codes(supply.roomCodes(after.excludedRooms()).values()));
                change(out, "reservedNewPercent", Decimals.plain(before.reservedNewPercent()),
                        Decimals.plain(after.reservedNewPercent()));
                change(out, "roomTypes", offerText(before.roomTypes(), store.typeNames(), "All Room Types"),
                        offerText(after.roomTypes(), store.typeNames(), "All Room Types"));
                change(out, "roomClasses", offerText(before.roomClasses(), store.classNames(), "All Room Classes"),
                        offerText(after.roomClasses(), store.classNames(), "All Room Classes"));
            }
            case 4 -> {
                Map<Long, String> types = store.typeNames();
                Map<Long, String> classes = store.classNames();
                Set<String> keys = new LinkedHashSet<>(before.prices().keySet());
                keys.addAll(after.prices().keySet());
                for (String key : keys) {
                    Long old = before.prices().get(key);
                    Long neu = after.prices().get(key);
                    if (!Objects.equals(old, neu)) {
                        String[] ids = key.split(":");
                        out.add(new ValueChange("Price · " + types.get(Long.valueOf(ids[0])) + " · "
                                + classes.get(Long.valueOf(ids[1])), "MONEY", old == null ? null : String.valueOf(old),
                                neu == null ? null : String.valueOf(neu)));
                    }
                }
                change(out, "depositPercent", Decimals.plain(before.depositPercent()),
                        Decimals.plain(after.depositPercent()));
                change(out, "utilityDeposit", before.utilityDeposit(), after.utilityDeposit());
            }
            case 6 -> {
                change(out, "houseRules", before.houseRules(), after.houseRules());
                change(out, "faq", before.faq().size() + " questions", after.faq().size() + " questions");
                change(out, "documents", before.documents().size() + " documents",
                        after.documents().size() + " documents");
            }
            default -> {
            }
        }
        return out;
    }

    private static void change(List<ValueChange> out, String field, Object before, Object after) {
        if (!Objects.equals(before, after)) {
            out.add(new ValueChange(TermDrafts.LABELS.get(field), TermDrafts.TYPES.get(field),
                    before == null ? null : String.valueOf(before), after == null ? null : String.valueOf(after)));
        }
    }

    private static Object shortPair(ValueChange c) {
        List<String> pair = new ArrayList<>(2);
        pair.add(cut(c.before()));
        pair.add(cut(c.after()));
        return pair;
    }

    private static String cut(String value) {
        return value == null || value.length() <= 200 ? value : value.substring(0, 200) + "…";
    }

    private static String blockText(Set<Long> blocks, Map<Long, String> codes) {
        return blocks.isEmpty() ? "All Blocks"
                : TermDifferences.codes(blocks.stream().map(codes::get).filter(Objects::nonNull).toList());
    }

    @SuppressWarnings("unchecked")
    private static int compare(Object a, Object b) {
        return ((Comparable<Object>) a).compareTo(b);
    }

    /** Ids of a proposal that still exist, empty when none. */
    private static Set<Long> ids(List<String> values, Set<Long> known) {
        Set<Long> out = new LinkedHashSet<>();
        (values == null ? List.<String>of() : values).forEach(v -> {
            Long value = id(v);
            if (value != null && known.contains(value)) {
                out.add(value);
            }
        });
        return out;
    }

    /** The ids ticked; empty (= every active one, so new ones join) when all are ticked. */
    private static Set<Long> offerIds(List<String> values, Set<Long> active, String field, String message,
            FieldErrors errors) {
        if (values == null) {
            return new LinkedHashSet<>();
        }
        Set<Long> out = new java.util.TreeSet<>();
        values.forEach(v -> {
            Long value = id(v);
            if (value != null && active.contains(value)) {
                out.add(value);
            }
        });
        errors.check(!out.isEmpty(), field, message);
        return out.containsAll(active) ? new LinkedHashSet<>() : out;
    }

    private static String offerText(Set<Long> ids, Map<Long, String> names, String all) {
        return ids.isEmpty() ? all : names.entrySet().stream().filter(e -> ids.contains(e.getKey()))
                .map(Map.Entry::getValue).collect(Collectors.joining(", "));
    }

    private static String text(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static Long id(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
