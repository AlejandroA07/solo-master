"""Runs the overnight lab against disposable SQLite databases under macOS isolation."""

import ctypes
import errno
import json
import os
import resource
import socket
import sqlite3
import sys
import time
from collections import Counter
from contextlib import closing


MAX_QUERY = 32_768
MAX_HEAP = 16 * 1024 * 1024
MAX_ROWS = 32
ALLOWED_FUNCTIONS = {
    "abs", "avg", "coalesce", "count", "dense_rank", "first_value", "ifnull",
    "iif", "lag", "last_value", "lead", "length", "lower", "ltrim", "max", "min",
    "nth_value", "nullif", "rank", "replace", "round", "row_number", "rtrim",
    "substr", "substring", "sum", "trim", "typeof", "upper",
}
COLUMNS = {
    "alert": ("job_name", "attempt", "status", "error_message"),
    "report": ("job_name", "attempt", "error_message"),
}
SCENARIOS = (
    ("First failure",
     ((1, "sync_catalog", 1, "failed", "01:02", "Source file missing"),),
     ("sync_catalog", 1, "failed", "Source file missing"),
     (("sync_catalog", 1, "Source file missing"),)),
    ("Failed retry",
     ((2, "sync_catalog", 2, "failed", "01:09", "Download timed out"),
      (1, "sync_catalog", 1, "failed", "01:02", "Source file missing"),
      (3, "backup_files", 1, "failed", "01:11", "Storage full")),
     ("sync_catalog", 2, "failed", "Download timed out"),
     (("backup_files", 1, "Storage full"), ("sync_catalog", 2, "Download timed out"))),
    ("Recovered on retry",
     ((3, "refresh_prices", 1, "failed", "01:04", "Rate limit reached"),
      (1, "sync_catalog", 2, "succeeded", "01:12", None),
      (2, "sync_catalog", 1, "failed", "01:02", "Source file missing"),
      (4, "refresh_prices", 2, "failed", "01:09", "Rate limit reached again")),
     ("sync_catalog", 2, "succeeded", None),
     (("refresh_prices", 2, "Rate limit reached again"),)),
    ("All jobs succeeded",
     ((1, "sync_catalog", 1, "succeeded", "01:02", None),
      (2, "export_orders", 1, "succeeded", "01:04", None)),
     ("sync_catalog", 1, "succeeded", None),
     ()),
)


def isolate():
    if sys.platform != "darwin" or not hasattr(sqlite3.Connection, "setlimit"):
        return False
    with closing(sqlite3.connect(":memory:")) as connection:
        limit = connection.execute(f"PRAGMA hard_heap_limit = {MAX_HEAP}").fetchone()
        if not limit or not 0 < limit[0] <= MAX_HEAP:
            return False
    resource.setrlimit(resource.RLIMIT_CPU, (2, 2))
    resource.setrlimit(resource.RLIMIT_FSIZE, (0, 0))
    library = ctypes.CDLL("/usr/lib/libsandbox.dylib")
    library.sandbox_init.argtypes = (
        ctypes.c_char_p, ctypes.c_uint64, ctypes.POINTER(ctypes.c_char_p)
    )
    library.sandbox_init.restype = ctypes.c_int
    library.sandbox_free_error.argtypes = (ctypes.c_char_p,)
    library.sandbox_free_error.restype = None
    error = ctypes.c_char_p()
    result = library.sandbox_init(b"(version 1) (deny default)", 0, ctypes.byref(error))
    if error:
        library.sandbox_free_error(error)
    return result == 0


def authorizer(action, first, second, database, _source):
    if action in (sqlite3.SQLITE_SELECT, sqlite3.SQLITE_RECURSIVE):
        return sqlite3.SQLITE_OK
    if action == sqlite3.SQLITE_READ and database == "main" and first == "job_runs":
        return sqlite3.SQLITE_OK
    if action == sqlite3.SQLITE_FUNCTION and second in ALLOWED_FUNCTIONS:
        return sqlite3.SQLITE_OK
    return sqlite3.SQLITE_DENY


def result(status, message, scenarios=()):
    return {"status": status, "message": message, "scenarios": scenarios}


def query_rows(sql, seed, deadline):
    connection = sqlite3.connect(":memory:")
    try:
        connection.execute("PRAGMA temp_store = MEMORY")
        connection.execute("PRAGMA trusted_schema = OFF")
        connection.execute("""
            CREATE TABLE job_runs (
              run_id INTEGER PRIMARY KEY,
              job_name TEXT NOT NULL,
              attempt INTEGER NOT NULL,
              status TEXT NOT NULL,
              finished_at TEXT NOT NULL,
              error_message TEXT,
              UNIQUE (job_name, attempt)
            )
            """)
        connection.executemany("INSERT INTO job_runs VALUES (?, ?, ?, ?, ?, ?)", seed)
        connection.execute("PRAGMA query_only = ON")
        for limit, value in (
            (sqlite3.SQLITE_LIMIT_LENGTH, 8192), (sqlite3.SQLITE_LIMIT_SQL_LENGTH, MAX_QUERY),
            (sqlite3.SQLITE_LIMIT_COLUMN, 32), (sqlite3.SQLITE_LIMIT_EXPR_DEPTH, 64),
            (sqlite3.SQLITE_LIMIT_COMPOUND_SELECT, 16), (sqlite3.SQLITE_LIMIT_VDBE_OP, 10_000),
            (sqlite3.SQLITE_LIMIT_WORKER_THREADS, 0),
        ):
            connection.setlimit(limit, value)
        connection.set_authorizer(authorizer)
        connection.set_progress_handler(lambda: int(time.monotonic() >= deadline), 500)
        cursor = connection.execute(sql)
        if cursor.description is None:
            raise ValueError("No result")
        return tuple(column[0] for column in cursor.description), cursor.fetchmany(MAX_ROWS + 1)
    finally:
        connection.close()


