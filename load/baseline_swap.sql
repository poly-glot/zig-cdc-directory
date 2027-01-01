DROP TABLE IF EXISTS categories_baseline, links_baseline, demo_state;
CREATE TABLE demo_state (first_change_at TIMESTAMP(6) NULL, id TINYINT NOT NULL PRIMARY KEY);
INSERT INTO demo_state (id) VALUES (1);
RENAME TABLE categories_loading TO categories_baseline, links_loading TO links_baseline;
