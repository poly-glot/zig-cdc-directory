# The directory: a demo of zig-cdc

A web directory of about 3 million links in about 630,000 categories. It reads from MySQL or
from Elasticsearch (the switch in the top bar) and writes only to MySQL. It contains no code
that indexes a document. zig-cdc alone keeps Elasticsearch in step, and every change made in the
admin shows what that took.

```mermaid
%%{init: {"theme": "base", "themeVariables": {"edgeLabelBackground": "#ffffff", "lineColor": "#000000", "primaryBorderColor": "#000000", "primaryColor": "#ffffff", "primaryTextColor": "#000000"}}}%%
flowchart LR
    admin["The directory:<br>MySQL pages and admin"] <-- "reads and writes" --> mysql["MySQL"]
    mysql -- "row changes" --> cdc["zig-cdc"]
    cdc -- "documents" --> search["Elasticsearch"]
    search -- "reads" --> pages["The directory:<br>Elasticsearch pages"]
```

## Requirements

- Docker with Compose. The stack was measured with 10 CPUs and 15.6 GB given to Docker. Elasticsearch
  has a 2 GB heap and MySQL a 2 GB buffer pool.
- The zig-cdc source, see below.
- The embedding model in `models/bge-small-en-v1.5/`. `./fetch-model.sh` downloads it (33 MB) and checks
  it against its SHA-256.
- The data in `.data/full/`: `categories.tsv`, `links.tsv` and `link_vectors.bin`. It is 2.3 GB and is not in
  this repository.
- Python 3 for the loader.
- Java 25 and Node 22.8 or later only to work outside the containers. `sdk env` picks the Java version from `.sdkmanrc`.

### The connector

The `cdc` container is built from the zig-cdc source, which is a separate repository. `ZIG_CDC_SOURCE` is
the path to it, relative to this folder or absolute. The default is `../mysql-listener`.

```sh
ZIG_CDC_SOURCE=/path/to/zig-cdc ./run.sh
```

That source must include the Elasticsearch sink (`CDC_SINK=elasticsearch`). A version without it cannot
fill the search index.

## Run it

```sh
./fetch-model.sh           # once
./run.sh                   # then open http://127.0.0.1:8300
./run.sh up --sample 20000 # when the tables are empty, load only the first 20,000 links
./run.sh down              # stop the containers, keep the data
./run.sh reset             # stop the containers and delete the volumes
./run.sh test              # bring the stack up and run the stack test against it
```

On empty tables `run.sh` stops the connector and the application, deletes the two indices and the
connector's saved state, runs `load/load.py` (options after `up` are passed to it), and then
starts the connector. The loader writes with the binary log off, so it needs the MySQL root user,
and the connector copies the rows with its snapshot, not from the binlog. For a managed server
where it is an ordinary user, pass `--remote`: it uses TLS, leaves the binary log on and changes
no global setting. It also keeps the foreign key `links_category` while it loads, because the connector
stops when it starts and that key is missing. The full
load took 321 s and the snapshot about 170 s (see Measured at full size).

`links` refuses a vector that is not 384 bytes long (`CHECK`), because such a row would stop the
connector for good: it stays in the binlog and every restart meets it again.

| Port | What |
|---|---|
| 8300 | the application, its admin, and the connector's OTLP receiver |
| 19200 | Elasticsearch 9.5.9, security off |
| 33306 | MySQL 8.4, database `directory`, user `demo` / `demo-pass` |

All three listen on 127.0.0.1 only. Elasticsearch security is off, so nothing stops the
application's connection from writing: that it never indexes a document is a property of its
code, not of its rights. The admin has no login. Do not expose this stack.

| Container | What |
|---|---|
| `mysql` | the source of truth, row binlog and GTIDs |
| `elasticsearch` | indices `links` (4 shards) and `categories`, mappings in `elasticsearch/` |
| `cdc` | the connector, built from the `Dockerfile` in `ZIG_CDC_SOURCE`, `mem_limit: 64m`, read-only filesystem |
| `app` | Spring Boot 4 on Java 25, project in `app` |
| `docker-proxy` | HAProxy in front of the Docker socket, see below |

The admin fills the window: the tree and the desk scroll on their own, and the outcome of a change
opens above the strip, at most half the window high (two fifths on a phone, where it takes the place
of the tree). The desk has a tab for a category's links and a tab for the category.

## What a category lists

Every link in the category and everything under it, 25 to a page, in the admin and on the public
page. The category's own links come first, then the rest by category path and, inside one category,
by id. On the public page, links filed in the same category stand together under one heading with the
path to it, which can be clicked; the heading is repeated at the top of a page when a group carries
over, and it stays in view while its links scroll past. The category's own links have no heading. The
admin has one flat list in the same order, because its tree already leads to every category. The admin
lists links of every status, the public page approved ones. On the public page each link is a card, three to a row
(two below 1240px, one below 560px), with its address at the foot. Search results are the same cards,
as many to a row as keep each at least 280px wide, and each says where its link is filed.

Both stores give the same links in the same order on every page. Elasticsearch filters and sorts on
`category.path.keyword`, which each link document already carries. In MySQL `categories.path` is
unique and compared byte by byte, as Elasticsearch compares keywords, so its index gives the
categories in that order without sorting them. The path has to be unique, because Elasticsearch
could not tell two categories on one path apart: giving a category a name that a sibling has is refused.

The subcategories stand above the list as an index in alphabetical order down four columns (three,
two or one on narrower screens), each with its number of links. All of them show up to 40. Past 40,
the 40 largest show, and "Show all 87 subcategories" opens the rest. Below 860px the six largest
show first. On the admin desk the index has the Category tab to itself, so up to 40 show at every
width, in as many columns as the desk has room for. The control is a `<details>` element and works without JavaScript.

