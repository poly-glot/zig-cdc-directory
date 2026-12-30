CREATE DATABASE IF NOT EXISTS directory CHARACTER SET utf8mb4;

CREATE TABLE directory.categories (
  id            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT PRIMARY KEY,
  parent_id     BIGINT UNSIGNED NULL,
  name          VARCHAR(128)  NOT NULL,
  slug          VARCHAR(128)  NOT NULL,
  path          VARCHAR(768) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL,
  id_path       VARCHAR(255)  NOT NULL,
  top           VARCHAR(128)  NOT NULL,
  link_count    INT UNSIGNED  NOT NULL DEFAULT 0,
  subtree_count INT UNSIGNED  NOT NULL DEFAULT 0,
  created_at    TIMESTAMP(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  updated_at    TIMESTAMP(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  KEY categories_parent_name (parent_id, name),
  KEY categories_name (name),
  KEY categories_id_path (id_path),
  UNIQUE KEY categories_path (path),
  CONSTRAINT categories_parent FOREIGN KEY (parent_id) REFERENCES directory.categories (id) ON DELETE RESTRICT
) DEFAULT CHARACTER SET utf8mb4;

CREATE TABLE directory.links (
  id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT PRIMARY KEY,
  category_id BIGINT UNSIGNED NOT NULL,
  url         VARCHAR(512)  NOT NULL,
  title       VARCHAR(255)  NOT NULL,
  description VARCHAR(1024) NOT NULL DEFAULT '',
  status      ENUM('pending','approved','rejected') NOT NULL DEFAULT 'pending',
  embedding   VARBINARY(384) NULL,
  created_at  TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  updated_at  TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  CONSTRAINT links_embedding CHECK (embedding IS NULL OR LENGTH(embedding) = 384),
  KEY links_category_status (category_id, status, id),
  FULLTEXT KEY links_text (title, description),
  CONSTRAINT links_category FOREIGN KEY (category_id) REFERENCES directory.categories (id) ON DELETE CASCADE
) DEFAULT CHARACTER SET utf8mb4;
