-- Spec 2026-12-05 R5: every Term uses every Room of every active Block and offers every active Room Type and Room
-- Class. The Term's own Blocks, Rooms left out and offered Room Types and Room Classes are gone (owner decision G:
-- the tables are dropped; requests stored before keep those keys in their JSON, which the server ignores). The view
-- that said which Rooms a Term used goes with them (the Term dashboard counts every Room).
DROP VIEW rpt_v_term_room;
DROP TABLE cfg_term_block;
DROP TABLE cfg_term_room_excluded;
DROP TABLE cfg_term_room_type;
DROP TABLE cfg_term_room_class;
