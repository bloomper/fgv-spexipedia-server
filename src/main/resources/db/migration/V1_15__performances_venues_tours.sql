-- Where and how often a production played (spec 4.2): its number of performances, its home venues and its tours. They
-- are the production's own, so a revival never shows its original's. They replace the fact kinds Spelplats and Antal
-- föreställningar, whose values were free text ("12 st", "1st", "31 st + 1nyupps").

-- The number of performances, home and on tour together, kept by hand
ALTER TABLE spex_page
    ADD COLUMN performances INT NULL AFTER premiere;

-- The venues the production played at home, in order
CREATE TABLE spex_venue
(
    spex_id  BIGINT       NOT NULL,
    position INT          NOT NULL,
    name     VARCHAR(200) NOT NULL,
    PRIMARY KEY (spex_id, position),
    CONSTRAINT fk_spex_venue_spex FOREIGN KEY (spex_id) REFERENCES spex (id) ON DELETE CASCADE
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci;

-- The production's tours, in order: where, from and to (yyyy, yyyy-mm or yyyy-mm-dd), how many performances, a note
CREATE TABLE spex_tour
(
    spex_id      BIGINT        NOT NULL,
    position     INT           NOT NULL,
    place        VARCHAR(200)  NOT NULL,
    starts_on    VARCHAR(10)   NULL,
    ends_on      VARCHAR(10)   NULL,
    performances INT           NULL,
    note         VARCHAR(1000) NULL,
    PRIMARY KEY (spex_id, position),
    CONSTRAINT fk_spex_tour_spex FOREIGN KEY (spex_id) REFERENCES spex (id) ON DELETE CASCADE
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci;

-- The facts' values move: the venue as the only venue, the first number of the count as the number
INSERT INTO spex_venue (spex_id, position, name)
SELECT f.spex_id, 0, LEFT(f.value, 200)
FROM spex_fact f
         JOIN kind k ON k.id = f.kind_id
WHERE k.uuid = '01900000-0000-7000-8000-000000000501';

INSERT INTO spex_page (spex_id, published, created_by, created_at)
SELECT f.spex_id, 0, 'system', NOW(6)
FROM spex_fact f
         JOIN kind k ON k.id = f.kind_id
WHERE k.uuid = '01900000-0000-7000-8000-000000000502'
  AND NOT EXISTS (SELECT 1 FROM spex_page p WHERE p.spex_id = f.spex_id);

UPDATE spex_page p
    JOIN spex_fact f ON f.spex_id = p.spex_id
    JOIN kind k ON k.id = f.kind_id AND k.uuid = '01900000-0000-7000-8000-000000000502'
SET p.performances = CAST(REGEXP_SUBSTR(f.value, '[0-9]+') AS UNSIGNED)
WHERE REGEXP_SUBSTR(f.value, '[0-9]+') IS NOT NULL;

DELETE f
FROM spex_fact f
         JOIN kind k ON k.id = f.kind_id
WHERE k.uuid IN ('01900000-0000-7000-8000-000000000501', '01900000-0000-7000-8000-000000000502');

DELETE
FROM kind
WHERE uuid IN ('01900000-0000-7000-8000-000000000501', '01900000-0000-7000-8000-000000000502');

-- The tours are a section of their own, before the links to the other applications
UPDATE kind
SET position = position + 1
WHERE type = 'SECTION'
  AND position >= (SELECT position FROM (SELECT position FROM kind WHERE uuid = '01900000-0000-7000-8000-000000000712') l);

INSERT INTO kind (uuid, type, use_for, content, name_sv, name_en, subtitle_sv, subtitle_en, aliases, position, created_by, created_at)
SELECT '01900000-0000-7000-8000-000000000713', 'SECTION', '', 'TOURS', 'Turnéer', 'Tours', 'Där spexet spelade på turné',
       'Where the spex played on tour', 'turné\nturnéer\ntours', position - 1, 'system', NOW(6)
FROM kind
WHERE uuid = '01900000-0000-7000-8000-000000000712';
