CREATE TABLE learning_lab_attempt (
    id INTEGER PRIMARY KEY,
    checkpoint TEXT NOT NULL CHECK (checkpoint IN ('alert', 'report')),
    version TEXT NOT NULL,
    checked_at TEXT NOT NULL,
    completed INTEGER NOT NULL CHECK (completed IN (0, 1)),
    report TEXT NOT NULL
);

CREATE INDEX learning_lab_attempt_checkpoint ON learning_lab_attempt (checkpoint, id DESC);

INSERT INTO learning_lab_attempt (checkpoint, version, checked_at, completed, report)
SELECT checkpoint, version, checked_at, completed, report
FROM learning_lab_check ORDER BY julianday(checked_at), checkpoint;

CREATE TABLE learning_lab_resume (
    slot INTEGER PRIMARY KEY CHECK (slot = 1),
    checkpoint TEXT NOT NULL CHECK (checkpoint IN ('alert', 'report'))
);

INSERT INTO learning_lab_resume (slot, checkpoint)
SELECT 1, checkpoint FROM learning_lab_attempt ORDER BY id DESC LIMIT 1;

-- Save the historical result and refresh the current checkpoint in the same statement.
CREATE TRIGGER learning_lab_attempt_updates_latest
AFTER INSERT ON learning_lab_attempt
BEGIN
    INSERT INTO learning_lab_check (checkpoint, version, checked_at, completed, report)
    VALUES (NEW.checkpoint, NEW.version, NEW.checked_at, NEW.completed, NEW.report)
    ON CONFLICT (checkpoint) DO UPDATE SET
        version = excluded.version,
        checked_at = excluded.checked_at,
        completed = MAX(learning_lab_check.completed, excluded.completed),
        report = excluded.report;
END;
