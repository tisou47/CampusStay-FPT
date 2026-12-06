-- A check-in inventory item found Missing (or Damaged) may be replaced by Staff with a spare of its type from the
-- Block store (user decision 03/12/2026): the spare moves into the Room at once, the item goes to the store, and the
-- item gets its Maintenance Request. The inventory keeps which spare replaced the item, who did it and when.
ALTER TABLE asg_handover_item ADD COLUMN spare_item_id BIGINT REFERENCES inv_furniture_item (id);
ALTER TABLE asg_handover_item ADD COLUMN replaced_at TIMESTAMPTZ;
ALTER TABLE asg_handover_item ADD COLUMN replaced_by BIGINT REFERENCES auth_user (id);
