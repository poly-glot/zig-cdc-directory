import http.server
import json
import os
import pathlib
import subprocess
import threading
import unittest

SCRIPT = pathlib.Path(__file__).resolve().parent / "create-indices.sh"
KEY = "secret-key"


class Elasticsearch(http.server.BaseHTTPRequestHandler):
    def do_HEAD(self):
        self.answer(200 if self.path in self.server.present else 404, b"")

    def do_DELETE(self):
        self.server.deleted.append(self.path)
        self.server.present.discard(self.path.partition("?")[0])
        self.answer(self.server.delete_status, b'{"error":"refused here"}')

    def do_PUT(self):
        body = self.rfile.read(int(self.headers["Content-Length"]))
        self.server.created[self.path] = json.loads(body)
        self.answer(self.server.put_status, b'{"error":"refused here"}')

    def answer(self, status, body):
        self.server.keys.add(self.headers["Authorization"])
        self.send_response(status)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *arguments):
        pass


class CreateIndicesTest(unittest.TestCase):
    def setUp(self):
        self.server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Elasticsearch)
        self.server.present = set()
        self.server.created = {}
        self.server.deleted = []
        self.server.delete_status = 200
        self.server.keys = set()
        self.server.put_status = 200
        threading.Thread(target=self.server.serve_forever, daemon=True).start()
        self.addCleanup(self.server.server_close)
        self.addCleanup(self.server.shutdown)

    def run_script(self, *arguments, **changes):
        url = f"http://127.0.0.1:{self.server.server_port}"
        environment = {**os.environ, "ELASTICSEARCH_URL": url, "ELASTICSEARCH_API_KEY": KEY, **changes}

        return subprocess.run([SCRIPT, *arguments], capture_output=True, env=environment, text=True, timeout=60)

    def test_missing_indices_are_created_with_normal_refresh_and_the_key(self):
        result = self.run_script()

        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(sorted(self.server.created), ["/categories", "/links"])
        self.assertNotIn("refresh_interval", json.dumps(self.server.created))
        self.assertIn("mappings", self.server.created["/links"])
        self.assertEqual(self.server.keys, {f"ApiKey {KEY}"})

    def test_an_index_that_is_there_is_left_alone(self):
        self.server.present = {"/categories"}

        result = self.run_script()

        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(list(self.server.created), ["/links"])

    def test_a_refusal_fails_with_the_answer_and_without_the_key(self):
        self.server.put_status = 403

        result = self.run_script()

        self.assertEqual(result.returncode, 1)
        self.assertIn("refused here", result.stderr)
        self.assertNotIn(KEY, result.stdout + result.stderr)

    def test_replacing_deletes_an_index_that_is_there_and_creates_it_again(self):
        self.server.present = {"/categories", "/links"}

        result = self.run_script("--replace")

        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(self.server.deleted, ["/categories?ignore_unavailable=true", "/links?ignore_unavailable=true"])
        self.assertEqual(sorted(self.server.created), ["/categories", "/links"])

    def test_nothing_is_deleted_without_being_asked_to(self):
        self.run_script()

        self.assertEqual(self.server.deleted, [])

    def test_a_refused_deletion_fails_and_creates_nothing(self):
        self.server.delete_status = 403

        result = self.run_script("--replace")

        self.assertEqual(result.returncode, 1)
        self.assertIn("refused here", result.stderr)
        self.assertEqual(self.server.created, {})

    def test_a_server_that_is_not_there_fails(self):
        result = self.run_script(ELASTICSEARCH_URL="http://127.0.0.1:1")

        self.assertNotEqual(result.returncode, 0)
        self.assertNotIn(KEY, result.stdout + result.stderr)

    def test_the_key_has_to_be_given(self):
        result = self.run_script(ELASTICSEARCH_API_KEY="")

        self.assertNotEqual(result.returncode, 0)
        self.assertEqual(self.server.created, {})


if __name__ == "__main__":
    unittest.main()
