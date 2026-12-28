CREATE TABLE learning_exercise_draft (
    id INTEGER PRIMARY KEY,
    source_name TEXT NOT NULL,
    source_title TEXT NOT NULL,
    excerpt TEXT NOT NULL,
    question TEXT NOT NULL DEFAULT '',
    example_answer TEXT NOT NULL DEFAULT '',
    status TEXT NOT NULL DEFAULT 'draft' CHECK (status IN ('draft', 'approved', 'rejected')),
    revision INTEGER NOT NULL DEFAULT 0,
    UNIQUE (source_name, excerpt)
);
