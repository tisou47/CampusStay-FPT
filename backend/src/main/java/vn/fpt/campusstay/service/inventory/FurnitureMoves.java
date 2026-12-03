package vn.fpt.campusstay.service.inventory;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import vn.fpt.campusstay.common.audit.AuditLog;
import vn.fpt.campusstay.dto.PageQuery;
import vn.fpt.campusstay.exception.ApiException;
import vn.fpt.campusstay.exception.FieldErrors;
import vn.fpt.campusstay.security.BlockScope;
import vn.fpt.campusstay.security.BlockSelection;
import vn.fpt.campusstay.security.CurrentUser;
import vn.fpt.campusstay.security.Permission;
import vn.fpt.campusstay.service.auth.UserDirectory;
import vn.fpt.campusstay.service.inventory.FurnitureService.MovePage;
import vn.fpt.campusstay.service.inventory.FurnitureService.MoveRow;
import vn.fpt.campusstay.service.inventory.FurnitureService.Moved;
import vn.fpt.campusstay.service.inventory.FurnitureStore.Item;
import vn.fpt.campusstay.service.inventory.FurnitureStore.Place;

/** Moving furniture between Rooms and store rooms, at once or planned. */
@Service
public class FurnitureMoves {

    private static final Map<String, String> MOVE_STATUSES = Map.of("PLANNED", "Planned", "DONE", "Done",
            "CANCELLED", "Cancelled");
    private static final int MAX_MOVE = 200;

    private final JdbcClient jdbc;
    private final CurrentUser currentUser;
    private final BlockScope blockScope;
    private final UserDirectory users;
    private final AuditLog audit;
    private final Clock clock;
    private final FurnitureBeds beds;
    private final FurnitureStore store;

