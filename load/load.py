import argparse
import collections
import contextlib
import itertools
import mmap
import os
import pathlib
import struct
import subprocess
import sys
import time

HERE = pathlib.Path(__file__).resolve().parent
SCHEMA = HERE.parent / "mysql" / "schema.sql"
DATA = pathlib.Path(os.environ.get("DATA_DIR", HERE.parent / ".data" / "full"))

ROOT_ID = 1
VECTOR_RECORD = struct.Struct("<4xQ504x")
VECTOR_OFFSET = 16
VECTOR_BYTES = 384
STATUSES = {b"0": "pending", b"1": "approved", b"2": "rejected"}
PROGRESS_EVERY = 250_000

UNLOGGED = "SET sql_log_bin = 0, foreign_key_checks = 0, unique_checks = 0;"
DROP_INDEXES = """
ALTER TABLE categories DROP FOREIGN KEY categories_parent,
  DROP KEY categories_parent_name, DROP KEY categories_name, DROP KEY categories_id_path,
  DROP KEY categories_path;
ALTER TABLE links DROP FOREIGN KEY links_category,
  DROP KEY links_category_status, DROP KEY links_text;
"""
BUILD_INDEXES = {
    "category indexes": """
ALTER TABLE categories ADD KEY categories_parent_name (parent_id, name), ADD KEY categories_name (name),
  ADD KEY categories_id_path (id_path), ADD UNIQUE KEY categories_path (path),
  ADD CONSTRAINT categories_parent FOREIGN KEY (parent_id) REFERENCES categories (id) ON DELETE RESTRICT;
""",
    "link index": """
ALTER TABLE links ADD KEY links_category_status (category_id, status, id),
  ADD CONSTRAINT links_category FOREIGN KEY (category_id) REFERENCES categories (id) ON DELETE CASCADE;
""",
    "full-text index": "ALTER TABLE links ADD FULLTEXT KEY links_text (title, description);",
    "statistics": "ANALYZE TABLE categories, links;",
}
LOAD_LINKS = """
LOAD DATA LOCAL INFILE '/dev/stdin' INTO TABLE links CHARACTER SET utf8mb4
(id, category_id, status, url, title, description, @embedding)
SET embedding = UNHEX(@embedding);
SHOW WARNINGS LIMIT 5;
"""
LOAD_CATEGORIES = """
LOAD DATA LOCAL INFILE '/dev/stdin' INTO TABLE categories CHARACTER SET utf8mb4
(id, parent_id, name, slug, path, id_path, top, link_count, subtree_count);
SHOW WARNINGS LIMIT 5;
"""


class Client:
    def __init__(self, environment):
        host = environment.get("MYSQL_HOST", "127.0.0.1")
        network = []
        if sys.platform == "linux":
            network = ["--network", "host"]
        elif host == "127.0.0.1":
            host = "host.docker.internal"

        self.environment = {**environment, "MYSQL_PWD": environment.get("MYSQL_PASSWORD", "root")}
        self.command = [
            "docker", "run", "--rm", "-i", *network, "-e", "MYSQL_PWD", "mysql:8.4",
            "mysql", "--local-infile=1", "--default-character-set=utf8mb4", "--batch", "--skip-column-names",
            "--host", host,
            "--port", environment.get("MYSQL_PORT", "33306"),
            "--user", environment.get("MYSQL_USER", "root"),
        ]

    def run(self, sql, database="directory"):
        command = [*self.command, "--execute", f"{UNLOGGED}\n{sql}", database]
        done = subprocess.run(command, env=self.environment, capture_output=True, text=True)
        if done.returncode:
            sys.exit(done.stderr.strip())
        return done.stdout.strip()

    def load(self, sql, rows):
        command = [*self.command, "--execute", f"{UNLOGGED}\n{sql}", "directory"]
        process = subprocess.Popen(command, env=self.environment, stdin=subprocess.PIPE, stdout=subprocess.PIPE)
        with contextlib.suppress(BrokenPipeError):
            for row in rows:
                process.stdin.write(row)

        warnings, _ = process.communicate()
        if process.returncode:
            sys.exit("load failed")
        if warnings.strip():
            sys.exit(f"load produced warnings:\n{warnings.decode()}")


@contextlib.contextmanager
def timed(phases, name):
    print(f"{name}...", flush=True)
    started = time.monotonic()
    yield
    phases[name] = time.monotonic() - started
    print(f"{name}: {phases[name]:.1f} s", flush=True)


def clean(value, tally):
    try:
        value.decode()
        return value
    except UnicodeDecodeError as error:
        if error.reason == "unexpected end of data":
            tally["values with a broken trailing sequence trimmed"] += 1
            return value[: error.start]
        tally["values with invalid bytes replaced"] += 1
        return value.decode(errors="replace").encode()


def escape(value):
    return value.replace(b"\\", b"\\\\").replace(b"\0", b"\\0")


def read_categories(path, tally):
    categories = {}
    with path.open("rb") as source:
        for line in source:
            identifier, parent, slug, name = line.rstrip(b"\n").split(b"\t")[:4]
            if int(identifier) == ROOT_ID:
                continue
            categories[int(identifier)] = (int(parent), clean(name, tally).decode(), clean(slug, tally).decode())
    return categories


