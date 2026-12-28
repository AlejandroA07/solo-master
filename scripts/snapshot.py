"""Copy a trusted local Solo Master database to a new private file. Never replace a file."""
import argparse
import os
import sqlite3
from contextlib import closing
from pathlib import Path


def snapshot(source: Path, target: Path) -> None:
    if source.is_symlink() or not source.is_file() or target.suffix != ".db":
        raise ValueError("Choose an existing database and a new .db file.")
    with closing(sqlite3.connect(source.resolve().as_uri() + "?mode=ro", uri=True)) as src:
        src.execute("PRAGMA trusted_schema = OFF")
        if not src.execute(
            "SELECT 1 FROM sqlite_schema WHERE name = ? AND type = 'table'", ("run_item",)
        ).fetchone():
            raise ValueError("This file is not a Solo Master database.")
        if src.execute("PRAGMA quick_check").fetchone() != ("ok",):
            raise ValueError("The source failed SQLite's integrity check.")
        target.parent.mkdir(parents=True, exist_ok=True, mode=0o700)
        os.close(os.open(target, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600))
        with closing(sqlite3.connect(target)) as dst:
            src.backup(dst)
            if dst.execute("PRAGMA integrity_check").fetchone() != ("ok",):
                raise ValueError("The copy failed SQLite's integrity check.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("destination", type=Path)
    args = parser.parse_args()
    try:
        snapshot(args.source, args.destination)
    except FileExistsError:
        parser.error("Destination already exists. Choose a new filename.")
    except (OSError, sqlite3.Error, ValueError):
        parser.error("Copy failed. Check the source and destination. Do not use any partial copy.")
    print("New snapshot verified.")