A list ends at 10,000 links (page 400) on both stores, and the page says so. That is how far
Elasticsearch pages without a cursor.

An address that starts with `http://`, `https://`, `ftp://` or `gopher://`, in any case, is linked as it
is stored. Every other address gets `https://` in front of it, so a stored `javascript:` or `data:`
address cannot run. The loaded data has 200 `ftp` and 15 `gopher` links. Its 19 `sherlock://`
links get the prefix like any other unknown scheme, so they lead nowhere.

When a store cannot answer, the page says which one failed and keeps the switch in the top bar. The
application does not turn to the other store by itself, because a page from MySQL would then pass for one
from Elasticsearch. An address with nothing behind it gives a "Page not found" page with the same bar.

## The figures, and how each is measured

Nothing here is estimated or remembered from a benchmark. A figure that could not be measured is
shown as a dash.

| Figure | How |
|---|---|
| Committed | 0. The moment is `NOW(6)` on MySQL's clock, read inside the writing transaction, just before it commits |
| Read by zig-cdc | `ts_ms` of the first echoed event of that transaction, minus the committed moment, both in whole milliseconds |
| Acknowledged by Elasticsearch | Docker's log timestamp of the last echoed line, minus the committed moment. The connector writes a line only after Elasticsearch has taken the change |
| Searchable | the first moment a search, repeated every 25 ms, shows the expected state, minus the committed moment |
| Documents | the different link rows echoed for that transaction, plus the `docs=` counts of the connector's `elasticsearch by_query` lines. For a new category it counts the category |
| Events | the echoed lines of that transaction, at most the first 50. Each vector is shortened on the screen to its length and whether it changed; the rest is as written |
| Memory | the connector container's memory from the Docker stats call, less inactive file cache, as `docker stats` counts it |
| Behind | the `cdc.replication.lag` gauge the connector last sent over OTLP, if it arrived in the last 5 s |
| Binary | the size of `/zig-cdc` inside the connector's image |

All the clocks are the clock of Docker's virtual machine. Because the committed moment is taken
before the commit, every stage includes the commit itself. A stage that comes out before the
committed moment is a dash: the clocks disagree, so it was not measured.

If search does not reach the expected state within 60 s, the read time is kept and the
acknowledged, searchable and document figures are dashes, because the transaction was still
arriving. A search that fails is asked again until the 60 s are over. If none was answered, or a rebuild
began during the wait, the report says that search could not be checked, not that it timed out. If search
shows the change but the change cannot be timed, the report says that and its searchable time is a dash.
A change that search never shows (a pending link, or approving nothing) is not waited
for, and all its figures are dashes.

### Which events belong to a change

The application reads the changed row's `updated_at` back from MySQL, to the microsecond, and
looks for the event that carries the same value. That event's GTID then picks out the rest of the
transaction. A deleted row has no `updated_at` left, so its delete event is found by its id, which
MySQL gives out once. A link that stops being approved leaves the index, so the connector sends a
delete event for it and that is what is looked for. When the change cannot be tied to one transaction, every figure is a dash:

- the row was written again before it could be read back;
- the save changed nothing, so MySQL wrote no event, and the `updated_at` it holds belongs to a
  save that was already reported.

The `docs=` counts carry no GTID, and one line can cover several transactions, because the
connector sends the updates of many parents in one request. So they are used only when every
event with a `where` since the committed moment belongs to this transaction, there are no more
counts than such events, and no count comes after the transaction's last event. Otherwise the
number of documents is a dash, and the times are still shown.

### Reading the log

Docker scans every log file it keeps to answer "since this moment": about 2 s with 380 MB kept,
however small the change. So the application asks for the last 2,000 lines, then the last 20,000, and
uses them only if they reach back to more than a second before the committed moment. If they do not,
it asks for everything since that moment. The log is always read at least twice, 0.2 s apart, and the
acknowledged time and the document count are shown only if the transaction did not grow in between.

Docker splits a log line at 16,384 bytes and puts a second timestamp inside it. An event that cannot be
read for that reason is left out. The number of documents is then a dash, and so is the acknowledged
time if that line came after the last readable event of the change.

### What "searchable" waits for

| Change | The search that has to hold |
|---|---|
| Approved link saved or moved, or a link newly approved | the link with the `updated_at` MySQL holds, carrying the path of the category it is filed in |
| Link deleted, or no longer approved | no link with that id |
| Pending links approved | the category's documents number what MySQL counts as approved |
| Category added | the category by id |
| Category deleted | no category by that id and no link under it |
| Category renamed or moved | the category on its new path, as many categories on the new path as MySQL has in the subtree, and no link in the subtree on another path |

### The sync check

For approved links and for categories it compares, between MySQL and Elasticsearch, the number
of rows, the sum of `id % 1000003` and the sum of `updated_at` in milliseconds `% 1000000`. A
lost insert or delete changes the count or the id sum, and a lost update changes the time sum.
It does not compare text, so it cannot see a wrong title with the right timestamp or a stale
category name inside a link, and two errors could cancel out.

The four queries run at once. At full size the check took 2.7 s.

`GET /proof` answers with this check. A page asks for it only when you open Details, or after a change,
so loading a page never starts it, and the strip shows a dash until then. Requests share one while it runs and for 5 s after it, and a
change in the admin discards it. The report of a change does not wait for the check: its sync
figures are absent, and the page asks `/proof` for them afterwards.

The check refreshes both indices first, so that it does not count documents the connector has
delivered and search does not show yet. A refresh would also make another change visible sooner than
it would have been, and shorten its searchable time. So while a change is being measured no check
starts, and `/proof` gives dashes for the sync figures.

### Rebuild

