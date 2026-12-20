-- Learning owns these tables. Day 0 is the warm-up.
CREATE TABLE learning_attempt (
  id INTEGER PRIMARY KEY,
  lesson INTEGER NOT NULL,
  stage TEXT NOT NULL,
  day TEXT NOT NULL,
  answer TEXT NOT NULL,
  correct INTEGER NOT NULL,
  helped INTEGER NOT NULL,
  seconds INTEGER NOT NULL DEFAULT 0,
  mistakes INTEGER NOT NULL DEFAULT 0,
  UNIQUE (lesson, stage, answer)
);

CREATE TABLE learning_word (
  id TEXT PRIMARY KEY,
  term TEXT NOT NULL,
  example TEXT NOT NULL,
  approved INTEGER NOT NULL
);
