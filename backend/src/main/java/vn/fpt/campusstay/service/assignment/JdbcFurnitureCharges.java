package vn.fpt.campusstay.service.assignment;

import java.time.Clock;
import java.time.Instant;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** {@link FurnitureCharges} from the item's last record (inspection, final check-in report or check-out). */
@Component
class JdbcFurnitureCharges implements FurnitureCharges {

    private final HandoverCore core;
    private final ItemDamageCharges charges;
    private final Clock clock;

    JdbcFurnitureCharges(HandoverCore core, ItemDamageCharges charges, Clock clock) {
        this.core = core;
        this.charges = charges;
        this.clock = clock;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public long chargeRepair(long itemId, long roomId, String requestCode, long requestId, Instant reportedAt) {
        HandoverCore.Baseline record = core.baselines(roomId, -1).get(itemId);
        if (record == null) {
            return 0;
        }
        // shortcut: a repair is priced as Damaged (the request carries no condition); add one if Missing is repaired.
        return charges.charge(roomId, itemId, record.condition(), record.at(), "DAMAGED",
                reportedAt == null ? Instant.now(clock) : reportedAt, 0,
                "MAINTENANCE", requestId, "Repair " + requestCode);
    }
}