The application reads both mapping files, and stops there if one is missing or is not a mapping.
Then it stops the connector, deletes its saved state (offset, schema history and snapshot marker),
deletes the two indices and creates them again, and starts the connector. With no saved state and
`CDC_SNAPSHOT=initial` the connector copies every row. Progress comes from its
`snapshot table=...` lines. The total is the connector's own `COUNT(*)`, taken in the same
transaction as the rows, so it is exact. Both count every link, pending ones too. The rate is links
copied over the time since the categories finished. After `snapshot done` the sync
check runs, and the number of links shown as rebuilt is the number of documents found then. A difference
found by that check is checked again every second for up to 30 s, because the connector may still be
catching up. Putting the bulk-load settings back and the check are tried three times before the rebuild
is reported as failed.

While the index is not usable the site answers from MySQL, and the strip says why:
"Rebuild running", or "The search index is not complete", which covers a rebuild that broke off as
well as the seconds before the connector has started, because the two look the same from outside.

A rebuild that breaks off is reported as `failed`, with the rows and seconds it had reached. It stays
reported as failed until the next rebuild or an application restart, even once the index is usable again.
The admin then says both, and stops asking. Whether the index is usable is not kept in the application,
so a restart cannot lose it. At startup the application
looks at the connector, the two indices and the connector's saved position, which is written only
when a snapshot has ended:

| What it finds | State | Index usable |
|---|---|---|
| connector running, both indices there, position saved | `idle` | yes |
| connector running, both indices there, no position | `running`, and it follows the snapshot to its end | no |
| connector stopped, an index missing, or no answer | `failed` | no |

While the index is not usable and no rebuild is running, it looks again every 5 s, so the few seconds
before the connector has started, or a snapshot that recovers by itself, end without help. No change is
measured while the index is not usable.

If the connector's process dies during a snapshot, Docker starts it again, the connector deletes the
unfinished documents and copies every row from the start, and the application follows it. After
`docker kill` Docker does not start it again: run `docker start zigcdc-demo-cdc`.

Both mapping files create their index with `refresh_interval: -1`, because a refresh during the copy
only makes more small segments to merge. The application puts the normal setting back and refreshes
once, before it treats the index as usable. It also does so for the snapshot that
`run.sh` starts, for one that was interrupted and copied again, and when it starts over an index
that was completed while it was down. If Elasticsearch refuses, the index stays not usable and it tries
again. Nothing sets `translog.durability: async`: it gained nothing measurable, and Elasticsearch
could then lose documents the connector has been told are stored.

The rebuild and `run.sh` are the only places that create or delete an index. Neither writes a
document.

## How the application reaches the connector

It needs the connector's log with Docker's timestamps, its memory and binary size, and, for a
rebuild, to stop and start it. Docker's socket gives all of that, and also gives root on the host.
So the socket is mounted into a stock HAProxy and nowhere else. `docker-proxy/haproxy.cfg`
allows exactly these, for the one container name `zigcdc-demo-cdc`:

- `GET` of `logs` and `stats`
- `GET` of `json`, which the proxy answers with four fields only: the compose project, the restart
  count, the start time and the status. Docker's own answer also holds the container's environment,
  with the MySQL password in it, and that does not leave the proxy
- `HEAD` of `archive` for the path `/zig-cdc`, which gives the size of the binary and no content
- `POST` of `start` and `stop`

Everything else is refused, including listing containers, creating one, exec, and any other
container. The log does hold the events, so whoever can reach the proxy can read the rows in them.
The application also checks that the container carries the compose project label
`zigcdc-demo` before it stops or starts it. The proxy is on an internal network that only the
application shares. The proxy runs as root to open the socket.

This was chosen over mounting the socket with a Java Docker client (a library, and root on the
host from a web application) and over `tecnativa/docker-socket-proxy`, which cannot allow reading
containers and starting one without also allowing `POST /containers/create`. It needs no library:
the application calls the Docker API with Spring's `RestClient`.

The connector runs as user 1000, as the application does, and they share the `cdc-state` volume
so that a rebuild can delete the saved state.

## Measured at full size

On 29 December 2026, on an Apple M1 Max with Docker given 10 CPUs and 15.6 GB, while four unrelated
containers were running and mostly idle. 3,042,245 links, of which 3,042,237 approved, and 632,470 categories.

| Step | Result |
|---|---|
| Load into MySQL | 321 s, of which 203 s the links and 101 s the full-text index |
| Snapshot, six runs | 3,674,715 rows in 152 s to 177 s, 20,808 to 24,192 rows a second |
| Whole first `./run.sh`, images and load included, with the earlier snapshot of 351 s | 695 s |
| Rebuild from the button, until the sync check had passed, last two runs | 185 s and 179 s, of which 177 s and 171 s the snapshot |
| Connector memory during the snapshot | 14.6 MB peak of the process, 22 MB highest reading of the container |
| Index `links`, `categories` after the snapshot | 2.6 GB, 212 MB |

### What makes the snapshot fast

The same reseed took 342 s, 10,748 rows a second, when the connector sent one bulk request at a
time. It then waited for Elasticsearch in 94% of samples while using 0.06 of a core. Elasticsearch
indexes a bulk request on one thread per shard, so with 4 shards it used 3.4 of 10 cores, nearly all
of it to build the HNSW vector graph. MySQL used 0.05 of a core. With eight requests the connector's
peak memory rose from 4.5 MB to 14.6 MB. Runs of the same configuration differ by up to 16%, so treat
smaller differences below as no difference.