def row_text(row):
    return " | ".join("NULL" if cell is None else repr(cell)[:120] for cell in row[:4])


def compare(name, checkpoint, columns, rows, expected, seed):
    expected_columns = COLUMNS[checkpoint]
    detail = {
        "name": name,
        "passed": False,
        "expected": [row_text(row) for row in expected],
        "actual": [row_text(row) for row in rows[:8]],
    }
    if tuple(column.lower() for column in columns) != expected_columns:
        message = "Return these columns in order: " + ", ".join(expected_columns) + "."
    elif len(rows) > MAX_ROWS:
        message = "The query returned more than 32 rows. Check which jobs and attempts are included."
    else:
        wanted = Counter(expected)
        actual = Counter(rows)
        if actual == wanted:
            detail["passed"] = True
            message = "The columns and rows match."
        else:
            missing = list((wanted - actual).elements())
            extra = list((actual - wanted).elements())
            recovered = {
                row[1] for row in seed if row[3] == "succeeded"
                and all(other[2] <= row[2] for other in seed if other[1] == row[1])
            }
            if checkpoint == "report" and extra and extra[0][0] in recovered:
                message = f"{extra[0][0]} recovered on its latest attempt. Leave that job out."
            elif any(count > 1 for count in actual.values()):
                message = "The query returned a duplicate row. Return one row for each matching job."
            else:
                pieces = []
                if missing:
                    pieces.append("Missing " + "; ".join(row_text(row) for row in missing[:2]))
                if extra:
                    pieces.append("Unexpected " + "; ".join(row_text(row) for row in extra[:2]))
                message = ". ".join(pieces) + "."
    detail["message"] = message
    return detail


def check(checkpoint, sql):
    if not sql.strip():
        return result("empty", "Save your query in the solution file and check again.")
    deadline = time.monotonic() + 0.75
    scenarios = []
    try:
        for name, seed, alert, report in SCENARIOS:
            columns, rows = query_rows(sql, seed, deadline)
            expected = (alert,) if checkpoint == "alert" else report
            scenarios.append(compare(name, checkpoint, columns, rows, expected, seed))
    except MemoryError:
        return result("limit", "The query used too much memory. Reduce the amount of data it processes.")
    except (sqlite3.Error, ValueError):
        if time.monotonic() >= deadline:
            return result("timeout", "The query took too long. Check joins and recursive expressions.")
        return result("query_error", "Use one read-only query on job_runs. Check the SQL in your editor.")
    passed = sum(scenario["passed"] for scenario in scenarios)
    if passed == len(SCENARIOS):
        return result("passed", "All four scenarios passed.", scenarios)
    return result("incorrect", f"{passed} of four scenarios passed.", scenarios)


def blocked(operation):
    try:
        operation()
    except OSError as error:
        return error.errno in (errno.EPERM, errno.EACCES)
    return False


def probe(path, port):
    def try_read():
        with open(path, "rb"):
            pass

    def try_write():
        with open(path, "ab"):
            pass

    def try_network():
        with socket.socket() as connection:
            connection.connect(("127.0.0.1", port))

    def try_process():
        child = os.fork()
        if child == 0:
            os._exit(0)
        os.waitpid(child, 0)

    return {
        "readDenied": blocked(try_read),
        "writeDenied": blocked(try_write),
        "networkDenied": blocked(try_network),
        "processDenied": blocked(try_process),
    }


def main():
    try:
        isolated = isolate()
    except (OSError, sqlite3.Error, ValueError):
        isolated = False
    if not isolated:
        response = result("unavailable", "The isolated checker is unavailable on this machine.")
    elif len(sys.argv) == 4 and sys.argv[1] == "--probe":
        response = probe(sys.argv[2], int(sys.argv[3]))
    elif len(sys.argv) == 2 and sys.argv[1] in COLUMNS:
        data = sys.stdin.buffer.read(MAX_QUERY + 1)
        if len(data) > MAX_QUERY:
            response = result("limit", "The SQL file exceeds 32 KB.")
        else:
            try:
                response = check(sys.argv[1], data.decode("utf-8"))
            except UnicodeDecodeError:
                response = result("query_error", "Save the SQL file as UTF-8 and retry.")
    else:
        response = result("query_error", "Choose Single alert or Morning report.")
    print(json.dumps(response, ensure_ascii=True))


if __name__ == "__main__":
    main()
