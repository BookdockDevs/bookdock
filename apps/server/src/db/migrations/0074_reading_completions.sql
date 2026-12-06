CREATE TABLE `reading_completions` (
  `id` text PRIMARY KEY NOT NULL,
  `user_id` text NOT NULL REFERENCES `users`(`id`) ON DELETE cascade,
  `book_version_id` text NOT NULL,
  `completed_at` integer NOT NULL,
  `created_at` integer NOT NULL
);
--> statement-breakpoint
CREATE INDEX `reading_completions_user_version_idx` ON `reading_completions` (`user_id`,`book_version_id`,`completed_at`);
--> statement-breakpoint
CREATE INDEX `reading_completions_user_completed_idx` ON `reading_completions` (`user_id`,`completed_at`);
--> statement-breakpoint
INSERT INTO `reading_completions` (`id`, `user_id`, `book_version_id`, `completed_at`, `created_at`)
SELECT 'rcmp_' || `id`, `user_id`, `book_version_id`, coalesce(`ended_at`, `started_at`), coalesce(`ended_at`, `started_at`)
FROM `reading_rounds`
WHERE `status` = 'finished';
--> statement-breakpoint
INSERT INTO `reading_completions` (`id`, `user_id`, `book_version_id`, `completed_at`, `created_at`)
SELECT 'rcmp_bs_' || `bs`.`user_id` || '_' || `bs`.`book_version_id`, `bs`.`user_id`, `bs`.`book_version_id`, coalesce(`bs`.`last_read_at`, `bs`.`updated_at`), `bs`.`updated_at`
FROM `book_states` `bs`
WHERE `bs`.`read_status` = 'finished'
  AND NOT EXISTS (
    SELECT 1 FROM `reading_completions` `rc`
    WHERE `rc`.`user_id` = `bs`.`user_id` AND `rc`.`book_version_id` = `bs`.`book_version_id`
  );
--> statement-breakpoint
DROP TABLE `reading_round_stats`;
--> statement-breakpoint
CREATE TABLE `reading_contributions_bak` (
  `id` text PRIMARY KEY NOT NULL,
  `user_id` text NOT NULL,
  `book_version_id` text NOT NULL,
  `session_id` text,
  `contribution_key` text NOT NULL,
  `date` text NOT NULL,
  `hour` integer,
  `duration_seconds` integer NOT NULL,
  `word_units` integer,
  `coverage` text NOT NULL DEFAULT '[]'
);
--> statement-breakpoint
INSERT INTO `reading_contributions_bak` (`id`, `user_id`, `book_version_id`, `session_id`, `contribution_key`, `date`, `hour`, `duration_seconds`, `word_units`, `coverage`)
SELECT `id`, `user_id`, `book_version_id`, `session_id`, `contribution_key`, `date`, `hour`, `duration_seconds`, `word_units`, `coverage`
FROM `reading_contributions`;
--> statement-breakpoint
DROP TABLE `reading_contributions`;
--> statement-breakpoint
CREATE TABLE `reading_write_receipts_bak` (
  `user_id` text NOT NULL,
  `request_id` text NOT NULL,
  `book_version_id` text NOT NULL,
  `body_hash` text NOT NULL,
  `session_id` text,
  `status` text NOT NULL
);
--> statement-breakpoint
INSERT INTO `reading_write_receipts_bak` (`user_id`, `request_id`, `book_version_id`, `body_hash`, `session_id`, `status`)
SELECT `user_id`, `request_id`, `book_version_id`, `body_hash`, `session_id`, `status`
FROM `reading_write_receipts`;
--> statement-breakpoint
DROP TABLE `reading_write_receipts`;
--> statement-breakpoint
CREATE TABLE `reading_sessions_new` (
  `id` text PRIMARY KEY NOT NULL,
  `user_id` text NOT NULL REFERENCES `users`(`id`) ON DELETE cascade,
  `book_id` text NOT NULL,
  `book_version_id` text,
  `date` text NOT NULL,
  `sort_date` text NOT NULL DEFAULT '',
  `sort_started_at` integer NOT NULL DEFAULT 0,
  `started_at` integer,
  `duration_seconds` integer NOT NULL DEFAULT 0,
  `ended_at` integer,
  `request_id` text,
  `body_hash` text,
  `source` text NOT NULL DEFAULT 'legacy',
  `timezone` text,
  `fragments` text NOT NULL DEFAULT '[]',
  `coverage` text NOT NULL DEFAULT '[]',
  `revision_id` text,
  `word_count` integer,
  `start_cfi` text,
  `end_cfi` text,
  `start_fraction` real,
  `end_fraction` real,
  `start_chapter_index` integer,
  `end_chapter_index` integer
);
--> statement-breakpoint
INSERT INTO `reading_sessions_new` (
  `id`, `user_id`, `book_id`, `book_version_id`, `date`, `sort_date`, `sort_started_at`,
  `started_at`, `duration_seconds`, `ended_at`, `request_id`, `body_hash`, `source`,
  `timezone`, `fragments`, `coverage`, `revision_id`, `word_count`,
  `start_cfi`, `end_cfi`, `start_fraction`, `end_fraction`, `start_chapter_index`, `end_chapter_index`
)
SELECT
  `id`, `user_id`, `book_id`, `book_version_id`, `date`, `sort_date`, `sort_started_at`,
  `started_at`, `duration_seconds`, `ended_at`, `request_id`, `body_hash`, `source`,
  `timezone`, `fragments`, `coverage`, `revision_id`, `word_count`,
  `start_cfi`, `end_cfi`, `start_fraction`, `end_fraction`, `start_chapter_index`, `end_chapter_index`