| Shards | Requests at once | Other change | Snapshot |
|---|---|---|---|
| 4 | 1 | none | 342 s |
| 4 | 1 | `refresh_interval: -1`, kept from here on | 335 s |
| 8 | 1 | | 277 s |
| 4 | 4 | | 190 s, 165 s |
| **4** | **8** | **what the demo uses** | **152 s to 177 s, six runs** |
| 4 | 8 | `translog.durability: async` | 151 s, 149 s, 171 s |
| 2 | 8 | `translog.durability: async` | 156 s |
| 8 | 8 | `translog.durability: async` | 151 s |
| 4 | 12 | `translog.durability: async` | 155 s |
| 4 | 8 | 4 GB heap instead of 2 GB | 191 s, 184 s |
| 4 | 8 | `ef_construction: 50` instead of 100 | 111 s |

With eight requests Elasticsearch uses about 8 cores (8.0 to 8.4), most of it to build the vector
graph, so the rest of the time is processor time. `ef_construction: 50` is the one setting that cuts it
further: one run took 111 s, 33,165 rows a second. It costs search quality. Over 200 links as queries,
compared with an exact search for their nearest neighbours, mean recall@10 fell from between 0.976 and
0.985 with 100 to 0.957 with 50, and the worst single query from 0.60 to 0.20. The demo keeps 100.

Tried and not kept: `translog.durability: async` (no clear gain, and acknowledged documents could be
lost), a 4 GB heap (not faster), 12 requests (no gain) and 8 shards with parallel requests (no gain).

A second person confirmed the result on 29 December 2026 with the Rebuild button, on the same machine
(Apple M1 Max, Docker given 10 CPUs and 15.6 GB) while another project used about one core. 3,042,237
links took 2 min 50 s, 18,528 links a second, and ended in sync with matching checksums. During it
Elasticsearch used 7.4 to 9.7 cores, the connector 0.08 to 0.20 and MySQL 0.03 to 0.13. Before the
change the button took 374 s.

What limits the reseed now is processor time: Elasticsearch has almost no idle cores. More CPU or more
Elasticsearch nodes is the next step, and it costs no search quality. This is expected, not measured.

Search through the application, 20 queries ten times each, median and 95th percentile:

| Shards | Keyword | Semantic | Hybrid |
|---|---|---|---|
| 2 | 6.7 ms, 9.0 ms | 12.3 ms, 14.7 ms | 15.5 ms, 18.7 ms |
| 4 | 11.6 ms, 21.1 ms | 15.8 ms, 22.3 ms | 18.0 ms, 24.8 ms |
| 8 | 7.8 ms, 10.0 ms | 14.9 ms, 24.2 ms | 17.5 ms, 22.6 ms |

The figures for 4 shards moved between 6.7 ms and 11.6 ms for keyword search from one reseed to
the next, so the number of shards does not decide search speed here either.

### Changes from the admin

What the admin reported, one run each. The document counts were checked against Elasticsearch's own
count of index operations, and every document under the category against MySQL.

| Change | Links | Read | Acknowledged | Searchable |
|---|---|---|---|---|
| Edit a link | 1 | 8 ms | 35 ms | 656 ms |
| Approve a link | 1 | 4 ms | 16 ms | 289 ms |
| Delete a link | 1 | 4 ms | 18 ms | 248 ms |
| Rename a leaf category | 154 | 2 ms | 215 ms | 1.01 s |
| Delete a leaf category | 154 | 3 ms | 35 ms | 611 ms |
| Move a category, 145 categories in all | 939 | 3 ms | 82 ms | 222 ms |
| Rename Science › Biology, 5,072 categories | 17,431 | 8 ms | 2.7 s | 3.1 s |
| Move it under Arts | 17,431 | 17 ms | 2.6 s | 3.0 s |
| Rename Arts, 35,948 categories | 153,324 | 30 ms | 15.6 s | 15.9 s |

Elasticsearch refreshes an index once a second, so a searchable time under about a second is
mostly the wait for that refresh.

The Arts rename took between 14 s and 21 s over six runs, and its report appeared about 7 s after the
links were searchable, because the application reads the connector's 60 MB of log twice.

Renaming World, with 246,635 categories and 1,398,726 links, took 209 s until every document was
right. The toolbar gives up after 60 s and says so. Until a rename is complete, search shows the new
name on some links and the old one on others.

Page times, the whole response, median of 10 after three warm-up requests:

| Page | MySQL | Elasticsearch |
|---|---|---|
| Home | 25 ms | 33 ms |
| Arts, 153,324 links: pages 1, 200, 400 | 22, 36, 55 ms | 23, 25, 30 ms |
| Regional, 781,903 links: pages 1, 200, 400 | 11, 33, 57 ms | 17, 40, 59 ms |
| World, 1,398,726 links: pages 1, 200, 400 | 12, 36, 58 ms | 20, 30, 30 ms |
| Admin list, the same nine pages | 44 to 86 ms | not used |
| Keyword search "music" | 33 ms | 15 ms |
| Keyword search "free online" | 193 ms | 11 ms |
| Keyword search "history of science" | 146 ms | 12 ms |
| Keyword search "harpsichord makers" | 15 ms | 14 ms |
| Keyword search "the best web site for information about art" | 1,061 ms | 12 ms |
| Semantic search, three sentences | not offered | 19 to 22 ms |
| Hybrid search, the same sentences | not offered | 23 to 31 ms |

MySQL sorts by relevance alone. Adding the link's id to the sort made MySQL sort every match itself,
which took "free online" to 428 ms. A search for many common words is still slow in MySQL, because it
ranks every link that holds any of them, once for the count and once for the page.

## Reading the admin

- The number beside a category's name counts approved links in it and everything under it. When the
  admin lists others as well it adds "and 3 not approved", unless there are more than 10,000 links.
- "Approve" acts on the links filed directly in the category. It is in the toolbar only when some are
  pending, and it says so when there are subcategories. "New link" files a link there too.
