-- FGV's other applications are called applications, not services: the LINKS section kind's subtitle seeded in V1_10,
-- where admins have not changed it
UPDATE kind
SET subtitle_sv = 'I FGV:s andra applikationer'
WHERE uuid = '01900000-0000-7000-8000-000000000712'
  AND subtitle_sv = 'I FGV:s andra tjänster';

UPDATE kind
SET subtitle_en = 'In FGV''s other applications'
WHERE uuid = '01900000-0000-7000-8000-000000000712'
  AND subtitle_en = 'In FGV''s other services';
