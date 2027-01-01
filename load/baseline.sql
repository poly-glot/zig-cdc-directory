DROP TABLE IF EXISTS categories_loading, links_loading;
CREATE TABLE categories_loading LIKE categories;
CREATE TABLE links_loading LIKE links;
ALTER TABLE categories_loading DROP KEY categories_parent_name, DROP KEY categories_name,
  DROP KEY categories_id_path, DROP KEY categories_path;
ALTER TABLE links_loading DROP KEY links_category_status, DROP KEY links_text;