- The desk has two tabs. "Links" holds the links and their actions. "Category" holds "Rename",
  "Move", "New subcategory", "Delete" and the subcategories. The chosen tab is kept in the address as
  `#category`, so it survives a save and a reload.
- In "Links" the checkbox in each row, or the one in the table head for the whole page, selects links
  to approve, reject, move or delete together, up to 25 at a time. Each action is one MySQL
  transaction and is reported as one change. Links that are already as asked are left alone and not
  counted. If someone else moves or deletes one of the links while the action waits, all of it is
  refused. The selection ends when the page of links, the category or the data changes.
- "From one row change" is shown only for a category without children. A rename or move of a
  parent says "from one transaction".
- "Edit" and "New link" set the status and the category too. An edit sends the status or the category
  only when it was changed in the form, so it cannot undo an approval made since the form was opened.
  It also sends the category the link was in when the form was opened (`openedIn`). If the link is no
  longer there, the edit is refused, whether or not it picks a new category itself, and the list is read
  again. So of two editors who both move a link, the second is told. Two edits of the text of a link that
  stays where it is are both made, and the later one wins. A request without `openedIn` is not checked for
  this, and one without `description` keeps the stored description.
- The link counts of both categories and their ancestors change in the same transaction as the link.
- Every change that moves link counts first locks the categories it touches and all their ancestors, in
  ascending order of id. A rename or a move also writes every category below it, so it can still deadlock
  with another change. The change that MySQL rolled back is then made again, up to three times. A lock that
  is not released within MySQL's wait time is not retried, and the admin asks for another try.
- A link's vector is made before any row is locked, and made again if the link's text or category path
  changed meanwhile.
- Renaming a category changes its slug too.
- A link that moves out of the selected category leaves the list, and the outcome says where it went.
- Saving a link makes its vector again only if its title, description or category changed.
- MySQL result counts stop at 1,000 ("Over 1,000 results").
- Renaming or moving a category does not re-embed its links' vectors.
- In Semantic and Hybrid search the total is the size of the nearest set (100, or the distinct
  links in the best 100 keyword hits plus the 100 nearest), not every match, and the facets
  describe the results before narrowing.
- A link saved again gets a vector from the ONNX model that differs slightly from the loaded one
  (median cosine 0.9965), because the corpus was embedded with a different build of the model. With
  unchanged text, 301 of the 384 values changed, each by at most 6.

## Limits

- A rename or move of a large parent takes longer to appear than a small one: every category and
  link under it is written again. The connector sends the link updates of up to 2,048 categories in
  one request.
- One user at a time. Changes made together are told apart as described above, but each waits on the
  same connector, and two renames made together lose their document counts.
- A row that is changed again before search has shown the first change leaves that first change
  without a searchable time.
- New and renamed categories get slugs with hyphens, while the loaded data uses underscores.
- The 30 s that a rebuild waits for the connector to catch up, and its three tries, are choices. They were
  not measured at full size.
- Connector figures and events need the echo (`CDC_ES_ECHO=on`). Docker keeps four log files of
  100 MB. A rename of Arts writes about 60 MB. When the first events of a change have been rotated
  away, all its figures are dashes.
- After a hard kill of the connector, requests that Elasticsearch is still processing can land after
  the restart has cleaned up, so a row deleted in MySQL at that moment could stay in the index. This
  was possible with one request at a time and is slightly likelier with eight. It has not been tested.
- The full edge suite, and the runs on MySQL 8.0 and 9.x, were not repeated after the snapshot
  changed to several requests at once.

## Running in the cloud

[What runs where](docs/architecture.md) is a diagram of `cdc.junaid.guru` with a short explanation.

The application can run by itself, for example on Google Cloud Run, against a MySQL and an
Elasticsearch that are somewhere else, with the connector running somewhere else too. Its image holds
the embedding model, so it needs no volume. Build it from the root once the model is fetched:

```sh
./fetch-model.sh
docker buildx build --platform linux/amd64 --build-context models=models -t directory app
```

| Setting | What |
|---|---|
| `PORT` | the port to listen on, 8300 if not set |
| `DOCKER_URL` | set it to nothing when there is no Docker to reach the connector through |
| `KUBERNETES_URL` | the address of the Kubernetes API, when the connector runs there and the site may rebuild the index |
| `KUBERNETES_TOKEN` | the token of the service account `cdc-directory` |
| `KUBERNETES_TOKEN_FILE` | a file with that token, used instead of `KUBERNETES_TOKEN` and read again for every request, because the cluster renews the token it gives a pod |
| `KUBERNETES_CA` | the cluster's CA certificate, as PEM text |
| `DEMO_REBUILD_INTERVAL` | the least time between two rebuilds on Kubernetes, `PT10M` if not set |
| `ELASTICSEARCH_URL` | the address of Elasticsearch |
| `ELASTICSEARCH_API_KEY` | sent as `Authorization: ApiKey` when set |
| `MYSQL_HOST`, `MYSQL_PORT`, `MYSQL_USER`, `MYSQL_PASSWORD` | the database, always named `directory` |
| `DEMO_RESET_AFTER` | how long after the first change the data is put back, such as `PT1H`. Unset: never |

