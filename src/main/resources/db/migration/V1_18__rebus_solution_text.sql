-- A rebus may be solved in words, beside or instead of an image of the solution (spec 4.2)
ALTER TABLE spex_page
    ADD COLUMN rebus_solution_text TEXT NULL AFTER rebus_solution_id;
