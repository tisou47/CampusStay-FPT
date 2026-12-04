package vn.fpt.campusstay.service.setting;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import vn.fpt.campusstay.common.i18n.Locales;
import vn.fpt.campusstay.common.i18n.Messages;
import vn.fpt.campusstay.security.CurrentUser;
import vn.fpt.campusstay.security.Permission;
import vn.fpt.campusstay.service.auth.UserDirectory;
import vn.fpt.campusstay.service.setting.TermWizardService.BlockOption;
import vn.fpt.campusstay.service.setting.TermWizardService.Check;
import vn.fpt.campusstay.service.setting.TermWizardService.Editable;
import vn.fpt.campusstay.service.setting.TermWizardService.General;
import vn.fpt.campusstay.service.setting.TermWizardService.Information;
import vn.fpt.campusstay.service.setting.TermWizardService.Milestones;
import vn.fpt.campusstay.service.setting.TermWizardService.OfferOption;
import vn.fpt.campusstay.service.setting.TermWizardService.PriceRow;
import vn.fpt.campusstay.service.setting.TermWizardService.Prices;
import vn.fpt.campusstay.service.setting.TermWizardService.RefundRuleView;
import vn.fpt.campusstay.service.setting.TermWizardService.RequestRef;
import vn.fpt.campusstay.service.setting.TermWizardService.Rooms;
import vn.fpt.campusstay.service.setting.TermWizardService.Rules;
import vn.fpt.campusstay.service.setting.TermWizardService.SupplyRow;
import vn.fpt.campusstay.service.setting.TermWizardService.Weight;
import vn.fpt.campusstay.service.setting.TermWizardService.Wizard;

/** What the Term wizard shows: every step with its values, proposals, limits and checks. */
@Service
public class TermWizardView {

    private final JdbcClient jdbc;
    private final TermDrafts drafts;
    private final TermDifferences differences;
    private final TermRequestService requests;
    private final TermSupply supply;
    private final Messages messages;
    private final FeePolicy fees;
    private final EligibilityRules eligibility;
    private final MatchingCriteria matching;
    private final ObjectProvider<StudentTerms> studentTerms;
    private final UserDirectory users;
    private final CurrentUser currentUser;
    private final Clock clock;
    private final TermWizardStore store;

    public TermWizardView(JdbcClient jdbc, TermDrafts drafts, TermDifferences differences, TermRequestService requests,
            TermSupply supply, Messages messages, FeePolicy fees, EligibilityRules eligibility,
            MatchingCriteria matching, ObjectProvider<StudentTerms> studentTerms, UserDirectory users,
            CurrentUser currentUser, Clock clock, TermWizardStore store) {
        this.jdbc = jdbc;
        this.drafts = drafts;
        this.differences = differences;
        this.requests = requests;
        this.supply = supply;
        this.messages = messages;
        this.fees = fees;
        this.eligibility = eligibility;
        this.matching = matching;
        this.studentTerms = studentTerms;
        this.users = users;
        this.currentUser = currentUser;
        this.clock = clock;
        this.store = store;
    }

    // ---------------------------------------------------------------- reading

    @Transactional(readOnly = true)
    public Wizard wizard(long id) {
        currentUser.require(Permission.CONFIGURE);
        TermDrafts.Term t = drafts.get(id);
        Instant now = Instant.now(clock);
        boolean published = !t.draft();
        boolean ended = published && TermWizardStore.today(now).isAfter(t.stayEnd());
        Optional<TermRequestService.Built> request = requests.ofTerm(id);
        Optional<TermTimelines.Previous> previous = drafts.previous(t.stayStart(), id);
        Optional<TermDrafts.Term> previousTerm = store.previousTerm(t.stayStart(), id);

        RequestRef ref = request.map(r -> new RequestRef(String.valueOf(r.id()), r.code(),
                users.displayNames(List.of(r.requesterId())).get(r.requesterId()),
                TermRequestService.STATUS.get(r.status()), r.termName(), r.stayStart(), r.stayEnd(), r.proposal()))
                .orElse(null);
        List<TermPlan.Difference> changed = request
                .map(r -> differences.of(t, r.termName(), r.stayStart(), r.stayEnd(), r.proposal()))
                .orElse(List.of());

        List<String> fixed = new ArrayList<>();
        List<String> extendOnly = new ArrayList<>();
        if (published) {
            store.limits(t, now, fixed, extendOnly);
        }
        Milestones milestones = new Milestones(t.timeline(), previous.map(TermTimelines.Previous::name).orElse(null),
                previous.map(TermTimelines.Previous::stayEnd).orElse(null),
                previous.map(TermTimelines.Previous::checkOutBy).orElse(null), fixed, extendOnly);

        boolean locked = published && store.invoicesExist(id);
        Rooms rooms = rooms(t, request.map(TermRequestService.Built::proposal).orElse(null));
        Prices prices = prices(t, previousTerm.orElse(null), request.map(TermRequestService.Built::proposal).orElse(null),
                locked);
        Rules rules = rules(t);
        Information information = new Information(t.houseRules(), t.faq(), t.documents());
        List<Check> checks = published ? List.of() : store.checks(t, previous.orElse(null), changed, now).stream()
                .map(c -> new Check(c.step(), c.field(), messages.translate(c.message(), Locales.ofRequest())))
                .toList();
        Editable editable = new Editable(!ended, !ended, !ended, !ended && !locked, !published, !ended);
        return new Wizard(String.valueOf(t.id()), t.code(), t.name(), published ? statusLabel(t, now) : "Draft",
                published, t.wizardStep(), t.publishedAt(), ref,
                new General(t.code(), t.name(), t.stayStart(), t.stayEnd()), milestones, rooms, prices, rules,
                information, changed, checks, editable);
    }