With `DOCKER_URL` set to nothing and no `KUBERNETES_URL`, the application takes the search index to be
complete and answers from it. It cannot rebuild the index, so the admin has no button for it and
`POST /admin/rebuild` answers 409. With `KUBERNETES_URL` it can, see
[Rebuilding in the cloud](#rebuilding-in-the-cloud). In both cases the connector's memory, binary size, events and the times it read and acknowledged a
change are dashes. The searchable time is still shown, but it now sets MySQL's clock against the
application's, which are on different machines.

Elasticsearch may sleep when idle, so both clients wait 5 s to connect and 90 s for an answer.

The connector does not create the indices. Create them once, before it starts:

```sh
ELASTICSEARCH_URL=https://... ELASTICSEARCH_API_KEY=... ./load/create-indices.sh
```

It creates `links` and `categories` if they are missing, with the normal refresh interval. With `--replace`
it deletes them first.

The admin has no login. Anyone who can reach the application can change the data.

Firebase Hosting in front of Cloud Run passes on one cookie only, `__session`, so that is the name of
the cookie that holds the chosen store. Hosting also answers 504 after 60 s.

`robots.txt` disallows every path for every crawler, search engines and AI bots alike. Crawler traffic on Cloud
Run ran up the bill, so search and AI indexing were given up on 2 Jan 2027. Firebase Hosting serves the file from
`deploy/hosting`, so a request for it does not wake Cloud Run. The application serves the same file, for an
address without Hosting in front of it.

### How it is deployed

A push to `main` runs the CI jobs and, when they pass, `.github/workflows/cd.yml` deploys. It builds the
image, tags it with the commit, and puts it on Cloud Run. It then releases Firebase Hosting, which serves
`cdc.junaid.guru`. It applies `k8s/oke`, with `views.txt`, to the Kubernetes cluster where the connector
runs. A pull request runs the CI jobs only.

The services, the domain and the deploy identity are declared in the `firebase-cloud` repository. The
workflow needs the repository secrets `WIF_PROVIDER` and `GCP_SA_EMAIL` for Google Cloud, and
`OCI_CLI_USER`, `OCI_CLI_TENANCY`, `OCI_CLI_FINGERPRINT`, `OCI_CLI_KEY_CONTENT`, `OCI_CLI_REGION` and
`OCI_OKE_CLUSTER_OCID` for the cluster.

The manifest sets no number of replicas, so a push does not start a connector that was paused on purpose.

### On the Kubernetes cluster

Since January 2027 the application also runs on the cluster, as `cdc-oci.junaid.guru`, beside Cloud Run and on
the same database and index. [Moving to the cluster](docs/move-to-oke.md) has the plan for `cdc.junaid.guru`.

A push to `main` builds the image for arm64, puts it on `ghcr.io/poly-glot/zig-cdc-directory` under the commit
and `main`, and applies `k8s/oke/web`. The libraries that run the embedding model, ONNX Runtime and the
Hugging Face tokenizer, bring native code for arm64 and for amd64.

It has a namespace of its own, `cdc-directory`, because it sleeps and the connector must not. The shared
component `scale-to-zero` of `poly-glot/personal-cloud` stops it five minutes after the last request, and the
next request starts it. The component is pinned to a commit in `k8s/oke/web/kustomization.yaml`. That repository
is public, so the deploy job needs no credentials for it.

| Secret in `cdc-directory` | Key | What |
|---|---|---|
| `elasticsearch-api-key-cdc-directory` | `api-key` | the key that Cloud Run uses |
| `mysql-cdc-directory` | `password` | the password of the MySQL user `cdc-directory` |

Both are created by hand, once, and neither command prints a value:

```sh
kubectl apply -f k8s/oke/web/namespace.yaml
gcloud secrets versions access latest --secret=cdc-directory-es-api-key --project=firebase-cloud-491613 |
    kubectl -n cdc-directory create secret generic elasticsearch-api-key-cdc-directory --from-file=api-key=/dev/stdin
gcloud secrets versions access latest --secret=cdc-directory-db-pass --project=firebase-cloud-491613 |
    kubectl -n cdc-directory create secret generic mysql-cdc-directory --from-file=password=/dev/stdin
```

To rebuild the index, the pod uses the token of its own service account. The role binding `cdc-directory-web` gives
that account the role described in [Rebuilding in the cloud](#rebuilding-in-the-cloud).

Measured on 2 January 2027 with the arm64 image, on a k3s cluster with the Traefik and Sablier of the real one, 458
links and a stand-in that delays Elasticsearch's first answer by 32 s, all on the machine of "Measured at full
size". Not yet timed on the real cluster, whose processor is slower.

| Measurement | Result |
|---|---|
| Start, 1 processor / 2 processors, three runs each | 8.9 to 13.5 s / 4.4 to 8.4 s |
| Start on Cloud Run, 15 starts, for comparison | 7.8 to 11.5 s |
| Memory after the start / after 2,100 requests, 50 at a time | 389 to 464 MiB / 618 MiB |
| First page, application asleep, Elasticsearch awake | 9.5 and 11.8 s |
| First page, both asleep | 41.6 to 43.5 s, and 48.1 s with 1 processor |
| First page, both asleep, MySQL chosen | 8.9 s |
| 30 first requests at once, application asleep, Elasticsearch awake | 30 answered 200 |
| 30 requests at once, Elasticsearch asleep | 10 answered 200, 20 answered 500 |

A page that needs Elasticsearch waits for it and is then complete. The two waits follow each other, and each has its
own limit of 55 s. The last row has nothing to do with where the application runs: its Elasticsearch client opens
at most ten connections, and a request that waits 30 s for one of them gives up.

### Rebuilding in the cloud

The application does not delete or create an index, and it does not run the steps one by one. It writes one
value and the pod does the rest, so a rebuild goes on when the visitor leaves or the application stops.

1. The application writes the time of the request to `requested` in the config map `zig-cdc-rebuild`, and
   deletes the pod `zig-cdc-0`.
2. The StatefulSet starts a new pod once the old one has gone, so two connectors never share the saved position.
3. Before the connector starts, the init container runs `load/start-over.sh`. If `requested` is not the value in
   `/state/rebuild`, it deletes the saved position, replaces both indices with `create-indices.sh --replace`
   and then writes the value to `/state/rebuild`. If it breaks off, it starts again from the beginning. After an
   ordinary restart the two are equal, and the connector resumes.
4. The connector copies every row. Each `GET /admin/rebuild` looks once at the config map, the pod and its log. The
   page asks every second, so no thread has to outlive a request.
5. When the log says the copy is done, the application runs the sync check and writes the result to `finished`. An
   application that starts later reads it there.

The init container reports the value it served in its termination message. If that is not `requested`, the
application deletes the pod again, so a request that was written just before the application stopped is
carried out by the next one. `kubectl apply` leaves both values alone, because the manifest does not
mention them.

| What it finds | State | Index usable |
|---|---|---|
| nothing requested | `idle` | yes |
| `finished` belongs to `requested` | `done` | yes |
| a request without a result | `running` | no |
| the same, and a container that does not start or stay up, or an hour has passed | `failed` | no |
| no answer from the cluster | as it was, or `failed` if it was never known | as it was, or no |

`failed` becomes `done` by itself if the connector recovers. A snapshot has to end within the hour that MySQL
keeps its binary log, or the connector cannot go on from it.

Anyone can press the button. One rebuild runs at a time, and a second request joins it. The next one can
start `DEMO_REBUILD_INTERVAL` after the last copy ended, and until then the admin says how long that is. The demo data is not
put back during a rebuild, and no rebuild starts while it is being put back.

The service account `cdc-directory` may read and patch that one config map, read and delete that one pod, and
read its log. It cannot change what the pod runs, and it cannot read a secret.

The API key of the connector, in the secret `elasticsearch-api-key-zig-cdc`, must be allowed to delete and create both indices.

### Loading the data again

Pause the connector, load, then ask for a rebuild as you start it again:

```sh
kubectl -n zig-cdc scale statefulset zig-cdc --replicas=0
MYSQL_HOST=... MYSQL_PORT=3306 MYSQL_USER=... MYSQL_PASSWORD=... python3 load/load.py --remote --truncate
kubectl -n zig-cdc patch configmap zig-cdc-rebuild --type merge \
    -p "{\"data\":{\"requested\":\"$(date -u +%FT%TZ)\"}}"
kubectl -n zig-cdc scale statefulset zig-cdc --replicas=1
```

The order matters. A connector that runs during the load reads every row from the binary log, which takes far
longer than a snapshot, and one that resumes after it may find its position gone from the binary log.

Measured on 1 January 2027 on a k3s cluster, a MySQL and an Elasticsearch with a 1 GB heap, all in containers on
the machine of "Measured at full size", with 632,470 categories: 400,000 links were rebuilt in 23 s.

On the cloud services the connector's own snapshot of 3,042,245 links and 632,470 categories took 702 s on the
same day, 5,235 rows a second. A rebuild does the same copy, and no rebuild from the button has been timed there yet.

### Putting the demo data back

With `DEMO_RESET_AFTER` set, the data returns to a baseline that long after the first change, and the
admin says so. Nothing happens while nothing has been changed. There is no scheduler: the first request
after the time is up starts the restore in the background and is answered from the data as it is. Until
the restore ends, changes are refused with "The demo data is being reset".

The baseline is a copy of both tables, `categories_baseline` and `links_baseline`, with no index but
the primary key, and `demo_state` holds the moment of the first change. The connector does not capture
these tables. `load/load.py --remote` takes the baseline after a load, and `--baseline` does the same for
a local load. For data that is already loaded, run this while nobody is changing it, as the application's
own MySQL user:

```sh
MYSQL_HOST=... MYSQL_PORT=3306 MYSQL_USER=... MYSQL_PASSWORD=... python3 load/load.py --remote --baseline-only
```

It can be run again: it replaces the baseline and clears the marker. Without these tables the
application logs one error at startup and resets nothing.

The restore writes only what differs. It deletes the rows that were added, inserts the ones that are
missing and rewrites those whose `updated_at` is not the baseline's, which every write changes, in
transactions of at most 10,000 rows. So only those rows reach the binary log and the connector. The
marker is cleared after the last step, so a restore that was cut off is started again by the next
instance and finishes the work.

Measured on 1 January 2027 against the full local stack (3,042,245 links, 632,470 categories, the machine
of "Measured at full size"), one run each. Taking the baseline took 39 s. A restore takes about 20 s
however little changed, because it compares every row.

| What was undone | Rows written | Restore |
|---|---|---|
| A link added, edited, deleted and two rejected, a category renamed and one added | 15 | 21 s |
| The deletion of the largest category that can be deleted, with its 1,222 links | 1,230 | 20 s |
| A rename of Arts | 35,948 | 51 s |
| A rename of World | 246,635 | 62 s |

After a rename the connector still has to write every affected link again, so search takes longer than
the restore to agree: 166 s longer for World. A rename of World itself held its request for 67 s, longer than Firebase Hosting
waits: the change is made, and the page reports a failure.

## Elasticsearch Serverless (expected, not measured)

Nothing was run against Elasticsearch Serverless. The points below come from product knowledge that
was not checked against current documentation.

Should carry over:

- HTTPS and `CDC_ES_API_KEY`. An API key is the only authentication Serverless accepts.
- `_bulk`, `_update_by_query` and `_delete_by_query`.
- A byte `dense_vector` with HNSW.

Would change:

- Indexing scales separately and automatically, so the 10-core ceiling should lift, and the 8
  parallel snapshot requests are what would use it. Expect a slow start while it scales, and possibly
  429 answers. The connector's resend path is untested against real throttling.
- "Searchable" would rise from about 0.5 to 0.7 s to a few seconds, because Serverless refreshes less
  often by default (believed to be every 5 s). "Acknowledged" would include internet latency.
- Shards and replicas are managed, so `number_of_shards`, the refresh-off setting during a rebuild and
  its restore step would have to go from `elasticsearch/*.json` and the Rebuild code.
- Node-level APIs (thread pools, hot threads) are not exposed, so the profiling above could not be
  repeated there.
- Elasticsearch's own rank fusion is available, so it could replace the application's fusion. This is
  optional.
- Billing is by usage, for indexing, search and storage. No cost figure is known.

Would not change: a rename of a top-level category still rewrites every affected link with its vector.

To measure it: create a Serverless project, set `CDC_ES_ENDPOINT` and `CDC_ES_API_KEY`, remove the
shard and refresh settings, and reseed.

## Quality checks

`./mvnw verify` is the gate for the Java code and for what the pages do in a browser. It needs Docker for the
integration tests, and the model.
From `app`:

```sh
./mvnw verify                 # every check and test
./mvnw test -P no-checks      # unit tests only, no Docker needed
```

The same gate without a local JDK, from the root:

```sh
docker run --rm -e TESTCONTAINERS_HOST_OVERRIDE=host.docker.internal -v "$PWD":/repo \
    -v zigcdc-m2:/root/.m2 -v /var/run/docker.sock:/var/run/docker.sock -w /repo/app \
    maven:3.9-eclipse-temurin-25 ./mvnw -B clean verify
```

The style sheets and scripts are served as they are, with no build step. Node only checks them, from `app`
(run with Node 22.8, 22.24 and 24.22; 22.7 does not know the coverage option):

```sh
npm ci
npm run lint          # ESLint, the TypeScript checker and Stylelint
npm run format:check
npm test              # unit tests of the scripts, with Node's own test runner
```

The loader's tests, from the root: `python3 -m unittest discover -s load -p 'test_*.py'`.

| Tool | Scope | Configuration |
|---|---|---|
| Checkstyle | code style | `app/quality/checkstyle.xml` |
| PMD | static analysis; a file it cannot analyse fails the build | `app/quality/pmd-rules.xml` |
| SpotBugs | bug patterns, effort Max, threshold Low | `app/quality/spotbugs-exclude.xml` |
| JaCoCo | at least 90% of lines covered by both kinds of test together | `app/pom.xml` |
| ESLint | scripts: complexity at most 6, no shadowed names, markup only through `markup()` in `dom.js` | `app/eslint.config.js` |
| TypeScript | types in the plain scripts, checked only, with nothing generated | `app/tsconfig.json` |
| Node's test runner | every line of the scripts that work without a page | `app/package.json` |
| Stylelint | CSS properties in alphabetical order | `app/package.json` |
| Prettier | format of scripts and style sheets | `app/.prettierrc` |

Tests named `*IntegrationTest` start MySQL or Elasticsearch with Testcontainers and run in the
integration phase. The rest are unit tests. `StackTest` is skipped unless `./run.sh test` runs it: that
brings up MySQL, Elasticsearch and the connector, then adds, renames, moves and deletes a category with a
link, checks every figure of each report, and (with 100,000 links or fewer) rebuilds. It leaves no rows behind.

A script that works without a page must have a test file of the same name in `app/src/test/js`, or `npm test`
fails. ESLint then also refuses any use of the page in it. The import map is made on the server from the
files in `static/js`, so a new script needs no change to a template.

Tests named `*BrowserIntegrationTest` run the pages in headless Chromium with Playwright, as part of
`./mvnw verify`. The application answers from MySQL in a container and from stand-ins for Elasticsearch and the
connector. Chromium runs in a container too (`chromedp/headless-shell`), so nothing is installed and the
commands above stay the same. The first run downloads that image (about 235 MB) and Playwright's driver (about
230 MB, kept in the Maven repository). After that they add about 45 s. Playwright stays at 1.64: from 1.65 its
driver needs `libatomic`, which the Maven image does not have.

What these tests do not show:

- How much of the scripts they reach. That is not measured.
- Any browser other than Chromium.
- Mistakes in the shape of an answer or of an action, as far as the TypeScript checker goes: parameters have no
  types. `ScriptNamesIntegrationTest` checks instead that the server still sends every name the scripts read.

Rules that are switched off or narrowed, and why:

- TypeScript `noImplicitAny`: in plain JavaScript a parameter can only be typed in a comment, and this code has
  none.
- ESLint `no-undef` in the scripts that use the page: the TypeScript checker knows the browser's names.
- PMD `NullAssignment`: a null figure means "not measured" here, and the screen shows it as a dash.
- PMD `UseVarargs`: the arrays are vectors and token ids, never lists of arguments.
- PMD `AvoidSynchronizedAtMethodLevel`: it guards against pinning virtual threads, which Java 24 ended.
- PMD `GodClass` for `CatalogAdmin` only: it holds every write to the catalogue, so that the order in which
  rows are locked is in one place.
- PMD `CloseResource` for `HttpClient`: the clients live as long as the application.
- SpotBugs `EI_EXPOSE_REP` and `EI_EXPOSE_REP2` for the records in `catalog` and for `SubtreeLinks.Page`:
  they carry lists from a query to a page and nothing changes them.
- SpotBugs `VA_FORMAT_STRING_USES_NEWLINE` for `MySqlDirectory`: the line breaks are in SQL.

## Licences of what is not code

- The model is `BAAI/bge-small-en-v1.5`, converted to ONNX and quantized by `Xenova/bge-small-en-v1.5`. Its
  authors publish it under the MIT licence. The page of the conversion states no licence of its own.
- The fonts are under the SIL Open Font License. The texts are beside them in
  `app/src/main/resources/static/fonts/`.
- The origin and the licence of the data are not recorded. `app/src/test/resources/search/` holds a small
  extract of it.
