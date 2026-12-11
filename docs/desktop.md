# The desktop package

Every computer of a group runs the same package: the desktop service, its web interface and its command line (`SPEC.md` §14). It needs Docker and nothing else. It brings its own Java 25 and never needs administrator rights.

## Getting it

Each push to `dev` and `main` publishes the prerelease `desktop-<short commit>` on GitHub. Download the archive for your system and check it against the release's `SHA256SUMS`:

| System | Archive | Check |
| --- | --- | --- |
| Windows | `tarantino-desktop-<version>-windows-x64.zip` (or `arm64`) | `Get-FileHash <archive> -Algorithm SHA256` |
| Linux | `tarantino-desktop-<version>-linux-x64.tar.gz` (or `arm64`) | `sha256sum -c --ignore-missing SHA256SUMS` |
| macOS | `tarantino-desktop-<version>-macos-arm64.zip` (or `x64`) | `shasum -a 256 -c --ignore-missing SHA256SUMS` |

Extract it anywhere you can write: the Desktop, your home folder or a USB stick. Keep the folder as it is. The service compares its files with `distribution.json`, and a run from a package whose files changed is not clean (`SPEC.md` §9).

## Starting it

| System | Web interface | Command line |
| --- | --- | --- |
| Windows | `Query Tarantino\Query Tarantino.exe` | `Query Tarantino\query-tarantino.exe <area> <operation> …` |
| Linux | `query-tarantino/bin/query-tarantino` | `query-tarantino/bin/query-tarantino <area> <operation> …` |
| macOS | `Query Tarantino.app` | `"Query Tarantino.app/Contents/MacOS/Query Tarantino" <area> <operation> …` |

The launcher starts the service and opens `http://127.0.0.1:7070/` in the browser. Opening it again only opens the browser. The package is not signed:
- **macOS:** open it the first time with right click → Open, or run `xattr -dr com.apple.quarantine "Query Tarantino.app"`.
- **Windows:** SmartScreen asks once.

`--no-browser` starts the service without opening the browser.

What the service keeps survives a restart: the machine's identity, its group and seat, its jobs and the runs it holds. It lives in `TARANTINO_HOME`, which by default is:

| System | `TARANTINO_HOME` |
| --- | --- |
| Windows | `%LOCALAPPDATA%\QueryTarantino` |
| Linux | `$XDG_DATA_HOME/query-tarantino`, or `~/.local/share/query-tarantino` |
| macOS | `~/Library/Application Support/QueryTarantino` |

The ports are `TARANTINO_DESKTOP_PORT` (7070, the web interface, only on `127.0.0.1`), `TARANTINO_PEER_PORT` (7071, the other computers of the group) and `TARANTINO_DISCOVERY_PORT` (7072, UDP discovery). See `SPEC.md` §4.7.

## The web interface

1. **Configuración.**
   - **Prerequisites.** Docker, its daemon, Compose v2, the free ports, disk and memory, and a LAN address. Each one is `OK` or says what to do; fix it and press `Reintentar`. What needs permissions, such as installing Docker or opening the firewall, is only shown.
   - **Group.** Create group `A` or `B`, or join one that discovery shows. Where broadcast is blocked, join with the code the group's page shows.
   - **Seat.** Take a free seat: the operator machine, or `n1` to `n4`. A node seat brings up its processes on its own: the images of the package's commit, the corpus mirror and its `node.env`.
   - **Roles.** Once its worker runs, a node's page has one card per role, which starts or stops it in that worker.
2. **Clúster y roles.** Every worker with its roles, the leader and the MongoDB primary, as `control` reports them.
3. **Benchmark.** One card per group. Choose a pack and its design, check `Ver qué hará`, then `Arrancar benchmark clúster <A|B>`. The job runs on that group's operator machine, and the card shows its log and the files of its runs. `Comparar en este ordenador` runs `local-comparison` on this computer, only from a clone.
4. **Biblioteca.** The published books, read from the cluster.

## The command line

The command line starts the same operations as the interface, as a job, and prints its log as it grows. If the service is already running on the computer, the job runs in it; otherwise it runs in the command itself. `query-tarantino help` lists every operation.

```bash
query-tarantino integration-test session-start           # on the operator machine, once per session
query-tarantino deployment deploy local W4               # design local on the group's four nodes
query-tarantino monitor status                           # every node, its processes, its workers and their roles
query-tarantino integration-test e2e grid                # deploy grid and check it end to end
query-tarantino integration-test campaign --dry-run      # the whole campaign, step by step, without running it
query-tarantino integration-test campaign --only faults  # one block of it
query-tarantino deployment teardown                      # stop everything and delete its data
query-tarantino integration-test session-end "<name>" <email>  # push the session's runs, or they are lost
```

From a clone, the same commands run as `java -jar services/front-end/target/front-end-1.0-SNAPSHOT.jar <area> <operation> …`, after `mvn -DskipTests package`.

## From the scripts to the operations

Each script has an operation that replaces it (`SPEC.md` §14.8). The scripts stay until their equivalence is checked on the lab; that table says which rows are already retired.

| Script | Operation |
| --- | --- |
| `cluster/session.sh start`, `end` | `integration-test session-start`, `integration-test session-end <name> <email>` |
| `cluster/images.sh`, `cluster/sync-mirror.sh` | `deployment seat-up`, run by each node when it takes its seat |
| `cluster/node-facts.sh` | `deployment node-facts` |
| `cluster/deploy.sh`, `cluster/teardown.sh` | `deployment deploy <design> <configuration>`, `deployment teardown` |
| `cluster/status.sh` | `monitor status` |
| `cluster/collect.sh` | `monitor collect <run dir> [<trial>]` |
| `cluster/bench.sh`, `cluster/checks.sh` | `integration-test bench <tool> …`, `integration-test checks …` |
| `cluster/e2e.sh` | `integration-test e2e <design>` |
| `scripts/fill_cache.sh` | `builds fill-cache [--candidates <file>] [--books <n>\|all] [--parallel <n>]` |
| `scripts/bench/<experiment>.sh` | `integration-test <experiment> …` |
| `scripts/bench/all.sh` | `integration-test campaign …` |
| `scripts/chaos/<scenario>.sh` | `integration-test fault <scenario> <design>` |
| `scripts/recovery/<nn>-<row>.sh` | `integration-test recovery <row>` |

## When something does not work

- **Discovery shows no group.** Discovery needs UDP 7072 between the computers. Join with the group's code instead (`<address>:7071/<group_id>`).
- **Another computer cannot reach this one.** The firewall must let TCP 7071 in. Opening it needs administrator rights, so the page only says what to do.
- **A download fails with a certificate error.** On Windows the service trusts the certificates Windows trusts, including those of an antivirus or proxy that inspects TLS. On Linux and macOS it trusts its own Java's.
- **A seat stays `pendiente`.** Its job's log, in `Configuración`, says which step failed: Docker, an image, the mirror or `node.env`.
