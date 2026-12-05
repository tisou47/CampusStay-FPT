package vn.fpt.campusstay.service.setting;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

/**
 * Compares the Term the Admin built with the Manager's request (spec §6.3 step 4): every value the Manager proposed
 * and the Term has differently, with the reason the Admin gave. Values the Manager left empty are not differences.
 */
@Component
class TermDifferences {

    private final Catalog catalog;

    TermDifferences(Catalog catalog) {
        this.catalog = catalog;
    }

    List<TermPlan.Difference> of(TermDrafts.Term term, String proposedName, LocalDate proposedStart,
            LocalDate proposedEnd, TermPlan.Proposal proposal) {
        List<TermPlan.Difference> result = new ArrayList<>();
        Map<String, String> reasons = term.changeReasons();
        add(result, reasons, "name", proposedName, term.name());
        add(result, reasons, "stayStart", text(proposedStart), text(term.stayStart()));
        add(result, reasons, "stayEnd", text(proposedEnd), text(term.stayEnd()));
        TermPlan.Timeline p = proposal.timeline() == null ? TermPlan.Timeline.empty() : proposal.timeline();
        TermPlan.Timeline b = term.timeline();
        add(result, reasons, "publishAt", text(p.publishAt()), text(b.publishAt()));
        add(result, reasons, "requestsOpenAt", text(p.requestsOpenAt()), text(b.requestsOpenAt()));
        add(result, reasons, "requestsCloseAt", text(p.requestsCloseAt()), text(b.requestsCloseAt()));
        add(result, reasons, "decisionsDueAt", text(p.decisionsDueAt()), text(b.decisionsDueAt()));
        add(result, reasons, "reconciliationDueAt", text(p.reconciliationDueAt()), text(b.reconciliationDueAt()));
        add(result, reasons, "feesIssueAt", text(p.feesIssueAt()), text(b.feesIssueAt()));
        add(result, reasons, "feesDueAt", text(p.feesDueAt()), text(b.feesDueAt()));
        add(result, reasons, "registrationOpensAt", text(p.registrationOpensAt()), text(b.registrationOpensAt()));
        add(result, reasons, "registrationClosesAt", text(p.registrationClosesAt()), text(b.registrationClosesAt()));
        add(result, reasons, "resultsPublishedAt", text(p.resultsPublishedAt()), text(b.resultsPublishedAt()));
        add(result, reasons, "round2ClosesAt", text(p.round2ClosesAt()), text(b.round2ClosesAt()));
        add(result, reasons, "round2ResultsBy", text(p.round2ResultsBy()), text(b.round2ResultsBy()));
        add(result, reasons, "roommateHours", text(p.roommateHours()), text(b.roommateHours()));
        add(result, reasons, "depositHours", text(p.depositHours()), text(b.depositHours()));
        add(result, reasons, "balanceDueAt", text(p.balanceDueAt()), text(b.balanceDueAt()));
        add(result, reasons, "checkInStart", text(p.checkInStart()), text(b.checkInStart()));
        add(result, reasons, "checkInEnd", text(p.checkInEnd()), text(b.checkInEnd()));
        add(result, reasons, "checkOutBy", text(p.checkOutBy()), text(b.checkOutBy()));

        if (proposal.reservedNewPercent() != null) {
            add(result, reasons, "reservedNewPercent", percent(proposal.reservedNewPercent()),
                    percent(term.reservedNewPercent()));
        }
        if (proposal.depositPercent() != null) {
            add(result, reasons, "depositPercent", percent(proposal.depositPercent()), percent(term.depositPercent()));
        }
        add(result, reasons, "utilityDeposit", text(proposal.utilityDeposit()), text(term.utilityDeposit()));
        add(result, reasons, "houseRules", proposal.houseRules(), term.houseRules());
        if (proposal.faq() != null && !proposal.faq().equals(term.faq())) {
            add(result, reasons, "faq", proposal.faq().size() + " questions", term.faq().size() + " questions (changed)");
        }
        Map<Long, String> types = catalog.roomTypes().stream()
                .collect(Collectors.toMap(Catalog.RoomTypeInfo::id, Catalog.RoomTypeInfo::name));
        Map<Long, String> classes = catalog.roomClasses().stream()
                .collect(Collectors.toMap(Catalog.RoomClassInfo::id, Catalog.RoomClassInfo::name));
        for (TermPlan.Price price : proposal.prices() == null ? List.<TermPlan.Price>of() : proposal.prices()) {
            if (price.price() == null) {
                continue;
            }
            String key = price.roomTypeId() + ":" + price.roomClassId();
            Long built = term.prices().get(key);
            if (!Objects.equals(built, price.price())) {
                String field = "price:" + key;
                result.add(new TermPlan.Difference(field, "Price · " + types.get(Long.valueOf(price.roomTypeId())) + " · "
                        + classes.get(Long.valueOf(price.roomClassId())), "MONEY", String.valueOf(price.price()),
                        built == null ? null : String.valueOf(built), reasons.get(field)));
            }
        }
        return result;
    }

    private static void add(List<TermPlan.Difference> out, Map<String, String> reasons, String field, String proposed,
            String built) {
        if (proposed != null && !proposed.equals(built)) {
            out.add(new TermPlan.Difference(field, TermDrafts.LABELS.get(field), TermDrafts.TYPES.get(field), proposed,
                    built, reasons.get(field)));
        }
    }

    private static String percent(BigDecimal value) {
        return value == null ? null : Decimals.plain(value).toPlainString();
    }

    private static String text(Object value) {
        return value == null ? null : String.valueOf(value);
    }
}
