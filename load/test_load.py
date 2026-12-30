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


if __name__ == "__main__":
    unittest.main()
