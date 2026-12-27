#!/usr/bin/env python3
"""Verify the production worker and macOS boundary using fictional data and a temporary file."""

import json
import socket
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path


WORKER = Path(__file__).resolve().parents[1] / "src/main/resources/learning/overnight-check.py"
ALERT = """SELECT job_name, attempt, status, error_message FROM job_runs
           WHERE job_name = 'sync_catalog' ORDER BY attempt DESC LIMIT 1"""
REPORT = """SELECT job_name, attempt, error_message FROM job_runs AS candidate
            WHERE status = 'failed' AND attempt = (
              SELECT max(attempt) FROM job_runs WHERE job_name = candidate.job_name)
            ORDER BY job_name DESC"""
EARLY_FILTER = """WITH ranked AS (
  SELECT *, ROW_NUMBER() OVER (PARTITION BY job_name ORDER BY attempt DESC) AS position
  FROM job_runs WHERE status = 'failed'
)
SELECT job_name, attempt, error_message FROM ranked WHERE position = 1"""


def run_worker(*args, sql=""):
    completed = subprocess.run(
        [sys.executable, "-I", "-S", "-B", str(WORKER), *args],
        input=sql, capture_output=True, text=True, timeout=5, env={}, check=True,
    )
    return json.loads(completed.stdout)


@unittest.skipUnless(sys.platform == "darwin", "native checker is available on macOS only")
class WorkerTests(unittest.TestCase):
    def test_denies_files_network_and_processes(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "outside.txt"
            path.write_text("fictional marker")
            with socket.socket() as listener:
                listener.bind(("127.0.0.1", 0))
                listener.listen()
                response = run_worker("--probe", str(path), str(listener.getsockname()[1]))
            self.assertEqual(response, dict(readDenied=True, writeDenied=True,
                                            networkDenied=True, processDenied=True))
            self.assertEqual(path.read_text(), "fictional marker")

    def test_reference_queries_pass_all_four_scenarios(self):
        for checkpoint, sql in (("alert", ALERT), ("report", REPORT)):
            with self.subTest(checkpoint=checkpoint):
                response = run_worker(checkpoint, sql=sql)
                self.assertEqual(response["status"], "passed", response)
                self.assertEqual(len(response["scenarios"]), 4)

    def test_recovered_job_null_and_duplicate_feedback(self):
        response = run_worker("report", sql=EARLY_FILTER)
        self.assertEqual(response["status"], "incorrect")
        self.assertIn("sync_catalog recovered", response["scenarios"][2]["message"])
        null_as_empty = ALERT.replace("status, error_message", "status, coalesce(error_message, '') AS error_message")
        response = run_worker("alert", sql=null_as_empty)
        self.assertIn("NULL", response["scenarios"][2]["message"])
        duplicate = f"WITH rows AS ({REPORT}) SELECT * FROM rows UNION ALL SELECT * FROM rows"
        response = run_worker("report", sql=duplicate)
        self.assertIn("duplicate", response["scenarios"][0]["message"])

    def test_rejects_writes_multiple_statements_and_schema_access(self):
        for sql in ("CREATE TABLE extra (id)", ALERT + "; SELECT 2", "SELECT name FROM sqlite_schema"):
            with self.subTest(sql=sql):
                response = run_worker("alert", sql=sql)
                self.assertEqual(response["status"], "query_error")
                self.assertEqual(response["scenarios"], [])

    def test_times_out_an_expensive_query(self):
        sql = """WITH RECURSIVE count_rows(n) AS (
            SELECT 1 UNION ALL SELECT n + 1 FROM count_rows WHERE n < 100000000
          ) SELECT max(n) FROM count_rows"""
        self.assertEqual(run_worker("alert", sql=sql)["status"], "timeout")


if __name__ == "__main__":
    unittest.main()