    public FurnitureMoves(JdbcClient jdbc, CurrentUser currentUser, BlockScope blockScope, UserDirectory users,
            AuditLog audit, Clock clock, FurnitureBeds beds, FurnitureStore store) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.blockScope = blockScope;
        this.users = users;
        this.audit = audit;
        this.clock = clock;
        this.beds = beds;
        this.store = store;
    }

    // ---------------------------------------------------------------- moves

    /**
     * Moves items to a Room or to the store of a Block, now or as a planned move. Inside the user's Blocks:
     * Staff and Managers; to another Block: Managers only.
     *
     * @param toRoom  a Room code, or null with {@code toStore}
     * @param toStore a Block code: its store
     */
    @Transactional
    public Moved move(List<Long> itemIds, String toRoom, String toStore, String reason, Boolean planned) {
        currentUser.require(Permission.MANAGE_FURNITURE);
        FieldErrors errors = new FieldErrors();
        Set<Long> ids = itemIds == null ? Set.of() : itemIds.stream().filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        errors.check(!ids.isEmpty(), "items", "Choose at least one item.");
        errors.check(ids.size() <= MAX_MOVE, "items", "Move at most " + MAX_MOVE + " items at a time.");
        boolean hasRoom = toRoom != null && !toRoom.isBlank();
        boolean hasStore = toStore != null && !toStore.isBlank();
        errors.check(hasRoom != hasStore, "to", "Choose a Room or a Block store.");
        String why = reason == null ? "" : reason.trim();
        errors.check(!why.isEmpty(), "reason", "Write why the items move.");
        errors.check(why.length() <= 300, "reason", "Keep the reason under 300 characters.");
        errors.throwIfAny();
        Place to = store.target(hasRoom ? toRoom : null, hasStore ? toStore : null);
        blockScope.check(to.buildingId());
        List<Item> items = store.lock(List.copyOf(ids));
        boolean manager = Permission.MANAGE_FURNITURE_CATALOGUE.allows(currentUser.get().role());
        Set<Long> withPlannedMove = Set.copyOf(jdbc.sql("""
                SELECT item_id FROM inv_furniture_move WHERE item_id IN (:ids) AND status = 'PLANNED'
                """).param("ids", List.copyOf(ids)).query(Long.class).list());
        for (Item item : items) {
            blockScope.check(item.place().buildingId());
            if ("DISPOSED".equals(item.status())) {
                throw ApiException.conflict("ITEM_DISPOSED", "Item " + item.assetCode() + " is disposed and cannot change.");
            }
            if (item.place().buildingId() != to.buildingId() && !manager) {
                throw ApiException.forbidden("CROSS_BLOCK", "Only a Manager moves furniture to another Block.");
            }
            if (Objects.equals(item.place().roomId(), to.roomId())
                    && (to.roomId() != null || item.place().buildingId() == to.buildingId())) {
                throw ApiException.conflict("SAME_LOCATION", "Item " + item.assetCode() + " is already in "
                        + to.label() + ".");
            }
            if (withPlannedMove.contains(item.id())) {
                throw ApiException.conflict("MOVE_PLANNED", "Item " + item.assetCode()
                        + " already has a planned move. Finish or cancel it first.");
            }
        }
        boolean plan = Boolean.TRUE.equals(planned);
        Timestamp now = Timestamp.from(Instant.now(clock));
        for (Item item : items) {
            jdbc.sql("""
                    INSERT INTO inv_furniture_move (item_id, from_room_id, from_store_building_id, to_room_id,
                                                    to_store_building_id, reason, status, created_by, created_at,
                                                    closed_by, closed_at)
                    VALUES (:item, :fromRoom, :fromStore, :toRoom, :toStore, :reason, :status, :by, :now, :closedBy, :closedAt)
                    """)
                    .param("item", item.id()).param("fromRoom", item.place().roomId())
                    .param("fromStore", item.place().roomId() == null ? item.place().buildingId() : null)
                    .param("toRoom", to.roomId()).param("toStore", to.roomId() == null ? to.buildingId() : null)
                    .param("reason", why).param("status", plan ? "PLANNED" : "DONE").param("by", currentUser.id())
                    .param("now", now).param("closedBy", plan ? null : currentUser.id()).param("closedAt", plan ? null : now)
                    .update();
            if (!plan) {
                apply(item, to, why, now);
            }
            Map<String, Object> change = new LinkedHashMap<>();
            change.put("from", item.place().label());
            change.put("to", to.label());
            change.put("reason", why);
            audit.record(plan ? "FURNITURE_MOVE_PLANNED" : "FURNITURE_MOVED", AuditLog.Tone.INFO, "Furniture item",
                    item.id(), item.assetCode(), change);
        }
        return new Moved(plan ? 0 : items.size(), plan ? items.size() : 0);
    }

    /** @param status Planned (default), Done or Cancelled */
    @Transactional(readOnly = true)
    public MovePage moves(String block, String status, PageQuery page) {
        currentUser.require(Permission.VIEW_INVENTORY);
        BlockSelection scope = blockScope.resolve(block);
        String code = MOVE_STATUSES.entrySet().stream()
                .filter(e -> status != null && e.getValue().equalsIgnoreCase(status.trim())).map(Map.Entry::getKey)
                .findFirst().orElse("PLANNED");
        record Row(MoveRow row, long createdBy, Long closedBy, long total) {
        }
        List<Row> rows = jdbc.sql("""
                SELECT m.id, m.item_id, i.asset_code, t.name, t.name_vi, m.reason, m.status, m.created_by, m.created_at,
                       m.closed_by, m.closed_at,
                       fr.code AS from_room, COALESCE(frb.code, fsb.code) AS from_block,
                       tr.code AS to_room, COALESCE(trb.code, tsb.code) AS to_block,
                       count(*) OVER () AS total
                FROM inv_furniture_move m JOIN inv_furniture_item i ON i.id = m.item_id
                JOIN inv_furniture_type t ON t.id = i.furniture_type_id
                LEFT JOIN inv_room fr ON fr.id = m.from_room_id LEFT JOIN inv_building frb ON frb.id = fr.building_id
                LEFT JOIN inv_building fsb ON fsb.id = m.from_store_building_id
                LEFT JOIN inv_room tr ON tr.id = m.to_room_id LEFT JOIN inv_building trb ON trb.id = tr.building_id
                LEFT JOIN inv_building tsb ON tsb.id = m.to_store_building_id
                WHERE m.status = :status AND (COALESCE(fr.building_id, m.from_store_building_id) IN (:b)
                                              OR COALESCE(tr.building_id, m.to_store_building_id) IN (:b))
                ORDER BY m.created_at DESC, m.id DESC
                LIMIT :limit OFFSET :offset
                """)
                .param("status", code).param("b", List.copyOf(scope.ids()))
                .param("limit", page.limit()).param("offset", page.offset())
                .query((rs, i) -> new Row(new MoveRow(String.valueOf(rs.getLong("id")), String.valueOf(rs.getLong("item_id")),
                        rs.getString("asset_code"), rs.getString("name"), rs.getString("name_vi"),
                        FurnitureStore.location(rs.getString("from_room"), rs.getString("from_block")),
                        FurnitureStore.location(rs.getString("to_room"), rs.getString("to_block")), rs.getString("reason"),
                        MOVE_STATUSES.get(rs.getString("status")), null, rs.getTimestamp("created_at").toInstant(), null,
                        instant(rs, "closed_at")), rs.getLong("created_by"), rs.getObject("closed_by", Long.class),
                        rs.getLong("total")))
                .list();
        Set<Long> people = new HashSet<>();
        rows.forEach(r -> {
            people.add(r.createdBy());
            if (r.closedBy() != null) {
                people.add(r.closedBy());
            }
        });
        Map<Long, String> names = users.displayNames(people);
        List<MoveRow> items = rows.stream().map(r -> new MoveRow(r.row().id(), r.row().itemId(), r.row().assetCode(),
                r.row().type(), r.row().typeVi(), r.row().from(), r.row().to(), r.row().reason(), r.row().status(),
                names.get(r.createdBy()), r.row().createdAt(), r.closedBy() == null ? null : names.get(r.closedBy()),
                r.row().closedAt())).toList();
        return new MovePage(items, rows.isEmpty() ? 0 : rows.getFirst().total(), List.copyOf(MOVE_STATUSES.values()));
    }

    /** The planned move happened: the item is now at its new place. Staff of either Block may record it. */
    @Transactional
    public void finishMove(long moveId) {
        closeMove(moveId, true);
    }

    @Transactional
    public void cancelMove(long moveId) {
        closeMove(moveId, false);
    }

    // ---------------------------------------------------------------- helpers

    private void closeMove(long moveId, boolean done) {
        currentUser.require(Permission.MANAGE_FURNITURE);
        record Move(long id, long itemId, String status, Long fromRoom, Long fromStore, Long toRoom, Long toStore,
                String reason) {
        }
        Move move = jdbc.sql("SELECT * FROM inv_furniture_move WHERE id = :id FOR UPDATE").param("id", moveId)
                .query((rs, i) -> new Move(rs.getLong("id"), rs.getLong("item_id"), rs.getString("status"),
                        rs.getObject("from_room_id", Long.class), rs.getObject("from_store_building_id", Long.class),
                        rs.getObject("to_room_id", Long.class), rs.getObject("to_store_building_id", Long.class),
                        rs.getString("reason")))
                .optional().orElseThrow(() -> ApiException.notFound("This move does not exist."));
        Item item = store.lock(List.of(move.itemId())).getFirst();
        Place from = move.fromRoom() != null ? roomPlace(move.fromRoom()) : store.storePlace(move.fromStore());
        Place to = move.toRoom() != null ? roomPlace(move.toRoom()) : store.storePlace(move.toStore());
        Set<Long> scope = blockScope.resolve(null).ids();
        if (!scope.contains(from.buildingId()) && !scope.contains(to.buildingId())) {
            throw ApiException.forbidden("BLOCK_OUT_OF_SCOPE", "You do not have access to this Block.");
        }
        if (!"PLANNED".equals(move.status())) {
            throw ApiException.conflict("MOVE_CLOSED", "This move is already " + MOVE_STATUSES.get(move.status())
                    .toLowerCase(Locale.ROOT) + ".");
        }
        if (done && move.toRoom() != null && "RETIRED".equals(jdbc.sql("SELECT status FROM inv_room WHERE id = :id")
                .param("id", move.toRoom()).query(String.class).single())) {
            throw ApiException.conflict("ROOM_RETIRED", to.label() + " is no longer used. Cancel this move instead.");
        }
        Timestamp now = Timestamp.from(Instant.now(clock));
        jdbc.sql("UPDATE inv_furniture_move SET status = :status, closed_by = :by, closed_at = :now WHERE id = :id")
                .param("status", done ? "DONE" : "CANCELLED").param("by", currentUser.id()).param("now", now)
                .param("id", moveId).update();
        if (done) {
            apply(item, to, move.reason(), now);
        }
        Map<String, Object> change = new LinkedHashMap<>();
        change.put("from", item.place().label());
        change.put("to", to.label());
        audit.record(done ? "FURNITURE_MOVED" : "FURNITURE_MOVE_CANCELLED", AuditLog.Tone.INFO, "Furniture item",
                item.id(), item.assetCode(), change);
    }

    /** Puts the item at its new place; In store items in a Room are In use, items in use in a store are In store. */
    private void apply(Item item, Place to, String reason, Timestamp now) {
        String status = item.status();
        if (to.roomId() == null && "IN_USE".equals(status)) {
            status = "IN_STORE";
        } else if (to.roomId() != null && "IN_STORE".equals(status)) {
            status = "IN_USE";
        }
        jdbc.sql("""
                UPDATE inv_furniture_item SET room_id = :room, store_building_id = :store, status = :status,
                       updated_at = :now, version = version + 1
                WHERE id = :id
                """)
                .param("room", to.roomId()).param("store", to.roomId() == null ? to.buildingId() : null)
                .param("status", status).param("now", now).param("id", item.id())
                .update();
        store.event(item.id(), "MOVED", item.place().label(), to.label(), reason);
        // Unlinks the item from its old Bed; links it (or another item of its old Room) to a free Bed.
        if (to.roomId() != null) {
            beds.relink(to.roomId());
        }
        if (item.place().roomId() != null && !item.place().roomId().equals(to.roomId())) {
            beds.relink(item.place().roomId());
        }
    }

    private Place roomPlace(long roomId) {
        return jdbc.sql("""
                SELECT r.id, r.building_id, r.code, b.code AS block FROM inv_room r JOIN inv_building b ON b.id = r.building_id
                WHERE r.id = :id
                """).param("id", roomId)
                .query((rs, i) -> new Place(rs.getLong("id"), rs.getLong("building_id"), rs.getString("code"),
                        rs.getString("block")))
                .single();
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }
}
