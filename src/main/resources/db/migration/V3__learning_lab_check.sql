CREATE TABLE learning_lab_check (
    checkpoint TEXT PRIMARY KEY CHECK (checkpoint IN ('alert', 'report')),
    version TEXT NOT NULL,
    checked_at TEXT NOT NULL,
    completed INTEGER NOT NULL CHECK (completed IN (0, 1)),
    report TEXT NOT NULL
);
