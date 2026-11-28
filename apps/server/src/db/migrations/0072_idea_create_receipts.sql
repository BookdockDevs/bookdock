CREATE TABLE IF NOT EXISTS idea_create_receipts (
  user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  request_id TEXT NOT NULL,
  book_version_id TEXT NOT NULL REFERENCES book_versions(id) ON DELETE CASCADE,
  payload_hash TEXT NOT NULL,
  idea_id TEXT NOT NULL,
  PRIMARY KEY (user_id, request_id)
);
--> statement-breakpoint
CREATE INDEX IF NOT EXISTS idea_create_receipts_book_idx ON idea_create_receipts(book_version_id);
