-- The 2008 revival of Cæsarion is a revival of the original 1950 spex, not of the 1953 one: 1953 is the same spex played
-- again, and the 1978, 2008 and 2010 revivals all belong to 1950. Base data from V1_5 had 2008 under 1953.
UPDATE spex
SET parent_id = (SELECT id FROM (SELECT id FROM spex WHERE uuid = '36beacff-88b1-3149-b1f9-ae1874f10f50') AS original)
WHERE uuid = 'd7830994-aa4e-3d2b-b738-e7bf13efb1e8';

-- The change feed only ever grows, and SeededBaseData adds records it has not fed, never a changed one: so the new parent
-- is fed here, from the record's latest entry. Nothing to do on a database that has not fed it yet (it will be fed as it
-- is), nor when the latest entry already has this parent.
INSERT INTO change_feed_entry (kind, record_id, change_type, payload, at)
SELECT latest.kind, latest.record_id, 'UPSERT',
       JSON_SET(latest.payload, '$.parentId', '36beacff-88b1-3149-b1f9-ae1874f10f50'), NOW(6)
FROM (SELECT kind, record_id, payload
      FROM change_feed_entry
      WHERE kind = 'SPEX' AND record_id = 'd7830994-aa4e-3d2b-b738-e7bf13efb1e8'
      ORDER BY sequence DESC
      LIMIT 1) AS latest
WHERE latest.payload ->> '$.parentId' <> '36beacff-88b1-3149-b1f9-ae1874f10f50';
