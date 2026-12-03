package vn.fpt.campusstay.event;

/**
 * A final check-in inventory found an item Damaged or Missing that the Room's record had in use (ASG). MNT opens a
 * Furniture Maintenance Request, or plans a spare from the Block store for a Missing item. Never charged to the
 * student who found it.
 *
 * @param condition   {@code DAMAGED} or {@code MISSING}
 * @param openRequest always open a request (no planned spare): Staff are replacing the item from the store themselves
 * @param assignTo    the Staff member who found it in the Room and takes the request (assigned at once), or null for
 *                    the Block's routing
 */
public record FurnitureFoundDamaged(long roomId, long furnitureItemId, String condition, String note, long reporterId,
        String source, boolean openRequest, Long assignTo) {

    public FurnitureFoundDamaged(long roomId, long furnitureItemId, String condition, String note, long reporterId,
            String source) {
        this(roomId, furnitureItemId, condition, note, reporterId, source, false, null);
    }
}
