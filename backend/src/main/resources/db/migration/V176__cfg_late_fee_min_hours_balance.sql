-- The minimum time to pay a fee issued late now also covers a Balance whose Block is committed just before the Term's
-- "Balance due" milestone (workflow audit 04/12/2026): the parameter keeps its key, its label says so.
UPDATE cfg_parameter
SET label = 'Time to pay a Balance or next-Term fee issued late, at least (hours)'
WHERE key = 'renewal.fee_min_hours';
