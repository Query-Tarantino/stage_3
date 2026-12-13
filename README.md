# Query Tarantino · Stage 3

Distributed search engine over [Project Gutenberg](https://www.gutenberg.org/) books in Java 25, with Javalin and Jackson, on a cluster of lab computers. One `worker` process per node can ingest, index and search: its roles `crawler`, `indexer` and `query` are assigned at run time. The workers coordinate through Hazelcast, the source of truth is a MongoDB replica set, and Consul with nginx sends each search to an instance that is ready to answer it. Two index designs are deployed and compared: `local`, a complete index copy in every search instance, and `grid`, one index partitioned in the memory of the workers.

**Demonstration video:** [`[Stage 3] Search Engine Project – Query Tarantino (ULPGC)`](https://youtu.be/PlEThWG-huU), unlisted on YouTube. [docs/video.md](docs/video.md) gives the minute and the `run_id` of each scene.

## Documentation

| Guide | What it covers |
| --- | --- |
| [docs/installation.md](docs/installation.md) | Downloading the desktop application, configuring a cluster and using its Benchmark and Library pages |
| [docs/desktop-validation.md](docs/desktop-validation.md) | Automated package coverage and the physical-cluster checks required before a lab rollout |
| [docs/deployment.md](docs/deployment.md) | Configuring machines and operating a group through the desktop service |
| [docs/running.md](docs/running.md) | The single-host stack for development, every endpoint to try and every variable |
| [checks/README.md](checks/README.md) | The functional API checks, the OpenAPI validation and the query equivalence |
| [docs/benchmarks.md](docs/benchmarks.md) | Benchmark packs, the corpus and recorded runs |
| [docs/faults.md](docs/faults.md) | Fault scenarios and the Java operations that run them |
| [scripts/recovery/README.md](scripts/recovery/README.md) | The process-failure matrix that CI runs on one machine |
| [benchmarks/README.md](benchmarks/README.md) | What the runs show, and [benchmarks/figures.csv](benchmarks/figures.csv), which maps every figure of the report to its runs |
| [SPEC.md](SPEC.md) | Every contract: collections, messages, states, conditional writes, the HTTP API, the two index designs, discovery and routing, roles, failures and runs |
| [api/openapi.yaml](api/openapi.yaml) | The HTTP API in OpenAPI 3.1, derived from `SPEC.md` §6 |
| [report/QueryTarantino_Stage3_Report.pdf](report/QueryTarantino_Stage3_Report.pdf) | The Stage 3 report |

## Structure

On every node the same pieces, started from one Compose file. `SPEC.md` §2.1 has the full diagram.

```mermaid
flowchart TB
  CL["Clients and the course load client"]
  subgraph NODE["Each lab node"]
    GW["gateway: nginx + consul-template<br/>n1 and n2"]
    WK["worker<br/>roles crawler, indexer, query<br/>Hazelcast member"]
    CT["control<br/>n1 to n3, one leader"]
    CS["Consul agent"]
    MG[("mongod<br/>n1 to n3")]
    DL[("datalake of the node")]
  end
  CL -->|":8080 /documents, /search"| GW
  GW -->|"instances that are ready"| WK
  CS -. "readiness checks" .-> WK
  WK --> DL
  WK <--> MG
  CT <--> MG
  WK <-->|"queues, topic and, in design grid, the index"| OW["workers of the other nodes"]
```

## Status

Two lab sessions produced the runs in `benchmarks/runs/`: one on 2026-12-09 at commit `617bc7c` and the official one on 2026-12-11 at commit [`4be05470`](https://github.com/Query-Tarantino/stage_3/tree/4be05470bcb333b8830855457ccd71f4f69206fd), both operated with the shell scripts of their commit (see [Reproducing the lab runs](#reproducing-the-lab-runs)). The Java operations of the desktop service, which replace those scripts on `dev`, pass CI.

## Prerequisites and versions

To build and test, on a member's own computer:

| Tool | Version |
| --- | --- |
| Java | 25 |
| Maven | 3.9 or later |
| Docker with Compose | For Testcontainers and the development stack |
| Docker with Compose | For running the service containers |

The operator workflow uses the Java desktop service and does not require Bash, SSH or GNU host utilities. The remaining shell entrypoints run inside their Docker images. CI builds the cluster images for `linux/amd64` and `linux/arm64` and publishes them to Docker Hub as `querytarantino/<image>:<commit>`.

## Tools and their configuration

| Tool | Version | What it does here | Its configuration |
| --- | --- | --- | --- |
| Hazelcast | The one in the parent `pom.xml` | Queues, topic and, in design `grid`, the index; a member embedded in every worker | `common`, from the variables of `SPEC.md` §4.7 |
| MongoDB | 7.0 | Source of truth; replica set `tarantino-rs` on `n1` to `n3` | `cluster/compose.node.yml`, `cluster/mongo/init-replica-set.js` |
| Consul | Pinned in `cluster/compose.node.yml` | Discovery and readiness checks; servers on `n1` to `n3` | `cluster/consul/` |
| consul-template | Pinned in `cluster/gateway/Dockerfile` | Renders the nginx upstreams from Consul | `cluster/gateway/upstreams.ctmpl` |
| nginx | Pinned in `cluster/gateway/Dockerfile` | The gateways on `n1` and `n2`: port 8080 public (`TARANTINO_PUBLIC_PORT`), port 8081 operations | `cluster/gateway/nginx.conf` |
| Docker Compose | Installed with Docker Desktop or Docker Engine | The Java desktop service coordinates each node | `cluster/compose.node.yml`, `cluster/designs/`, `cluster/configurations/`, `cluster/timing.env` and `cluster/resources.env` |
| Docker Hub | Public repositories of `querytarantino` | Brings the images of each commit to the lab | `.github/workflows/images.yml` and `corpus.yml` |

## Build and test

```bash
mvn clean verify                              # every module, with the MongoDB tests on Testcontainers
mvn -pl services/indexer -am verify           # one module with what it needs
```

GitHub Actions runs on every push `mvn clean verify`; the functional checks on the single-host stack in both designs; the linters; and `bench figures`. The thirteen rows of the process-failure matrix run in each design on every pull request to `main`. On every push to `dev` and `main` it also pushes the images of that commit to Docker Hub. The workflows are in `.github/workflows/`.

## Deploying a group

On the lab machines, each design was deployed with `cluster/deploy.sh <design> <configuration>` of commit `4be05470`, as [Reproducing the lab runs](#reproducing-the-lab-runs) shows. On `dev`, the desktop service does the same through Java operations: install and open the desktop package on each computer. The operator chooses **Crear un grupo**, then each computer joins it, selects an available seat and assigns application roles. The **Clúster y roles** page shows readiness and the **Benchmark** page starts Java operations against the selected group. See [docs/deployment.md](docs/deployment.md) for the setup sequence.

The desktop application on macOS must be launched from Terminal: opened from Finder it does not get the shell's `PATH` and cannot find `docker` ([docs/installation.md](docs/installation.md#launch-on-macos)).

```bash
"/Applications/Query Tarantino.app/Contents/MacOS/Query Tarantino"        # the installed .pkg
"<folder>/Query Tarantino.app/Contents/MacOS/Query Tarantino"             # the extracted .zip
```

From a clone, at its root so that it finds `cluster/` and `workload/`:

```bash
mvn -DskipTests -pl services/front-end -am package
java -jar services/front-end/target/front-end-1.0-SNAPSHOT.jar
```

It serves `http://127.0.0.1:7070/` and keeps its identity, group and seat in `TARANTINO_HOME`; give it an empty folder, as `TARANTINO_HOME=/tmp/tarantino-trial`, to see a computer's first enrollment again.

## Reproducing the lab runs

The official runs, those of 2026-12-11 in `benchmarks/runs/` whose `run_id` ends in `4be0547`, were made on the lab with the scripts of commit [`4be05470`](https://github.com/Query-Tarantino/stage_3/tree/4be05470bcb333b8830855457ccd71f4f69206fd); each `manifest.json` records that commit in `git.commit` and the script that made the run in `command`. From the operator machine, a lab computer that is not a node, at that commit:

```bash
curl -fsSLO https://raw.githubusercontent.com/Query-Tarantino/stage_3/4be05470bcb333b8830855457ccd71f4f69206fd/cluster/session.sh
bash session.sh start 4be05470 <host of n1> <host of n2> <host of n3> <host of n4>
cd ~/tarantino/stage_3
cluster/deploy.sh local W4              # design local on four nodes
cluster/status.sh                       # every node, its processes, its workers and their roles
cluster/teardown.sh                     # stop everything and delete its data before the other design
cluster/deploy.sh grid W4               # design grid on the same four nodes
scripts/bench/all.sh --dry-run          # the campaign, step by step, without running it
scripts/bench/design-comparison.sh      # ingestion, indexing, search and resources, both designs, W1 to W4
scripts/chaos/F1-one-node.sh grid       # one node stopped under load, with availability and integrity
cluster/session.sh end                  # push the session's runs
```

That commit's [README](https://github.com/Query-Tarantino/stage_3/tree/4be05470bcb333b8830855457ccd71f4f69206fd#readme) and `docs/` list every script and its options.

## Reproducing the experiments

```bash
java -jar services/front-end/target/front-end-1.0-SNAPSHOT.jar integration-test campaign --dry-run
java -jar services/front-end/target/front-end-1.0-SNAPSHOT.jar integration-test design-comparison --dry-run
java -jar services/front-end/target/front-end-1.0-SNAPSHOT.jar integration-test grid-backups --dry-run
java -jar services/front-end/target/front-end-1.0-SNAPSHOT.jar integration-test index-freshness grid --dry-run
java -jar services/front-end/target/front-end-1.0-SNAPSHOT.jar integration-test routing-trace local --dry-run
java -jar services/front-end/target/front-end-1.0-SNAPSHOT.jar integration-test role-rotation local --dry-run
java -jar services/front-end/target/front-end-1.0-SNAPSHOT.jar integration-test queue-take transactional --dry-run
java -jar services/front-end/target/front-end-1.0-SNAPSHOT.jar integration-test fault F1-one-node grid --dry-run
```

Each Java operation writes runs under `benchmarks/runs/<run_id>/` with a manifest, raw data and summary CSV. The Java `builds.fill-cache` operation verifies all 2,800 books against `workload/corpus.sha256` and retrieves checksum-pinned canonical copies when Gutenberg's current mirror has changed a book. The expected answers are in `workload/expected/`. The course load client is not in this repository: it is built from the source the professors handed out and runs unchanged except for its address, as `java -jar load-test.jar http://<address of n1>:80`, and `checks documents` then checks that its answers equal `/search`.

## Repository

```text
report/                 the Stage 3 report and its LaTeX source
common/                 shared contracts
worker/                 the one application process: HTTP, Hazelcast member, registry, roles
services/
  crawler/              role crawler and the documents of a node
  indexer/              role indexer and the index writers of both designs
  query/                role query in both designs, and readiness
  control/              leadership, seeding, reconciliation, roles and repair
bench/                  load generator, oracle, availability, integrity and result processing
checks/                 functional API checks and query equivalence
api/openapi.yaml        HTTP API
cluster/                the deployment: one Compose file for a node, one configuration per design, Consul, gateway
docker-compose.dev.yml  single-host stack for development and CI
devops/                  Java operations for builds, tests, delivery, deployment and monitoring
scripts/recovery/        timing configuration used by the Java recovery operation
benchmarks/
  README.md             what the runs show
  figures.csv           every figure of the report and the runs behind it
  runs/<run_id>/        every official run, versioned
workload/               book ids, tranches, queries, stopwords, checksums and expected answers
```
