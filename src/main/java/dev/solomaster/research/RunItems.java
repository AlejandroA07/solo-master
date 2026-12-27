package dev.solomaster.research;

import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * The {@code run_item} table: the inbox queue and retry list (ADR-0004 item 9). Every query is
 * parameterized. A queued or failed item is picked up again by the next Run now.
 */
class RunItems {

  static final String QUEUED = "queued";
  static final String DONE = "done";
  static final String FAILED = "failed";

  /** One intake item and what happened to it. */
  record RunItem(
      long id,
      String channel,
      String itemKey,
      String title,
      String status,
      int attempts,
      String lastError,
      String briefName,
      Instant updatedAt) {}

  private static final String COLUMNS =
      "id, channel, item_key, title, status, attempts, last_error, brief_name, updated_at";

  private final JdbcClient db;

  RunItems(JdbcClient db) {
    this.db = db;
  }

  /** Adds a new item to the queue; an item already known for its channel is left as it is. */
  void addQueued(String channel, String itemKey, String title, Instant now) {
    insert(channel, itemKey, title, QUEUED, null, now);
  }

  /** Records an item whose brief already exists in the vault, so it is never briefed again. */
  void addDone(String channel, String itemKey, String title, String briefName, Instant now) {
    insert(channel, itemKey, title, DONE, briefName, now);
  }

  // Instant.toString() varies the number of fractional digits. Ignore the UTC suffix when
  // sorting so that an earlier instant sorts first when it is a prefix of a later one.
  /** Queued and failed items, with the longest waiting since the last change first. */
  List<RunItem> pending(int limit, String needsText) {
    return db.sql(
            "SELECT "
                + COLUMNS
                + " FROM run_item WHERE status IN (?, ?) AND channel <> ?"
                + " ORDER BY rtrim(updated_at, 'Z'), id LIMIT ?")
        .params(QUEUED, FAILED, needsText, limit)
        .query(RunItems::map)
        .list();
  }

  /** Most recently changed first. */
  List<RunItem> recent(int limit) {
    return db.sql(
            "SELECT "
                + COLUMNS
                + " FROM run_item ORDER BY rtrim(updated_at, 'Z') DESC, id DESC LIMIT ?")
        .params(limit)
        .query(RunItems::map)
        .list();
  }

  void markDone(long id, String briefName, Instant now) {
    db.sql(
            "UPDATE run_item SET status = ?, attempts = attempts + 1, last_error = NULL,"
                + " brief_name = ?, updated_at = ? WHERE id = ?")
        .params(DONE, briefName, now.toString(), id)
        .update();
  }

  void markFailed(long id, String reason, Instant now) {
    db.sql(
            "UPDATE run_item SET status = ?, attempts = attempts + 1, last_error = ?,"
                + " updated_at = ? WHERE id = ?")
        .params(FAILED, reason, now.toString(), id)
        .update();
  }

  void addFailed(String channel, String key, String title, String error, Instant now) {
    db.sql(
            """
            INSERT INTO run_item
              (channel, item_key, title, status, last_error, attempts, created_at, updated_at)
            VALUES (?, ?, ?, ?, ?, 1, ?, ?)
            ON CONFLICT (channel, item_key) DO UPDATE SET
              status = excluded.status, last_error = excluded.last_error,
              attempts = run_item.attempts + 1, updated_at = excluded.updated_at
            WHERE run_item.brief_name IS NULL
            """)
        .params(channel, key, title, FAILED, error, now.toString(), now.toString())
        .update();
  }

  void markExistingDone(String channel, String key, String name, Instant now) {
    db.sql(
            """
            UPDATE run_item SET status = ?, brief_name = ?, last_error = NULL, updated_at = ?
            WHERE channel = ? AND item_key = ? AND brief_name IS NULL
            """)
        .params(DONE, name, now.toString(), channel, key)
        .update();
  }

  private void insert(
      String channel, String itemKey, String title, String status, String briefName, Instant now) {
    db.sql(
            "INSERT INTO run_item (channel, item_key, title, status, brief_name, created_at,"
                + " updated_at) VALUES (?, ?, ?, ?, ?, ?, ?) ON CONFLICT (channel, item_key) DO"
                + " UPDATE SET status = excluded.status, brief_name = excluded.brief_name,"
                + " last_error = NULL, updated_at = excluded.updated_at"
                + " WHERE excluded.brief_name IS NOT NULL AND run_item.brief_name IS NULL")
        .params(channel, itemKey, title, status, briefName, now.toString(), now.toString())
        .update();
  }

  private static RunItem map(java.sql.ResultSet row, int rowNumber) throws java.sql.SQLException {
    return new RunItem(
        row.getLong("id"),
        row.getString("channel"),
        row.getString("item_key"),
        row.getString("title"),
        row.getString("status"),
        row.getInt("attempts"),
        row.getString("last_error"),
        row.getString("brief_name"),
        Instant.parse(row.getString("updated_at")));
  }
}
