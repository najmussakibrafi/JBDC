-- VOICEBRIDGE MySQL 8.0 Schema (Full Bangla UTF-8mb4 Support)
-- Open this file in MySQL Workbench anytime to inspect your live VOICEBRIDGE database!

CREATE DATABASE IF NOT EXISTS voicebridge
  CHARACTER SET utf8mb4
  COLLATE utf8mb4_unicode_ci;

USE voicebridge;

CREATE TABLE IF NOT EXISTS user_profiles (
  device_id VARCHAR(128) NOT NULL PRIMARY KEY,
  name VARCHAR(120) NOT NULL DEFAULT '',
  blood_group VARCHAR(16) NOT NULL DEFAULT '',
  health_notes VARCHAR(255) NOT NULL DEFAULT '',
  emergency_phone VARCHAR(40) NOT NULL DEFAULT '',
  speech_rate FLOAT NOT NULL DEFAULT 0.92,
  updated_at BIGINT NOT NULL DEFAULT 0,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  last_synced_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS custom_phrases (
  device_id VARCHAR(128) NOT NULL,
  client_id VARCHAR(128) NOT NULL,
  label VARCHAR(200) NOT NULL,
  sentence TEXT NOT NULL,
  category VARCHAR(64) NOT NULL DEFAULT 'personal',
  created_at BIGINT NOT NULL,
  updated_at BIGINT NOT NULL,
  is_deleted TINYINT(1) NOT NULL DEFAULT 0,
  PRIMARY KEY (device_id, client_id),
  INDEX idx_phrases_device_time (device_id, is_deleted, created_at DESC),
  CONSTRAINT fk_phrases_device FOREIGN KEY (device_id)
    REFERENCES user_profiles(device_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS favorites (
  device_id VARCHAR(128) NOT NULL,
  tile_label VARCHAR(160) NOT NULL,
  sentence TEXT NOT NULL,
  photo_path VARCHAR(255) NOT NULL DEFAULT '',
  created_at BIGINT NOT NULL,
  updated_at BIGINT NOT NULL,
  is_deleted TINYINT(1) NOT NULL DEFAULT 0,
  PRIMARY KEY (device_id, tile_label),
  INDEX idx_favorites_device_time (device_id, is_deleted, updated_at DESC),
  CONSTRAINT fk_favorites_device FOREIGN KEY (device_id)
    REFERENCES user_profiles(device_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS speech_history (
  device_id VARCHAR(128) NOT NULL,
  client_id VARCHAR(128) NOT NULL,
  label VARCHAR(160) NOT NULL DEFAULT '',
  sentence TEXT NOT NULL,
  photo_path VARCHAR(255) NOT NULL DEFAULT '',
  source VARCHAR(48) NOT NULL DEFAULT 'tile',
  spoken_at BIGINT NOT NULL,
  PRIMARY KEY (device_id, client_id),
  INDEX idx_history_device_time (device_id, spoken_at DESC),
  CONSTRAINT fk_history_device FOREIGN KEY (device_id)
    REFERENCES user_profiles(device_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