    // ---------------------------------------------------------------- parts of the wizard

    private Rooms rooms(TermDrafts.Term t, TermPlan.Proposal proposal) {
        List<TermSupply.Block> blocks = supply.blocks();
        boolean all = t.blocks().isEmpty();
        List<BlockOption> options = blocks.stream()
                .map(b -> new BlockOption(String.valueOf(b.id()), b.code(), b.name(), b.gender(), b.rooms(), b.beds(),
                        all || t.blocks().contains(b.id())))
                .toList();
        List<String> excluded = supply.roomCodes(t.excludedRooms()).values().stream().sorted().toList();
        Map<Long, String> types = store.typeNames();
        Map<Long, String> classes = store.classNames();
        Map<String, Integer> requested = new HashMap<>();
        if (proposal != null && proposal.places() != null) {
            proposal.places().forEach(p -> requested.put(p.roomTypeId() + ":" + p.roomClassId() + ":" + p.gender(),
                    p.places()));
        }
        StudentTerms demand = studentTerms.getIfAvailable();
        Map<String, Long> applications = demand == null ? Map.of() : demand.liveApplicationsByChoice(t.id());
        Map<String, int[]> totals = new LinkedHashMap<>();
        for (TermSupply.Row r : supply.supply(t.id(), new TermCatalog.TermRooms(t.blocks(), t.excludedRooms(),
                t.roomTypes(), t.roomClasses()))) {
            int[] sum = totals.computeIfAbsent(r.roomTypeId() + ":" + r.roomClassId() + ":" + r.gender(),
                    k -> new int[3]);
            sum[0] += r.rooms();
            sum[1] += r.beds();
            sum[2] += r.roomsNotMatching();
        }
        Set<String> keys = new LinkedHashSet<>(totals.keySet());
        keys.addAll(requested.keySet());
        keys.addAll(applications.keySet());
        List<SupplyRow> rows = keys.stream()
                .map(k -> {
                    String[] p = k.split(":");
                    int[] sum = totals.getOrDefault(k, new int[3]);
                    return new SupplyRow(p[0], types.get(Long.valueOf(p[0])), p[1], classes.get(Long.valueOf(p[1])),
                            p[2], sum[0], sum[1], sum[2], requested.get(k), applications.getOrDefault(k, 0L));
                })
                .sorted((a, b) -> {
                    int byType = order(types, a.roomTypeId()) - order(types, b.roomTypeId());
                    if (byType != 0) {
                        return byType;
                    }
                    int byClass = order(classes, a.roomClassId()) - order(classes, b.roomClassId());
                    return byClass != 0 ? byClass : b.gender().compareTo(a.gender());
                })
                .toList();
        int beds = rows.stream().mapToInt(SupplyRow::beds).sum();
        int reserved = BigDecimal.valueOf(beds).multiply(t.reservedNewPercent()).divide(TermWizardStore.HUNDRED, 0, RoundingMode.HALF_UP)
                .intValue();
        List<OfferOption> typeOptions = store.activeTypes().stream()
                .map(x -> new OfferOption(String.valueOf(x.id()), x.name(),
                        t.roomTypes().isEmpty() || t.roomTypes().contains(x.id())))
                .toList();
        List<OfferOption> classOptions = store.activeClasses().stream()
                .map(x -> new OfferOption(String.valueOf(x.id()), x.name(),
                        t.roomClasses().isEmpty() || t.roomClasses().contains(x.id())))
                .toList();
        return new Rooms(options, all, excluded, Decimals.plain(t.reservedNewPercent()), rows, beds, reserved,
                typeOptions, classOptions, !t.draft());
    }

