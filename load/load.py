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
DATA = HERE.parent / ".data" / "full"
BASELINE_TABLES = HERE / "baseline.sql"
BASELINE_SWAP = HERE / "baseline_swap.sql"
BASELINE_CHUNK = 50_000

ROOT_ID = 1
VECTOR_RECORD = struct.Struct("<4xQ504x")
VECTOR_OFFSET = 16
VECTOR_BYTES = 384
STATUSES = {b"0": "pending", b"1": "approved", b"2": "rejected"}
PROGRESS_EVERY = 250_000
BATCH_BYTES = 4 * 1024 * 1024

UNLOGGED = "SET sql_log_bin = 0, foreign_key_checks = 0, unique_checks = 0;"
LOGGED = "SET foreign_key_checks = 0, unique_checks = 0;"
DROP_INDEXES = """
ALTER TABLE categories DROP FOREIGN KEY categories_parent,
  DROP KEY categories_parent_name, DROP KEY categories_name, DROP KEY categories_id_path,
  DROP KEY categories_path;
ALTER TABLE links DROP KEY links_text;
"""
DROP_LINK_INDEX = """
ALTER TABLE links DROP FOREIGN KEY links_category, DROP KEY links_category_status;
"""
LINK_INDEX = "link index"
BUILD_INDEXES = {
    "category indexes": """
ALTER TABLE categories ADD KEY categories_parent_name (parent_id, name), ADD KEY categories_name (name),
  ADD KEY categories_id_path (id_path), ADD UNIQUE KEY categories_path (path),
  ADD CONSTRAINT categories_parent FOREIGN KEY (parent_id) REFERENCES categories (id) ON DELETE RESTRICT;
""",
    LINK_INDEX: """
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
INSERTS = {
    "links": (
        "INSERT INTO links (id, category_id, status, url, title, description, embedding) VALUES ",
        ("{}", "{}", "{}", "{}", "{}", "{}", "UNHEX({})"),
    ),
    "categories": (
        "INSERT INTO categories (id, parent_id, name, slug, path, id_path, top, link_count, subtree_count) VALUES ",
        ("{}",) * 9,
    ),
}


class Client:
    def __init__(self, environment, remote=False):
        self.remote = remote
        self.prelude = LOGGED if remote else UNLOGGED
        self.catalog = "information_schema" if remote else "mysql"
        tls = ["--ssl-mode=REQUIRED"] if remote else []

        host = environment.get("MYSQL_HOST", "127.0.0.1")
        network = []
        if sys.platform == "linux":
            network = ["--network", "host"]
        elif host == "127.0.0.1":
            host = "host.docker.internal"

        self.environment = {**environment, "MYSQL_PWD": environment.get("MYSQL_PASSWORD", "root")}
        self.command = [
            "docker", "run", "--rm", "-i", *network, "-e", "MYSQL_PWD", "mysql:8.4",
            "mysql", "--local-infile=1", "--default-character-set=utf8mb4", "--batch", "--skip-column-names", *tls,
            "--host", host,
            "--port", environment.get("MYSQL_PORT", "33306"),
            "--user", environment.get("MYSQL_USER", "root"),
        ]

    def run(self, sql, database="directory"):
        command = [*self.command, "--execute", f"{self.prelude}\n{sql}", database]
        done = subprocess.run(command, env=self.environment, capture_output=True, text=True)
        if done.returncode:
            sys.exit(done.stderr.strip())
        return done.stdout.strip()

    def load(self, sql, rows):
        execute = [] if sql is None else ["--execute", f"{self.prelude}\n{sql}"]
        command = [*self.command, *execute, "directory"]
        process = subprocess.Popen(command, env=self.environment, stdin=subprocess.PIPE, stdout=subprocess.PIPE)
        with contextlib.suppress(BrokenPipeError):
            if sql is None:
                process.stdin.write(f"{self.prelude}\n".encode())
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


def batches(rows, limit=BATCH_BYTES):
    batch, size = [], 0
    for row in rows:
        if batch and size + len(row) > limit:
            yield batch
            batch, size = [], 0
        batch.append(row)
        size += len(row)

    if batch:
        yield batch


def literal(field):
    if field == b"\\N":
        return b"NULL"
    return b"'" + field.replace(b"'", b"\\'") + b"'"


def insert_statement(table, rows):
    head, templates = INSERTS[table]
    values = []
    for row in rows:
        fields = row.rstrip(b"\n").split(b"\t")
        wrapped = (template.encode().replace(b"{}", literal(field)) for template, field in zip(templates, fields))
        values.append(b"(" + b",".join(wrapped) + b")")

    return head.encode() + b",\n".join(values) + b";\nSHOW WARNINGS LIMIT 5;\n"


def send(client, table, sql, rows, infile):
    if not client.remote:
        client.load(sql, rows)
    elif infile:
        for batch in batches(rows):
            client.load(sql, batch)
    else:
        client.load(None, (insert_statement(table, batch) for batch in batches(rows)))


def holds_rows(client):
    tables = client.run(
        "SELECT table_name FROM information_schema.tables WHERE table_schema = 'directory'", database=client.catalog
    ).split()
    return any(
        client.run(f"SELECT EXISTS (SELECT 1 FROM {table})") == "1"
        for table in ("categories", "links")
        if table in tables
    )


def indexes_to_drop(remote):
    return DROP_INDEXES if remote else DROP_INDEXES + DROP_LINK_INDEX


def indexes_to_build(remote):
    return {name: sql for name, sql in BUILD_INDEXES.items() if not (remote and name == LINK_INDEX)}


def recreate_tables(client):
    client.run(SCHEMA.read_text().split(";", 1)[0], database=client.catalog)
    client.run("DROP TABLE IF EXISTS links, categories, links_baseline, categories_baseline, demo_state")
    client.run(SCHEMA.read_text(), database=client.catalog)
    client.run(indexes_to_drop(client.remote))


def copy_statements(table, lowest, highest):
    return [
        f"INSERT INTO {table}_loading SELECT * FROM {table} WHERE id >= {start} AND id < {start + BASELINE_CHUNK};"
        for start in range(lowest, highest + 1, BASELINE_CHUNK)
    ]


def take_baseline(client):
    client.run(BASELINE_TABLES.read_text())
    for table in ("categories", "links"):
        lowest, highest = client.run(f"SELECT COALESCE(MIN(id), 0), COALESCE(MAX(id), 0) FROM {table}").split()
        client.run("\n".join(copy_statements(table, int(lowest), int(highest))))

    client.run(BASELINE_SWAP.read_text())


@contextlib.contextmanager
def local_infile(client):
    if client.remote:
        yield client.run("SELECT @@GLOBAL.local_infile") == "1"
        return

    previous = client.run("SELECT @@GLOBAL.local_infile")
    client.run("SET GLOBAL local_infile = 1")
    try:
        yield True
    finally:
        client.run(f"SET GLOBAL local_infile = {previous}")


def arguments():
    parser = argparse.ArgumentParser()
    parser.add_argument("--sample", type=int, metavar="N", help="load the first N links and every category")
    parser.add_argument("--truncate", action="store_true", help="replace tables that already hold rows")
    parser.add_argument("--remote", action="store_true", help="ordinary user over TLS, binary log on, no global settings")
    parser.add_argument("--baseline", action="store_true", help="keep a copy for the demo reset, always with --remote")
    parser.add_argument("--baseline-only", action="store_true", help="load nothing, copy the tables as they are now")
    return parser.parse_args()


def main():
    options = arguments()
    client = Client(os.environ, options.remote)
    phases = {}
    if options.baseline_only:
        with timed(phases, "take the baseline"):
            take_baseline(client)
        return

    if holds_rows(client) and not options.truncate:
        sys.exit("the tables hold rows; pass --truncate to replace them")

    tally = collections.Counter()
    link_counts = collections.Counter()

    with timed(phases, "read categories and vector index"):
        categories = read_categories(DATA / "categories.tsv", tally)
        source = (DATA / "link_vectors.bin").open("rb")
        vectors = mmap.mmap(source.fileno(), 0, access=mmap.ACCESS_READ)
        offsets = vector_offsets(vectors)

    with timed(phases, "create tables"):
        recreate_tables(client)

    with local_infile(client) as infile:
        with timed(phases, "load links"), (DATA / "links.tsv").open("rb") as links:
            lines = itertools.islice(links, options.sample)
            rows = link_rows(lines, categories, vectors, offsets, link_counts, tally)
            send(client, "links", LOAD_LINKS, rows, infile)

        with timed(phases, "load categories"):
            send(client, "categories", LOAD_CATEGORIES, category_rows(categories, link_counts), infile)

    for name, sql in indexes_to_build(client.remote).items():
        with timed(phases, name):
            client.run(sql)

    if options.baseline or options.remote:
        with timed(phases, "take the baseline"):
            take_baseline(client)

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

    print(f"total: {sum(phases.values()):.1f} s")


if __name__ == "__main__":
    main()
