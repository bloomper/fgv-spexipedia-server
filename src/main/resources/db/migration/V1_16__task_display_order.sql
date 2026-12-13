-- Where a task category comes on spex pages, as editors order them; categories with the same position come by name,
-- so 0 everywhere keeps the order by name.
ALTER TABLE task_category
    ADD COLUMN position INT NOT NULL DEFAULT 0 AFTER show_title;

-- Whether a spex page shows a task's name beside its people (spec 4.2); V1_17 turns it off for Ensemblist.
ALTER TABLE task
    ADD COLUMN show_name BIT NOT NULL DEFAULT 1 AFTER position;