    private Prices prices(TermDrafts.Term t, TermDrafts.Term previous, TermPlan.Proposal proposal, boolean locked) {
        Map<String, Long> requested = new HashMap<>();
        if (proposal != null && proposal.prices() != null) {
            proposal.prices().forEach(p -> requested.put(p.roomTypeId() + ":" + p.roomClassId(), p.price()));
        }
        List<PriceRow> rows = new ArrayList<>();
        for (Catalog.RoomTypeInfo type : TermWizardStore.offered(store.activeTypes(), t.roomTypes(), Catalog.RoomTypeInfo::id)) {
            for (Catalog.RoomClassInfo c : TermWizardStore.offered(store.activeClasses(), t.roomClasses(), Catalog.RoomClassInfo::id)) {
                String key = type.id() + ":" + c.id();
                OptionalLong standard = fees.defaultTermPrice(type.id(), c.id());
                Long price = t.prices().get(key);
                if (price == null && standard.isEmpty()) {
                    continue;
                }
                rows.add(new PriceRow(String.valueOf(type.id()), type.name(), String.valueOf(c.id()), c.name(),
                        price != null ? price : standard.getAsLong(),
                        standard.isPresent() ? standard.getAsLong() : null,
                        previous == null ? null : previous.prices().get(key), requested.get(key)));
            }
        }
        BigDecimal defaultPercent = Decimals.plain(fees.depositRate().movePointRight(2));
        return new Prices(rows, t.depositPercent() == null ? defaultPercent : Decimals.plain(t.depositPercent()),
                t.utilityDeposit() == null ? fees.utilityDeposit() : t.utilityDeposit(), defaultPercent,
                fees.utilityDeposit(), previous == null ? null : previous.name(), locked);
    }

    private Rules rules(TermDrafts.Term t) {
        boolean fixed = !t.draft();
        List<String> criteria = (fixed ? eligibility.enabled(t.id()) : eligibility.enabled()).stream()
                .map(EligibilityRules.Criterion::title).toList();
        List<String> groupKeys = fixed ? eligibility.priorityGroupKeys(t.id()) : eligibility.priorityGroupKeys();
        Map<String, String> groupTitles = new HashMap<>();
        jdbc.sql("SELECT key, title FROM cfg_priority_group")
                .query((rs, i) -> Map.entry(rs.getString("key"), rs.getString("title"))).list()
                .forEach(e -> groupTitles.put(e.getKey(), e.getValue()));
        MatchingCriteria.Snapshot snapshot = fixed ? matching.forTerm(t.id()) : matching.active();
        List<Integer> inUse = snapshot.weights().stream().map(w -> percent(w.value())).toList();
        List<Weight> weights = snapshot.weights().stream()
                .map(w -> new Weight(w.label(), MatchingLevels.level(true, percent(w.value()), inUse)))
                .toList();
        List<RefundRuleView> refunds = jdbc.sql("""
                SELECT description, refund_percent, approver_role FROM cfg_refund_rule WHERE active ORDER BY sort_order, id
                """)
                .query((rs, i) -> new RefundRuleView(rs.getString("description"),
                        Decimals.plain(rs.getBigDecimal("refund_percent")), approver(rs.getString("approver_role"))))
                .list();
        return new Rules(fixed, criteria, groupKeys.stream().map(k -> groupTitles.getOrDefault(k, k)).toList(),
                snapshot.label(), weights, Decimals.plain(snapshot.boost()), refunds);
    }

    private static int order(Map<Long, String> names, String id) {
        int i = 0;
        for (Long key : names.keySet()) {
            if (String.valueOf(key).equals(id)) {
                return i;
            }
            i++;
        }
        return i;
    }

    private String statusLabel(TermDrafts.Term t, Instant now) {
        LocalDate today = TermWizardStore.today(now);
        TermPlan.Timeline v = t.timeline();
        if (v.registrationOpensAt() != null && v.registrationClosesAt() != null && !now.isBefore(v.registrationOpensAt())
                && now.isBefore(v.registrationClosesAt())) {
            return "Registration open";
        }
        if (today.isAfter(t.stayEnd())) {
            return "Closed";
        }
        return today.isBefore(t.stayStart()) ? "Published" : "In stay";
    }

    private static String approver(String code) {
        return switch (code) {
            case "SYSTEM" -> "System";
            case "STAFF" -> "Staff";
            case "MANAGER" -> "Manager";
            default -> "Admin";
        };
    }

    private static int percent(BigDecimal fraction) {
        return fraction.movePointRight(2).setScale(0, RoundingMode.HALF_UP).intValue();
    }
}
