-- Base data added after V1_5: the 2026 revival of Nobel (1996), with a fixed id like the rest. A migration of its own, so
-- that databases which already hold the base data get it too; SeededBaseData puts it in the change feed at start.
INSERT INTO spex (uuid, slug, year, parent_id, created_by, created_at)
SELECT '16d0b279-a6df-3c7a-9cee-b4f9c8e94fbd', '2026-nobel', '2026', id, 'system', NOW(6) FROM spex WHERE uuid = '687add6d-1e72-3cdd-bdcb-5b6f18e663cf';
