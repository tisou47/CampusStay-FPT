package vn.fpt.campusstay.service.setting;

import java.util.List;
import java.util.Map;

/**
 * Port implemented by Inventory: the Beds a Term can offer, for the wizard's Rooms and places step and the Term
 * details students read (ADR-20, spec §6.4 step 3). Settings must not read Inventory tables and Inventory already
 * depends on Settings.
 */
public interface TermSupply {

    /**
     * The Beds of one Block × Room Type × Room Class (the Room's class in the Term) that the Term can give: in service,
     * in Rooms in service, in active Blocks (every Term uses every Room: spec 2026-12-05 R5).
     *
     * @param roomsNotMatching Rooms whose furniture does not match their class (spec §6.19)
     */
    record Row(long buildingId, String block, String gender, long roomTypeId, long roomClassId, int rooms, int beds,
            int roomsNotMatching) {
    }

    /** One furniture type a Room Class requires; {@code nameVi} its Vietnamese name. */
    record Furniture(String name, String nameVi, int quantity) {
    }

    /** What the Term offers, by Block code, Room Type and Room Class. */
    List<Row> supply(long termId);

    /** The furniture each Room Class requires (spec §6.19), by Room Class id, in the furniture types' order. */
    Map<Long, List<Furniture>> classFurniture();
}
