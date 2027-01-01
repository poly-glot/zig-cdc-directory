import collections
import unittest

import load


class LoadTest(unittest.TestCase):
    def test_broken_trailing_sequence_is_trimmed_and_counted(self):
        tally = collections.Counter()

        self.assertEqual(load.clean(b"caf\xc3", tally), b"caf")
        self.assertEqual(tally["values with a broken trailing sequence trimmed"], 1)

    def test_backslash_is_escaped(self):
        self.assertEqual(load.escape(b"a\\b"), b"a\\\\b")

    def test_root_is_dropped_and_counts_roll_up(self):
        categories = {3: (1, "Arts", "arts"), 4: (3, "Music", "music")}

        rows = list(load.category_rows(categories, collections.Counter({3: 1, 4: 2})))

        self.assertEqual(rows, [
            "3\t\\N\tArts\tarts\tArts\t/3/\tArts\t1\t3\n".encode(),
            "4\t3\tMusic\tmusic\tArts › Music\t/3/4/\tArts\t2\t2\n".encode(),
        ])

    def test_remote_session_requires_tls_and_keeps_the_binary_log(self):
        remote = load.Client({}, remote=True)

        self.assertIn("--ssl-mode=REQUIRED", remote.command)
        self.assertNotIn("sql_log_bin", remote.prelude)

    def test_local_session_is_unchanged(self):
        local = load.Client({})

        self.assertNotIn("--ssl-mode=REQUIRED", local.command)
        self.assertEqual(local.prelude, load.UNLOGGED)

    def test_remote_load_never_drops_the_key_the_connector_needs(self):
        self.assertNotIn("links_category", load.indexes_to_drop(remote=True))
        self.assertNotIn(load.LINK_INDEX, load.indexes_to_build(remote=True))

    def test_local_load_drops_the_key_and_builds_it_again(self):
        self.assertIn("DROP FOREIGN KEY links_category", load.indexes_to_drop(remote=False))
        self.assertIn("ADD CONSTRAINT links_category", load.indexes_to_build(remote=False)[load.LINK_INDEX])

    def test_batches_respect_the_byte_limit_and_keep_every_row(self):
        self.assertEqual(list(load.batches([b"aa", b"bb", b"cccccc", b"d"], 4)), [[b"aa", b"bb"], [b"cccccc"], [b"d"]])

    def test_insert_statement_quotes_nulls_and_decodes_the_vector(self):
        statement = load.insert_statement("links", [b"1\t2\tapproved\tu\ta'b\\\\\td\t\\N\n"])

        self.assertIn(b"('1','2','approved','u','a\\'b\\\\','d',UNHEX(NULL))", statement)

    def test_baseline_copies_every_id_in_bounded_chunks(self):
        statements = load.copy_statements("links", 1, load.BASELINE_CHUNK + 1)

        self.assertEqual(len(statements), 2)
        self.assertIn(f"id >= 1 AND id < {load.BASELINE_CHUNK + 1};", statements[0])
        self.assertIn(f"id >= {load.BASELINE_CHUNK + 1} AND", statements[1])


if __name__ == "__main__":
    unittest.main()