FROM `reading_sessions`;
--> statement-breakpoint
DROP TABLE `reading_sessions`;
--> statement-breakpoint
ALTER TABLE `reading_sessions_new` RENAME TO `reading_sessions`;
--> statement-breakpoint
CREATE UNIQUE INDEX `reading_sessions_user_request_idx` ON `reading_sessions` (`user_id`,`request_id`);
--> statement-breakpoint
CREATE INDEX `reading_sessions_user_date_idx` ON `reading_sessions` (`user_id`,`date`);
--> statement-breakpoint
CREATE INDEX `reading_sessions_user_book_id_idx` ON `reading_sessions` (`user_id`,`book_id`,`id`);
--> statement-breakpoint
CREATE INDEX `reading_sessions_user_book_sort_idx` ON `reading_sessions` (`user_id`,`book_id`,`sort_date`,`sort_started_at`,`id`);
--> statement-breakpoint
CREATE INDEX `reading_sessions_book_version_idx` ON `reading_sessions` (`book_version_id`);
--> statement-breakpoint
CREATE TABLE `reading_write_receipts` (
  `user_id` text NOT NULL REFERENCES `users`(`id`) ON DELETE cascade,
  `request_id` text NOT NULL,
  `book_version_id` text NOT NULL,
  `body_hash` text NOT NULL,
  `session_id` text REFERENCES `reading_sessions`(`id`) ON DELETE set null,
  `status` text NOT NULL,
  PRIMARY KEY (`user_id`,`request_id`)
);
--> statement-breakpoint
INSERT INTO `reading_write_receipts` (`user_id`, `request_id`, `book_version_id`, `body_hash`, `session_id`, `status`)
SELECT `user_id`, `request_id`, `book_version_id`, `body_hash`, `session_id`, `status`
FROM `reading_write_receipts_bak`;
--> statement-breakpoint
DROP TABLE `reading_write_receipts_bak`;
--> statement-breakpoint
CREATE INDEX `reading_write_receipts_user_version_idx` ON `reading_write_receipts` (`user_id`,`book_version_id`);
--> statement-breakpoint
CREATE TABLE `reading_contributions` (
  `id` text PRIMARY KEY NOT NULL,
  `user_id` text NOT NULL REFERENCES `users`(`id`) ON DELETE cascade,
  `book_version_id` text NOT NULL,
  `session_id` text REFERENCES `reading_sessions`(`id`) ON DELETE cascade,
  `contribution_key` text NOT NULL,
  `date` text NOT NULL,
  `hour` integer,
  `duration_seconds` integer NOT NULL,
  `word_units` integer,
  `coverage` text NOT NULL DEFAULT '[]'
);
--> statement-breakpoint
INSERT INTO `reading_contributions` (`id`, `user_id`, `book_version_id`, `session_id`, `contribution_key`, `date`, `hour`, `duration_seconds`, `word_units`, `coverage`)
SELECT `id`, `user_id`, `book_version_id`, `session_id`, `contribution_key`, `date`, `hour`, `duration_seconds`, `word_units`, `coverage`
FROM `reading_contributions_bak`;
--> statement-breakpoint
DROP TABLE `reading_contributions_bak`;
--> statement-breakpoint
CREATE UNIQUE INDEX `reading_contributions_user_key_idx` ON `reading_contributions` (`user_id`,`contribution_key`);
--> statement-breakpoint
CREATE INDEX `reading_contributions_session_date_idx` ON `reading_contributions` (`user_id`,`book_version_id`,`session_id`,`date`,`hour`);
--> statement-breakpoint
CREATE INDEX `reading_contributions_book_date_idx` ON `reading_contributions` (`user_id`,`book_version_id`,`date`,`hour`);
--> statement-breakpoint
DROP TABLE `reading_rounds`;
