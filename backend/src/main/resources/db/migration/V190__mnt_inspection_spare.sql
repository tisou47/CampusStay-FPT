-- An inspection that finds an item Damaged or Missing may replace it with a spare Staff choose from the Block store
-- (user decision 01/12/2026): the spare moves into the Room (and the item's Bed) at once, the item goes to the store
-- for its Maintenance Request. The item's check keeps the spare it was replaced by, so the inspection still shows it.
ALTER TABLE mnt_inspection_room_check ADD COLUMN spare_item_id BIGINT REFERENCES inv_furniture_item (id);
