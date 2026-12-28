CREATE TABLE learning_java_activity (
  activity TEXT PRIMARY KEY,
  practice_passed INTEGER NOT NULL DEFAULT 0,
  due TEXT,
  check_passed INTEGER
);
