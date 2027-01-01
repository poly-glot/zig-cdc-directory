import http.server
import os
import pathlib
import subprocess
import tempfile
import threading
import unittest

import test_create_indices

SCRIPT = pathlib.Path(__file__).resolve().parent / "start-over.sh"
REQUESTED = "2027-01-01T20:00:00Z"
POSITION = ("gtid_executed", "gtid_executed.snapshot", "schema_history")


class StartOverTest(unittest.TestCase):
    def setUp(self):
        self.server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), test_create_indices.Elasticsearch)
        self.server.present = {"/categories", "/links"}
        self.server.created = {}
        self.server.deleted = []
        self.server.delete_status = 200
        self.server.keys = set()
        self.server.put_status = 200
        threading.Thread(target=self.server.serve_forever, daemon=True).start()
        self.addCleanup(self.server.server_close)
        self.addCleanup(self.server.shutdown)

        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.state = pathlib.Path(directory.name) / "state"
        self.record = pathlib.Path(directory.name) / "record"
        self.state.mkdir()
        for name in POSITION:
            (self.state / name).write_text("saved")

    def start(self, requested):
        environment = {
            **os.environ,
            "ELASTICSEARCH_API_KEY": test_create_indices.KEY,
            "ELASTICSEARCH_URL": f"http://127.0.0.1:{self.server.server_port}",
            "REBUILD_RECORD": str(self.record),
            "STATE_DIR": str(self.state),
        }
        if requested is not None:
            environment["REBUILD"] = requested

        return subprocess.run([SCRIPT], capture_output=True, env=environment, text=True, timeout=60)

    def assert_kept(self):
        self.assertTrue(all((self.state / name).exists() for name in POSITION))
        self.assertEqual(self.server.deleted, [])

    def test_a_new_rebuild_forgets_the_position_and_replaces_the_indices(self):
        result = self.start(REQUESTED)

        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual([path.name for path in self.state.iterdir()], ["rebuild"])
        self.assertEqual(sorted(self.server.created), ["/categories", "/links"])
        self.assertEqual(self.record.read_text(), REQUESTED)

    def test_an_ordinary_restart_keeps_the_position(self):
        (self.state / "rebuild").write_text(REQUESTED)

        self.assertEqual(self.start(REQUESTED).returncode, 0)

        self.assert_kept()
        self.assertEqual(self.record.read_text(), REQUESTED)

    def test_a_connector_that_was_never_asked_to_rebuild_keeps_the_position(self):
        self.assertEqual(self.start(None).returncode, 0)

        self.assert_kept()
        self.assertEqual(self.record.read_text(), "")

    def test_a_request_that_was_lost_does_not_start_a_rebuild(self):
        (self.state / "rebuild").write_text(REQUESTED)

        self.assertEqual(self.start("").returncode, 0)

        self.assert_kept()

    def test_a_rebuild_that_broke_off_is_not_recorded_and_starts_again(self):
        self.server.put_status = 403
        self.assertNotEqual(self.start(REQUESTED).returncode, 0)
        self.assertFalse((self.state / "rebuild").exists())
        self.assertFalse(self.record.exists())

        self.server.put_status = 200
        self.assertEqual(self.start(REQUESTED).returncode, 0)
        self.assertEqual(self.record.read_text(), REQUESTED)


if __name__ == "__main__":
    unittest.main()
