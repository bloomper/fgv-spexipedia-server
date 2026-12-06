-- How a spex page shows the people of a task category (spec 4.2): the order of its people (PersonOrder: by task, then
-- last name, by default) and whether the category's name is shown as a heading over them. Tasks get a position, by which
-- they come in their category; tasks with the same position come by name, so 0 everywhere keeps the order by name.
ALTER TABLE task_category
    ADD COLUMN person_order VARCHAR(20) NOT NULL DEFAULT 'TASK_LAST_NAME' AFTER instruments,
    ADD COLUMN show_title   BIT         NOT NULL DEFAULT 1 AFTER person_order;

ALTER TABLE task
    ADD COLUMN position INT NOT NULL DEFAULT 0 AFTER board;

-- "Annat" (other) collects the tasks of no other category; its name says nothing over them on a page
UPDATE task_category
SET show_title = 0
WHERE uuid = '2c0e0fde-3db8-36a7-97f6-661d504f682f';