def lineage(categories):
    known = {ROOT_ID: ()}
    for identifier in categories:
        pending = []
        current = identifier
        while current not in known:
            pending.append(current)
            current = categories[current][0]
            if current != ROOT_ID and current not in categories:
                sys.exit(f"category {pending[-1]} has no parent {current}")
            if len(pending) > 64:
                sys.exit(f"category {identifier} is in a parent cycle")

        for child in reversed(pending):
            known[child] = (*known[categories[child][0]], child)

    del known[ROOT_ID]
    return known


def subtree_counts(lineages, link_counts):
    totals = collections.Counter()
    for identifier, count in link_counts.items():
        for ancestor in lineages[identifier]:
            totals[ancestor] += count
    return totals


def category_rows(categories, link_counts):
    lineages = lineage(categories)
    totals = subtree_counts(lineages, link_counts)
    for identifier in sorted(categories):
        parent, name, slug = categories[identifier]
        ids = lineages[identifier]
        names = [categories[step][1] for step in ids]
        fields = (
            str(identifier),
            "\\N" if parent == ROOT_ID else str(parent),
            escape(name.encode()).decode(),
            escape(slug.encode()).decode(),
            escape(" › ".join(names).encode()).decode(),
            f"/{'/'.join(map(str, ids))}/",
            escape(names[0].encode()).decode(),
            str(link_counts[identifier]),
            str(totals[identifier]),
        )
        yield "\t".join(fields).encode() + b"\n"


def link_rows(lines, categories, vectors, offsets, link_counts, tally):
    for line in lines:
        identifier, category, status, *texts = line.rstrip(b"\n").split(b"\t")
        category_id = int(category)
        if category_id not in categories:
            tally["links skipped, category missing"] += 1
            continue

        url, title, description = (escape(clean(text, tally)) for text in texts)
        offset = offsets.get(int(identifier))
        embedding = b"\\N"
        if offset is None:
            tally["links without a vector"] += 1
        else:
            start = offset + VECTOR_OFFSET
            embedding = vectors[start : start + VECTOR_BYTES].hex().encode()

        if STATUSES[status] == "approved":
            link_counts[category_id] += 1

        tally["links"] += 1
        if tally["links"] % PROGRESS_EVERY == 0:
            print(f"  {tally['links']:,} links sent", flush=True)

        yield b"\t".join((identifier, category, STATUSES[status].encode(), url, title, description, embedding)) + b"\n"


def vector_offsets(vectors):
    ids = (identifier for (identifier,) in VECTOR_RECORD.iter_unpack(vectors))
    return dict(zip(ids, range(0, len(vectors), VECTOR_RECORD.size)))


def holds_rows(client):
    tables = client.run(
        "SELECT table_name FROM information_schema.tables WHERE table_schema = 'directory'", database="mysql"
    ).split()
    return any(
        client.run(f"SELECT EXISTS (SELECT 1 FROM {table})") == "1"
        for table in ("categories", "links")
        if table in tables
    )


def recreate_tables(client):
    client.run(SCHEMA.read_text().split(";", 1)[0], database="mysql")
    client.run("DROP TABLE IF EXISTS links, categories")
    client.run(SCHEMA.read_text(), database="mysql")
    client.run(DROP_INDEXES)


@contextlib.contextmanager
def local_infile(client):
    previous = client.run("SELECT @@GLOBAL.local_infile")
    client.run("SET GLOBAL local_infile = 1")
    try:
        yield
    finally:
        client.run(f"SET GLOBAL local_infile = {previous}")


def arguments():
    parser = argparse.ArgumentParser(prog="load.sh")
    parser.add_argument("--sample", type=int, metavar="N", help="load the first N links and every category")
    parser.add_argument("--truncate", action="store_true", help="replace tables that already hold rows")
    return parser.parse_args()


def main():
    options = arguments()
    client = Client(os.environ)
    if holds_rows(client) and not options.truncate:
        sys.exit("the tables hold rows; pass --truncate to replace them")

    phases = {}
    tally = collections.Counter()
    link_counts = collections.Counter()

    with timed(phases, "read categories and vector index"):
        categories = read_categories(DATA / "categories.tsv", tally)
        source = (DATA / "link_vectors.bin").open("rb")
        vectors = mmap.mmap(source.fileno(), 0, access=mmap.ACCESS_READ)
        offsets = vector_offsets(vectors)

    with timed(phases, "create tables"):
        recreate_tables(client)

    with local_infile(client):
        with timed(phases, "load links"), (DATA / "links.tsv").open("rb") as links:
            lines = itertools.islice(links, options.sample)
            client.load(LOAD_LINKS, link_rows(lines, categories, vectors, offsets, link_counts, tally))

        with timed(phases, "load categories"):
            client.load(LOAD_CATEGORIES, category_rows(categories, link_counts))

    for name, sql in BUILD_INDEXES.items():
        with timed(phases, name):
            client.run(sql)

    summary(client, phases, tally)


def summary(client, phases, tally):
    print("\nrows")
    for table in ("categories", "links"):
        print(f"  {table}: {int(client.run(f'SELECT COUNT(*) FROM {table}')):,}")

    print("source")
    for name in (
        "links without a vector",
        "links skipped, category missing",
        "values with a broken trailing sequence trimmed",
        "values with invalid bytes replaced",
    ):
        print(f"  {name}: {tally[name]:,}")

    print("seconds")
    for name, seconds in phases.items():
        print(f"  {name}: {seconds:.1f}")
    print(f"  total: {sum(phases.values()):.1f}")


if __name__ == "__main__":
    main()
