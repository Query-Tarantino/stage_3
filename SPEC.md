# Query Tarantino · Stage 3 · SPEC

Version 2.5 · December 11, 2026

Stage 3 contracts. Everything shared by two or more modules has its literal name here and, in code, lives only in `common`. If something is not here, ask before inventing it.

- It replaces the Stage 2 `SPEC.md` (1.11), which stays in `stage_2`. §10 says what moves from Stage 2 and what does not.
- The assignment is the Stage 3 PDF, “Building and Evaluating a Distributed Search Cluster”. Where this file cites it, it says “PDF §n”.
- The reasons behind each decision are in the Stage 3 plan, which the team keeps outside the repository. If the plan and this file disagree, this file wins and the plan gets fixed.
- A contract change goes in a separate PR reviewed by all four members. That PR bumps the version of this file and updates `common`, `api/openapi.yaml` and, when affected, the plan and the team's notes for each module, all at once. Nobody changes a contract inside the PR for their own piece.

## 1. Scope and assumptions

The Stage 2 search engine over Project Gutenberg now runs on a cluster of lab computers, and every service is replicated across machines. One deployable, the `worker`, runs on every node and can ingest, index and search: its roles `crawler`, `indexer` and `query` are assigned at run time (§13). `control` seeds and reconciles on three nodes with one leader. The texts stay in a datalake on the nodes' disks, each book on `TARANTINO_DOCUMENT_REPLICAS` nodes, and the source of truth in MongoDB.

Two index designs are deployed and compared, selected with `TARANTINO_INDEX_DESIGN` (§11):

- `local`: every search instance holds a complete copy of the index in its own memory, loaded from the versioned batches the indexers publish.
- `grid`: one logical index lives in Hazelcast maps whose partitions and backups are spread over the memory of the workers, and part of each query runs on the members that own the data.

Everything else is the same in both: the corpus, the tokenizer, the documents and their placement, MongoDB, the §5.1 conditional writes, the coordination through Hazelcast queues, the gateway, the API and the search algorithm. That is what makes the comparison of §9 a comparison of one decision.

The design depends on these assumptions:

- A node is one physical lab computer, `n1` to `n<M>` in `cluster/inventory.env` with its lab address. No code depends on which node a process runs on: addresses come from the configuration, the worker registry (§4.3) and Consul (§12).
- A session gets as many lab computers as are free (§2.4). A measured session uses five: four nodes, `n1` to `n4`, and the operator machine. Everything in this file uses `n1` to `n4`, except the scenario `F3-three-nodes`, which needs six nodes (§8.3). The operator machine is never a node.
- A node fails by stopping, with every process killed at once, or by freezing, with every process paused at once while its connections stay open (§8.3). Killing a node's containers is the node failure the professors accept. A cut network is not tested, because it needs root on the lab computers, and a node that answers wrongly on purpose is out of scope.
- MongoDB is a replica set of three members, on `n1`, `n2` and `n3`. Every state change is still a single-document write, with write concern `majority` and no transactions. With two members lost nothing can be written.
- Expirations are compared with MongoDB's time (`$$NOW`), the primary's clock. The nodes keep their clocks with NTP, every run records the offset of each node (§9), and a failover can shift `$$NOW` by the offset between two members, far below any lease.
- Hazelcast and Consul are not the source of truth. A message, a grid entry or a health state can be lost or late: MongoDB decides who owns a job and which batches are published, and the documents on the nodes' disks are the durable copy of the texts. Every index is derived from those two and can be rebuilt from them (§5.4).
- The lab network is trusted. The operational and internal ports have no authentication and are reachable only from it (§6.1). Its firewall is disabled, so every port is open between its computers.
- Nothing survives on a lab computer from one session to the next. A session builds everything from the images on Docker Hub and the repository on GitHub, and its runs exist only once its branch is pushed (§2.4).
- Results come from the lab cluster. The single-host stack, `docker-compose.dev.yml`, is for development, CI and the process-failure matrix (§8.2): several containers on one computer do not demonstrate deployment across machines (PDF §2.1). The one exception is `queue-take` (§9), which measures how a message comes back and stands next to Stage 2's single-host runs. The runs that `bench comparison` derives from lab runs (§9) are results too, because they only read them.

What the cluster still depends on when every application service is replicated is in §8.1.

### 1.1 Terms

Each term means only this, here and in the team's notes.

| Term | Meaning |
| --- | --- |
| Node | A physical lab computer, `n1` to `n<M>` in `cluster/inventory.env` |
| Operator machine | A lab computer that is not a node, from which every script, `bench` and `checks` run, the last two from the `tarantino-bench` image. Nothing under test runs on it |
| Session | The time the team holds a set of lab computers, from `cluster/session.sh start` to `cluster/session.sh end` (§2.4). Nothing survives from one session to the next |
| Worker | One `worker` process, named by its `worker_id`, `<node>-w<k>`. A node runs one, or two in configuration `W2P4` |
| Role | `crawler`, `indexer` or `query`: a task a worker runs while it is assigned to it (§13) |
| Service instance | A worker with a role `ACTIVE`: a crawling, an indexing or a search instance. The PDF calls it a service replica |
| Data replica | A copy of a document, of the index or of an index partition. It is not a service instance: a worker can hold data it does not serve (§4.2) |
| Supporting infrastructure | Everything that is not a worker: the gateways, Consul, MongoDB, `control` and the Hazelcast cluster |
| Design | `local` or `grid` (§11). A deployment has one |
| Configuration | Which nodes run a worker and how many each: `W1` to `W4`, `W2P4` and, for one scenario, `W6` (§9) |
| Batch | The unit in which books are indexed and published (§5.1). Nothing of a batch is searchable until it is `PUBLISHED` |
| Generation | One complete index of every book. A rebuild writes the next one and then switches the pointer to it (§5.4) |
| Index state | The immutable set of published batches of one generation that a search instance answers from (§7) |
| Index version | The name of an index state (§7). Two answers with the same version were computed on the same logical index |
| Acknowledged | A document is acknowledged when “Finish a download” matched, and an index update when “Publish a batch” matched. Work that was not acknowledged was never stored, whatever was written on the way |
| Ready | A search instance whose `GET /ready/query` answers `200` (§12.2). The gateways route searches only to ready instances |
| Eligible backend | A search instance that was ready when an update was acknowledged. Freshness is measured on every eligible backend (§9) |
| Within tolerance | A fault that stops no more than the supported failure limit of §8.1: one node, in both designs. Any other fault is a limit test |
| Group | One cluster of five computers, an operator machine and `n1` to `n4`, named `A` or `B` (§14.3). Two groups can share the LAN |
| Seat | The place a computer takes in its group: the operator machine or one of `n1` to `n4` (§14.3) |
| Desktop service | The process of the downloadable package that runs on every computer of a group: enrollment, its seat's processes and the operations of §14.2 |

## 2. Architecture

### 2.1 Diagram

```mermaid
flowchart TB
  CL["Clients: front-end, course load client, bench load"]
  OP["Operator machine<br/>cluster/ scripts, bench, checks"]
  subgraph LAB["Lab network"]
    subgraph N1["Node n1, and n2 the same"]
      G1["gateway: nginx + consul-template<br/>:80 public, :8081 operations"]
      W1["worker n1-w1 :7000<br/>roles crawler, indexer, query<br/>Hazelcast member :5701"]
      C1["control :7004<br/>leader or follower"]
      S1["Consul server :8500"]
      M1[("mongod :27017")]
      D1[("datalake of n1")]
    end
    subgraph N3["Node n3"]
      W3["worker n3-w1"]
      C3["control"]
      S3["Consul server"]
      M3[("mongod")]
      D3[("datalake of n3")]
    end
    subgraph N4["Nodes n4 to nM"]
      W4["worker n4-w1"]
      S4["Consul client"]
      D4[("datalake of n4")]
    end
    HZ{{"Hazelcast cluster tarantino<br/>books-to-download, books-to-index, published-batches<br/>design grid: postings-g, metadata-g"}}
    RS[("MongoDB replica set<br/>source of truth")]
  end
  CL -->|":80 /documents, /search, /books"| G1
  OP -->|":8081 /ingest, /index, /control"| G1
  G1 -->|"only instances whose /ready/query passes"| W1 & W3 & W4
  S1 -. "checks /health and /ready/query" .-> W1
  W1 & W3 & W4 <--> HZ
  W1 & W3 & W4 <--> RS
  C1 & C3 <--> RS
  C1 -->|"seeds and requeues"| HZ
  M1 & M3 --- RS
  W1 -->|"writes each book it downloads"| D1
  W1 -->|"PUT /internal/documents: replica"| W3
  W4 -->|"GET /internal/documents: a book it lacks"| W3
```

The life of a book: `control` seeds it; a worker with the role `crawler` downloads it, stores it on its node and on other nodes and enqueues it; a worker with the role `indexer` reads it from a node that holds it and publishes it in a batch; every worker with the role `query` makes that batch searchable, and the gateway only routes to the ones that are ready.

The diagram is the same in both index designs. §11 says what changes: where the postings and the metadata of a batch are written, where a search reads them and where it computes.

### 2.2 Modules

| Module | Responsibility | Deployment |
| --- | --- | --- |
| `common` | Shared contracts: names, enums, records, JSON, configuration, tokenizer, stopwords, datalake paths, languages, Problem Details, the `book_id` parser, `/health`, the logs of §4.8, crash points and the lease heartbeat; in Mongo, the client, the indexes, the shared writes of §5.1 and the worker registry; in Hazelcast, the member and client factories, the names of §4.2 and the grid types and tasks of design `grid`; the `Role` contract (§13) | Dependency of the others |
| `services/crawler` | Role `crawler`: consumes `books-to-download`, claims each book, downloads it, stores it on its node, replicates it and enqueues it in `books-to-index`; serves the documents of its node to other workers | Library of `worker` |
| `services/indexer` | Role `indexer`: groups `books-to-index` into batches, reads each book from a node that holds it, writes the batch into the index of the design and publishes it | Library of `worker` |
| `services/query` | Role `query`: keeps the index state of the design, a local copy or a snapshot over the grid, answers the search API and reports its readiness | Library of `worker` |
| `worker` | The only application deployable: one process with the HTTP server, the embedded Hazelcast member, its registration in MongoDB and Consul, and the three roles, started and stopped by assignment (§13) | One per node of the configuration; two per node only in `W2P4` (§9) |
| `services/control` | Seeds, reconciles, assigns roles, repairs under-replicated documents and drives rebuilds; one leader at a time (§5.3) | `n1`, `n2` and `n3` |
| `bench` | Load generator, oracle of expected results, the resource recorder and the use per window it gives, the availability, integrity, freshness, ready, indexing, copies, comparison, routing, matrix, network and recovery-delay tools, result processing and XChart charts | Not deployed with the cluster: on the lab it runs on the operator machine from the `tarantino-bench` image (§2.4) |
| `checks` | Functional API checks and query equivalence (§9) against a running deployment and against `api/openapi.yaml` | Not deployed with the cluster: in the `tarantino-bench` image, like `bench` |
| `cluster/` | Deployment: the session scripts, one Compose file for a node, one configuration per design and per scaling configuration, Consul, the gateway and corpus images and the scripts that deploy, stop, break and collect | Not a Maven module |
| `devops/core`, `devops/builds`, `devops/integration-test`, `devops/delivery`, `devops/deployment`, `devops/monitor` | The operations of §14.2, which replace the scripts as §14.8 says | Libraries of `services/front-end` |
| `services/front-end` | The desktop service: launcher, CLI, admin API, peer API and web interface (§14) | The downloadable package, on every computer of a group (§14.1) |

Application workers are the `worker` processes. Everything else is supporting infrastructure and is reported apart (PDF §2.2): the gateways, Consul, MongoDB, `control` and the Hazelcast cluster, which has no process of its own because its members are embedded in the workers.

| Process | Where | Threads |
| --- | --- | --- |
| `worker` | Every node of the configuration (§9) | Javalin's HTTP pool; one `assignment` thread for the heartbeat and the roles (§13); Hazelcast's own threads, with `TARANTINO_GRID_EXECUTOR_THREADS` in the `tarantino-query` executor. Role `crawler`: `TARANTINO_PARALLEL_DOWNLOADS` download workers (`download-<i>`) and one lease heartbeat per book being downloaded, on a virtual thread. Role `indexer`: one batch loop (`index-batches`) and one lease heartbeat per open batch. Role `query`: one index thread (`snapshot`), the only one that refreshes |
| `control` | `n1`, `n2` and `n3` | One `leadership` thread; on the leader, one `reconciliation` thread for the reconciliation, the repair and the seeding, which therefore never overlap; Javalin's HTTP pool |
| `mongod` | `n1`, `n2` and `n3` | Its own |
| Consul agent | Every node; a server on `n1`, `n2` and `n3`, a client on the rest | Its own |
| `gateway` | `n1` and `n2` | nginx with `worker_processes auto`, and one consul-template process |

Javalin's pool goes from 8 to 250 threads unless `TARANTINO_HTTP_THREADS` caps it (§4.7). Every run reports physical computers, worker identities, processes per node and these thread counts separately (PDF §2.1), in its `manifest.json` (§9).

How the design keeps workers and nodes from getting in each other's way:

- Duplicate work: a message is only a hint. The claim in MongoDB (§5.1) lets one worker take a book or a batch, and a duplicate fails its claim and is dropped.
- Conflicting writes: every state change is one conditional single-document write with write concern `majority`, with the current state and the `claim_id` in its filter; a worker that loses its lease writes nothing else, and whoever fails a write does not retry it (§5.1). So a book is in one live batch at most (§5.2).
- Two owners after a partition: ownership is a MongoDB document, not a queue message or a grid entry. A worker cut off from the majority of the replica set cannot claim, renew or publish, so its leases expire and `control` gives its work to another worker.
- Stale or partial answers: a search reads one immutable index state for the whole request and names it in `X-Tarantino-Index-Version` (§6.3), and an instance that cannot serve the published state is not ready, so the gateway stops routing to it (§12).
- Thread exhaustion: handlers answer in milliseconds and never wait for a job (§6.7). Worker threads are a fixed number per worker and never grow with the load, and a JVM that runs out of memory exits (§2.4).
- A role that moves: starting or stopping a role never needs a new process or a file copied by hand. A worker that gets `indexer` reads each book from a node that holds it, and one that gets `query` loads the index state of its design by itself (§11, §13).

### 2.3 Repository and owners

```text
stage_3/
├── SPEC.md, README.md
├── report/                  QueryTarantino_Stage3_Report.tex and its PDF
├── pom.xml                  parent: modules and every version
├── Dockerfile, .dockerignore, .gitignore
├── .github/workflows/       CI, and images.yml and corpus.yml, which push the images to Docker Hub
├── docker-compose.dev.yml   single-host stack for development, CI and the process-failure matrix
├── common/
├── worker/
├── services/
│   ├── crawler/
│   ├── indexer/
│   ├── query/
│   ├── control/
│   └── front-end/           the desktop service (§14)
├── bench/                   with bench/Dockerfile, the tarantino-bench image
├── checks/
├── devops/                  core/, builds/, integration-test/, delivery/, deployment/, monitor/ (§14.2)
├── api/openapi.yaml
├── cluster/
│   ├── session.sh           starts and ends a lab session (§2.4)
│   ├── inventory.env        the nodes of the current session, written by session.sh; not versioned
│   ├── resources.env        the heap of every worker and the public port
│   ├── compose.node.yml     every process of one node, by profile
│   ├── compose.node.desktop.yml  the same on Docker Desktop (§14.4)
│   ├── designs/local.env, designs/grid.env
│   ├── configurations/W1.env, W2.env, W3.env, W4.env, W2P4.env, W6.env
│   ├── timing.env
│   ├── consul/, mongo/, gateway/, corpus/
│   └── images.sh, sync-mirror.sh, deploy.sh, status.sh, collect.sh, teardown.sh, bench.sh, checks.sh
├── scripts/
│   ├── bench/<experiment>.sh, comparison-block.sh, all.sh
│   ├── chaos/<scenario>.sh, lib.sh, kill-node.sh, restore-node.sh, pause-node.sh, resume-node.sh,
│   │   kill-process.sh, start-process.sh
│   └── recovery/recovery.env
├── docs/deployment.md, docs/running.md
├── workload/                sample_ids.txt, book_ids.txt, tranche1_ids.txt, tranche2_ids.txt, queries.txt,
│                            stopwords.txt, corpus.sha256, documents.sha256, expected/
└── benchmarks/README.md, benchmarks/figures.csv, benchmarks/runs/<run_id>/
```

| Path | Owner |
| --- | --- |
| `services/crawler`, `cluster/` except `gateway/` and `consul/`, `Dockerfile`, `bench/Dockerfile`, `docker-compose.dev.yml`, `.github/workflows/images.yml` and `corpus.yml`, `docs/` | A |
| `services/indexer` | B |
| `services/query`, `cluster/gateway/`, `cluster/consul/`, `api/openapi.yaml`, `checks/` | C |
| `services/control`, `scripts/chaos/`, `scripts/recovery/`, `devops/`, `services/front-end/`, `.github/workflows/desktop.yml` | D |
| `bench/` | C, the load generator and the routing and health tools; D, the shared part, the oracle, the network, availability, integrity, matrix and recovery-delay tools and result processing; B, the freshness, ready, indexing, copies, comparison and usage tools |
| `scripts/bench/<experiment>.sh` | Whoever owns the experiment (§9); `comparison-block.sh`, the flags and the trial steps of block `comparison`, and `all.sh` are B's |
| `common`, `worker`, `SPEC.md`, parent `pom.xml`, `workload/` | All four, in a separate PR |
| `README.md`, `benchmarks/figures.csv` | Each PR updates the lines of its piece; D updates the Status section when each gate closes |

- Dependency and plugin versions live only in the parent `pom.xml` (`dependencyManagement` and `pluginManagement`). The image versions of MongoDB, Consul, consul-template and nginx are pinned in `cluster/compose.node.yml` and `cluster/gateway/Dockerfile`, and the README lists them all with the path of each tool's configuration (PDF §6.2).
- `benchmarks/runs/` is versioned; `benchmarks/cache/`, `benchmarks/mirror/`, `datalake/` and `target/` stay out of git, and so do the plan and the team's notes, which are shared outside it. `cluster/inventory.env` is not versioned: `session.sh start` writes it for each session, and every manifest copies it. `cluster/resources.env` is versioned.

### 2.4 Deployment

**Images.** One `Dockerfile` on `eclipse-temurin:25-jre`, which copies a jar and adds `curl` for the healthcheck: it builds `tarantino-worker` from `worker/target/worker-1.0-SNAPSHOT.jar` and `tarantino-control` from the `control` jar. `bench/Dockerfile` builds `tarantino-bench` on the same base, with the `bench` and `checks` jars, `openssh-client` and `git`. `cluster/gateway/Dockerfile` builds `tarantino-gateway`, nginx plus consul-template, and `cluster/corpus/Dockerfile` builds `tarantino-corpus`, the corpus mirror on `busybox`. `mongo:7.0`, `hashicorp/consul` and `alpine/git` are used as published, and `busybox` as the corpus image's base, all with pinned versions, never `latest`. CI builds our images for `linux/amd64` and `linux/arm64` and pushes them to Docker Hub, public, as `querytarantino/<image>:<commit>`, with the full commit SHA: `.github/workflows/images.yml` on every push to `dev` and `main`, and `corpus.yml` only when `workload/corpus.sha256` changes, tagged with the first 12 hex digits of its SHA-256. No image for the lab is built on a laptop, which may have another architecture.

**Sessions.** The lab keeps nothing between sessions, so each one starts from nothing. The operator machine needs Bash, `curl`, SSH and Docker, which every lab computer has, and the nodes need Docker and an SSH server:

```bash
curl -fsSLO https://raw.githubusercontent.com/Query-Tarantino/stage_3/<commit>/cluster/session.sh
bash session.sh start <commit> <host of n1> <host of n2> <host of n3> <host of n4>
```

- `session.sh start` clones the repository at `<commit>` into `~/tarantino/stage_3`, with `git` or, on a computer without it, the `alpine/git` image, and goes on from that copy. Where key access over SSH to a node fails, it installs a key with `ssh-copy-id`, which asks the member for their password once per node.
- It checks every computer over SSH and refuses one whose CPU model, cores or RAM differ from `n1`'s, whose RAM is below four times `TARANTINO_WORKER_HEAP`, or with less than 20 GiB free for Docker; another free computer takes its place. Where `docker compose` is missing, it installs the Compose binary pinned in `session.sh` in `~/.docker/cli-plugins/`, which needs no root. It records whether Docker runs rootless.
- It writes `cluster/inventory.env` from the hosts it was given: `TARANTINO_NODES`, and for each node `TARANTINO_ADDRESS_<node>` and `TARANTINO_INTERFACE_<node>`, the interface of its route to the operator machine.
- `cluster/images.sh <commit>` pulls every image once, on the operator machine, and loads it on every node with `docker save | gzip | ssh <node> 'gunzip | docker load'`. The nodes never pull: the whole lab reaches Docker Hub from one address, and one pull per image and session keeps it under the anonymous limit. If Docker Hub refuses a pull anyway, the operator logs in with the team's read-only token and runs `session.sh start` again.
- `cluster/sync-mirror.sh` fills the `mirror` volume of every node from `tarantino-corpus` and checks it there against `workload/corpus.sha256`.
- Last, `bench network` writes the session's first run, `<…>-lab-network-<commit>` (§9). `session.sh` writes the `session_id`, the start instant as `YYYYMMDD-HHMMSS`, and that `run_id` to `~/tarantino/session.env` on the operator machine, and every manifest of the session copies them, with `cluster/inventory.env` and the Docker mode.
- On the operator machine, `cluster/bench.sh` and `cluster/checks.sh` run the `bench` and `checks` jars from `tarantino-bench`, with host networking, the clone mounted at `/repo`, `~/.ssh` read-only and the operator's user id, so a run lands in `benchmarks/runs/` owned by the operator.
- `session.sh end` runs `cluster/teardown.sh`, commits the session's runs on the branch `runs/<session_id>`, from `<commit>`, with the name and email the operator gives, and pushes it with a GitHub token the operator types and nothing stores; then it logs out of Docker Hub. A pull request from that branch to `dev` brings the runs in (§9). A run not pushed before the session ends is lost: the lab erases it.

**Sessions from the desktop service.** On a group of §14.3, `integration-test.session-start` on the operator machine replaces `session.sh start`. There is nothing to clone or to grant over SSH: every computer runs the package, and each node seat brings up its own images and mirror (§14.4). It asks every node seat, through the peer API, for `deployment.node-facts` (§14.7) and refuses the same computers `session.sh` refused, naming each one to replace. The group needs `n1` to `n4` and may have `n5` and `n6`, with no free seat before a taken one. Then it writes `cluster/inventory.env` of the checkout from the members' addresses and interfaces, and `TARANTINO_HOME/session.env` with `SESSION_ID`, the start instant in UTC, and `DOCKER_ROOTLESS`. It opens the `lab-network` run, adds its `LAB_NETWORK_RUN_ID` and measures it with `bench network`, whose two ends run on each node as the node operations `integration-test.network-server` and `network-client`. `integration-test.session-end <name> <email>` tears the group down, writes `TARANTINO_HOME/runs-<session_id>.zip` with all of `benchmarks/runs`, and, from a clone, commits them on `runs/<session_id>` through a separate index, so the checkout's branch and files stay as they are. It pushes that branch with git's own credentials, and a job never carries a token; when the push fails, it says the command to run. A package has no git, so its archive goes into `benchmarks/runs/` of a clone at the package's commit and is committed there. Both files are deleted, so no later run belongs to the session.

**One Compose file for every node.** `cluster/compose.node.yml` holds every process a node can run, each under a profile: `worker`, `worker2`, `control`, `mongo`, `consul-server`, `consul-client` and `gateway`. `cluster/deploy.sh <design> <configuration>` computes the profiles of each node from the tables below and starts them over SSH with that node's environment.

| Process | Nodes | Ports on the lab network |
| --- | --- | --- |
| `worker` | The first `k` nodes in configuration `W<k>` (§9) | 7000 HTTP, 5701 Hazelcast |
| `worker2` | `n1` and `n2`, only in `W2P4` | 7010 HTTP, 5702 Hazelcast |
| `control` | `n1`, `n2`, `n3` | 7004 |
| `mongo` | `n1`, `n2`, `n3` | 27017 |
| `consul-server` | `n1`, `n2`, `n3` | 8500 HTTP, 8300 to 8302 |
| `consul-client` | The other nodes | 8500 on `localhost` only, 8301 |
| `gateway` | `n1`, `n2` | `TARANTINO_PUBLIC_PORT`, 80, public; 8081 operations |
| `tarantino-bench` (`network-server`) | Each node, only during `bench network` (§9) | 7099 |

MongoDB, Consul, `control` and the gateways stay on the same nodes in every configuration: only the nodes that run a worker change, so a scaling result never mixes in a change of the supporting infrastructure.

| File | Holds |
| --- | --- |
| `cluster/inventory.env` | Written by `session.sh start` for one session, and not versioned: `TARANTINO_NODES`, the node names in order, and for each node `TARANTINO_ADDRESS_<node>`, its lab address, and `TARANTINO_INTERFACE_<node>`, the network interface that holds it |
| `cluster/resources.env` | `TARANTINO_WORKER_HEAP`, the heap of every worker, and `TARANTINO_PUBLIC_PORT` (§4.7), written once in F0 and the same in every session |
| `cluster/designs/local.env`, `cluster/designs/grid.env` | `TARANTINO_INDEX_DESIGN` and the variables that only that design reads (§4.7): the separate deployment configurations of the compared designs (PDF §6.2) |
| `cluster/configurations/<configuration>.env` | `TARANTINO_WORKER_NODES`, how many nodes run a worker, and `TARANTINO_WORKERS_PER_NODE` |
| `cluster/timing.env` | The timing of §4.7 used on the cluster, the same for every process |
| `cluster/deployment.env` | Written by `cluster/deploy.sh <design> <configuration>` and deleted by `cluster/teardown.sh`, not versioned: `DESIGN`, `CONFIGURATION` and any variant `TARANTINO_*` variables passed to `deploy.sh`; `cluster/bench.sh` and `cluster/checks.sh` read it alongside `cluster/designs/<design>.env`, `cluster/timing.env`, `cluster/resources.env` and `cluster/inventory.env` to pass the active deployment's variables and addresses to tools |

- `deploy.sh` derives, for every node of the inventory and whatever the configuration, the environment of each process the node can run: `TARANTINO_INDEX_DESIGN` (for `control` as well as every worker, because `control-n1` starts first and creates the `current` pointer with its design, §5.1); `TARANTINO_NODE`; `TARANTINO_WORKER_ID`; `TARANTINO_ADVERTISE_HOST`, the node's lab address; `TARANTINO_HAZELCAST`, port 5701 of every node and 5702 of `n1` and `n2`, so that a worker started later still joins; and `TARANTINO_MONGO_URI=mongodb://<n1>:27017,<n2>:27017,<n3>:27017/tarantino?replicaSet=tarantino-rs&w=majority&readPreference=primary`. It writes them, with the profiles the configuration starts there, to `~/tarantino/node.env` on each node, and `restore-node.sh` and `start-process.sh` (§8.3) start processes from that file. Nothing node-specific is written by hand.
- `deploy.sh` starts the processes in this order and waits for each step: the three `mongo`, then `cluster/mongo/init-replica-set.js`; Consul, until it has a leader; `control` on `n1`; the workers of the configuration; then, once `control-n1` holds the leadership, `control` on `n2` and `n3`; the gateways. The workers start before `control-n1` leads because `control` waits for Hazelcast before it takes the leadership, and Hazelcast's members are the workers (§4.2). It exits 0 when every worker of the configuration is alive in `GET /control/workers`, and 1 if one still is not after 300 s. So `control-n1` is the leader of every run that does not stop `n1`, and every fault scenario knows where the leader is.
- A fresh deployment starts with `cluster/teardown.sh`, which stops every process and deletes the volumes of every node: MongoDB data, datalakes and Consul data. A design never starts over the data of the other, and `index_state.current.design` (§4.3) refuses it if someone tries.
- `cluster/mongo/init-replica-set.js` initiates `tarantino-rs` with `n1` at priority 2, so the primary is on `n1` whenever `n1` is up and the fault scenarios of §8.3 know which member they stop. It waits until `n1` is the primary, or, with `TARANTINO_ACCEPT_ELECTED_PRIMARY=true`, until any member is: a group that enrolls computer by computer (§14.3) starts its members in no order, and `n1` takes the primary over once it is in step.
- Volumes of a node: `datalake` at `/data/datalake` in its workers, `mongo-data`, `consul-data`, `./workload` read-only at `/app/workload`, and `mirror`, the corpus, read-only at `/data/mirror`, filled once per session by `cluster/sync-mirror.sh` and checked there against `workload/corpus.sha256`.
- Every JVM gets `JAVA_TOOL_OPTIONS`: `-Xmx<TARANTINO_WORKER_HEAP> -XX:+ExitOnOutOfMemoryError` for a worker and `-Xmx256m -XX:+ExitOnOutOfMemoryError` for `control`, recorded in `manifest.json`. `TARANTINO_WORKER_HEAP` is a quarter of the RAM of the smallest node, rounded down to a whole GiB and never below 2 GiB; F0 writes it in `cluster/resources.env`, and it is the same for every worker in every design, configuration and session. The development stack uses 2 GiB. A JVM that runs out of memory exits, and so does a process whose worker thread or periodic task dies with anything the task does not handle itself; `WorkerThreads`, in `common`, starts and wraps them. Otherwise `/health` would keep answering `UP` with no work behind it.
- Healthchecks: `curl -fsS http://localhost:<port>/health` for `worker` and `control`, and `mongosh --quiet --eval "db.adminCommand('ping')"` for `mongo`.
- Startup: each process opens its HTTP port first and retries MongoDB and Hazelcast without limit. Until they answer, `/health` answers `503`, no role starts and nothing is registered in Consul, so no process depends on the order in which the nodes start; `deploy.sh` keeps its order only so that `control-n1` leads. If anything else fails while it starts, such as reading `stopwords.txt`, it exits with code 1.
- Processes do not restart on their own (`restart: "no"`): the fault tests decide when each one comes back.
- `cluster/status.sh` prints, for every node, its containers, the members of the Hazelcast cluster, the replica set and Consul, and the worker registry with each worker's node and roles: the picture of “which instance runs on which host” that the report and the video show.
- `cluster/e2e.sh <design>` checks a session end to end: it deploys the design at `W4` with tranche 1, waits until it is published and every instance is ready, and runs `bench placement`, `checks equivalence workload/expected/tranche1-queries.json`, `bench integrity` and the functional checks, one `PASS` or `FAIL` each, in a run `e2e-<design>` opened after the deployment, so that its manifest records it. It measures nothing: it is the check that the system works on the lab before anything else runs there.
- `cluster/collect.sh <run dir>` copies from every node the logs of each process (`docker compose logs --no-color --timestamps`) and the gateway logs into the run. The resource samples are recorded from the operator machine by `bench record` (§9).

**Development stack.** `docker-compose.dev.yml` runs on one machine a single-member replica set, one Consul server, `control`, the gateway on ports 8080 and 8081 and the `worker` service, scaled with `--scale worker=3`; each worker container gets its own anonymous datalake volume and uses its hostname as `TARANTINO_NODE`. There `TARANTINO_ADVERTISE_HOST` keeps its default, the container's own address, and every worker and `control` register with the single Consul server, `TARANTINO_CONSUL=http://consul:8500`. `bench` runs there under the `tools` profile, as in Stage 2. It produces no result of §9 except the runs of `queue-take` and `local-comparison`, which say they come from one computer.

## 3. Code

- Hexagonal architecture as in Stages 1 and 2: `model`, `ports`, `adapters` and `commands`, wired through constructors by a factory per module, without injection frameworks.
- `model` and `commands` do not import Javalin, the Mongo driver, `org.bson`, Hazelcast, Consul or HTTP clients.
- Each service defines its ports in its `ports` package. `common` defines no ports, except the `Role` contract every service implements (§13).
- The two index designs are adapters of the same ports: `IndexWriter` in `indexer`, and `PostingsReader`, `MetadataReader` and `PublishedBatches` in `query`. `IndexBatchCommand` and `SearchCommand` are the same in both designs and never ask which one is running; only the factories read `TARANTINO_INDEX_DESIGN`.
- Mongo filters and pipelines live only in `adapters`. The writes used by several modules are in `common` (§5.1); the rest, in the Mongo adapter of the module that performs them.
- `services/crawler`, `services/indexer` and `services/query` are libraries without a `main`: each exposes one `Role` and its routes, and `worker` is the only module that starts them. `services/control` keeps its own `main`.
- Immutable records for messages, responses and the index state of `query`; no `synchronized` and no locks on the `query` read path.
- Javalin handlers only validate, write state and enqueue: they never download or index.
- SOLID and KISS: no MongoDB transactions, no broker besides Hazelcast and no layers that a second use does not call for. The take of §4.2 is a Hazelcast transaction on the queues only.

## 4. Shared contracts

### 4.1 Formats

- snake_case JSON in the API, in Mongo and in Hazelcast.
- ISO-8601 UTC dates with `Z`, like `2026-10-21T10:05:00Z`; they may carry a fraction of a second. In Mongo they are `Date`.
- `book_id` is a positive integer (`Int32` in Mongo). `batch_id` is an `ObjectId`, which travels in JSON as its 24 hexadecimal characters.
- There is a single `ObjectMapper`, the one in `TarantinoJson` in `common`: Jackson with `JavaTimeModule`, snake_case, dates as text and unknown fields ignored.

### 4.2 Hazelcast

Every worker embeds a Hazelcast member of the cluster `tarantino`, on port 5701, or 5702 for a second worker on its node. Members find each other through the address list in `TARANTINO_HAZELCAST`, with TCP/IP join and no multicast, and each one announces `TARANTINO_ADVERTISE_HOST` as its public address. Partition groups are `HOST_AWARE`, so a backup is never on the same node as its owner when the cluster spans two nodes or more, also when a node runs two workers; with every member on one node, Hazelcast keeps the backups on that node. Each member carries its `worker_id` and `node` as member attributes. `control` and `bench` connect as clients and hold no data. The names are in `MessagingContracts` and `GridContracts`, the cluster in `HazelcastContracts` and the records in `common`.

| Name | Type | Content | Written by | Read by |
| --- | --- | --- | --- | --- |
| `books-to-download` | Queue | `BookTask` | `control` (seeding, missing messages and expired downloads), `POST /ingest/{book_id}` and the role `crawler` when retrying a failed download | The download workers of the role `crawler` |
| `books-to-index` | Queue | `BookTask` | The role `crawler` after a complete download, `POST /index/update/{book_id}` and `control` (missing messages, released books and reindexing) | The role `indexer`, in batches, with polls inside one transaction of the take (below) |
| `published-batches` | Topic | `BatchPublished` | The role `indexer`, when publishing a batch | The role `query` of every worker |
| `postings-g<n>` | Map, design `grid` | `PostingKey` → `PostingSegment` | The role `indexer` | `TermPostingsTask`, on the member that owns the term |
| `metadata-g<n>` | Map, design `grid` | `book_id` → `GridBookMetadata` | The role `indexer` | The role `query` |
| `tarantino-query` | Executor, design `grid` | `TermPostingsTask`, `IndexMemoryTask` | Submitted by the role `query`, and by `GET /index/status` on any worker | `TermPostingsTask` on the member that owns each term; `IndexMemoryTask` on every member |

| Record | Content |
| --- | --- |
| `BookTask(int bookId, Instant enqueuedAt)` | `{"book_id": 1342, "enqueued_at": "2026-11-21T10:05:00Z"}` |
| `BatchPublished(String batchId, int generation, int bookCount, Instant publishedAt)` | `{"batch_id": "6716f0c2a1b2c3d4e5f60718", "generation": 1, "book_count": 100, "published_at": "2026-11-21T10:06:00Z"}` |
| `PostingKey(String term, String batchId)` | Key of one term in one batch. Its partition is chosen by `term` alone, so every batch of a term lives on the same member |
| `PostingSegment(int[] bookIds, int[] tfs)` | The books of the batch that contain the term, ascending, and each `tf` at the same position: a `postings_g<n>` document without its key |
| `GridBookMetadata(int bookId, String title, String author, List<String> authorTerms, List<String> languages, List<String> languageNames, Integer year, Integer originalYear)` | The fields of a `metadata_g<n>` document (§4.3) |
| `TermPostingsTask(int generation, String term, List<String> batchIds, String requestId, boolean trace)` | Runs on the member that owns `term`, submitted with `submitToKeyOwner(task, term)`: it builds the keys of `term` in those batches, reads them with one `getAll` on `postings-g<generation>`, where they all live in that member's partition, and returns them as one result |
| `TermPostingsResult(String term, int[] bookIds, int[] tfs, String worker, String node, long tookMicros)` | What the task returns: the arrays of every segment it found, concatenated in the order of `batchIds`, and the worker and node that ran it. A book appears once, because it is in one published batch per generation (§5.2) |
| `IndexMemoryTask(int generation)` | Runs on every member, submitted with `submitToAllMembers` on `tarantino-query`: it reads that member's `LocalMapStats` of `postings-g<generation>` and `metadata-g<generation>` and returns one result. `GET /index/status` adds the results up into `index_size_mb` (§6.5) |
| `IndexMemoryResult(String worker, String node, long ownedBytes, long backupBytes)` | The owned and the backup entry memory cost of both maps on that member, in bytes, and the worker and node it is |

- Queues and the topic carry `TarantinoJson` JSON as text, as in Stage 2. `PostingKey`, `PostingSegment` and `GridBookMetadata` use Hazelcast's compact serialization, with one explicit serializer per type; `TermPostingsTask`, `TermPostingsResult`, `IndexMemoryTask` and `IndexMemoryResult` are `IdentifiedDataSerializable`, from one factory. `common` registers all of them in every member and client. `PostingKey` implements `PartitionAware` and returns `term` as its partition key.
- Compact fields keep the snake_case names of §4.1: `PostingKey` writes `term` and `batch_id`, `PostingSegment` `book_ids` and `tfs`, and `GridBookMetadata` `book_id`, `title`, `author`, `author_terms`, `languages`, `language_names`, `year` and `original_year`. A predicate names a key field as written, so step 5 of §5.3 removes a batch with `__key.batch_id = B`.
- Each queue keeps one synchronous backup on another member. The maps keep `TARANTINO_GRID_BACKUPS` synchronous backups and no asynchronous ones, have no secondary indexes, because their only query, step 5 of §5.3, is rare and may scan, and are not persisted anywhere: what the grid loses is rebuilt from the documents (§11.3).
- Every worker is a data member whatever its roles: a worker without the role `query` still stores partitions of the grid, and one without `indexer` still receives writes. A copy of the data is not a process that answers queries (PDF §2.1), and §9 reports both separately.
- A member that sends no heartbeat for `TARANTINO_HAZELCAST_FAILURE_SECONDS` is suspected and removed from the cluster; its partitions are served from their backups and new backups are made on the members that are left. `HazelcastMembers` sets `hazelcast.heartbeat.failuredetector.type=deadline`, `hazelcast.max.no.heartbeat.seconds=TARANTINO_HAZELCAST_FAILURE_SECONDS` and `hazelcast.heartbeat.interval.seconds=2` (instead of Hazelcast's 5 s default), while keeping `hazelcast.operation.call.timeout.millis` at its 60 s default so global writes and migrations are not prematurely aborted; effective eviction, backup-readiness and in-flight `getAll` behavior are verified empirically in F2/F3 (§11.3).
- The members of a node removed while it was frozen (`docker pause`, §8.2 row 10 and `F1p-one-node-paused`) come back as a cluster of their own, and only rejoin the others through Hazelcast's split-brain merge. `HazelcastMembers` sets `hazelcast.merge.first.run.delay.seconds` and `hazelcast.merge.next.run.delay.seconds` to `TARANTINO_HAZELCAST_FAILURE_SECONDS` (instead of Hazelcast's 300 s and 120 s), so the smaller cluster looks for the larger one that often and its members join it. What it held goes in by Hazelcast's default `PutIfAbsentMergePolicy`: only where the larger cluster does not have it, so wherever both have the data, a map key or a queue that is not empty, the larger cluster's wins and the smaller one's is dropped. In the maps that loses nothing, because a key always holds the same entry, as writing a batch twice gives the same entries; in the queues it can drop messages, and step 4 of §5.3 enqueues their books again.
- Hazelcast is not the source of truth: a message can be lost or repeated, and no ordering is assumed.
- A message is acknowledged by the claim in Mongo. If the conditional write does not match, the message is a duplicate or stale and is simply dropped.
- A worker takes its messages inside a Hazelcast transaction and commits it when it acknowledges them, after the job, whether the job succeeded or failed: `TARANTINO_QUEUE_TAKE=transactional`, what the Stage 2 report promised for Stage 3 (its §7.3). If the worker dies first, Hazelcast rolls the transaction back when it removes the member and usually gives the messages back to their queue, but not always (§9); step 4 of §5.3 enqueues the books whose messages did not come back. A job that outlasts `TARANTINO_TAKE_TIMEOUT_SECONDS` cannot commit: the worker rolls its take back, the messages come back, and the claim drops those of books already claimed. A worker that hangs keeps its messages until it dies, and step 4 covers its books meanwhile. A message that comes back for a book already claimed is dropped by the claim, like any duplicate. A transactional queue has no `drainTo`, so an indexer fills its batch with polls inside one transaction. Offers stay outside any transaction.
- `plain`, Stage 2's take, is kept only to measure the difference (§9): with it, the messages a stopped worker had taken are lost until `control` enqueues those books again (§5.3, step 4), which stays as the safety net with either take.
- `BookTask.enqueued_at` is the producer's time (`Instant.now()`) and is only used to measure queue wait (§4.8). Requeueing uses `book_states.enqueued_at`, which is written with `$$NOW` (§5.3).
- `BatchPublished` copies the batch as “Publish a batch” left it (§5.1): `book_count` is the size of its `book_ids`, at least 1, and `published_at` is its `published_at`.
- If enqueuing fails after writing to Mongo, the book stays in its state and `control` enqueues it again (§5.3).
- A lost `BatchPublished` does not matter: every role `query` refreshes every `TARANTINO_SNAPSHOT_SECONDS`. Generation switches are not announced.
- In design `local` the cluster only carries the two queues and the topic: the maps and the executor are never created.

### 4.3 Mongo collections

The database is the one in the path of `TARANTINO_MONGO_URI`, or `tarantino`. `book_states`, `index_state`, `workers` and `cluster_state` are single collections. `batches_g<n>` carries its generation suffix in both designs. `metadata_g<n>` and `postings_g<n>` exist only in design `local`, where they are the versioned copies that every search instance loads (§11.2). The names always come from `common`. Every write uses write concern `majority`, and every read goes to the primary, so whatever reads a batch as `PUBLISHED` also finds everything the batch wrote.

**`book_states`**: one document per book.

| Field | Type | Content |
| --- | --- | --- |
| `_id` | Int32 | `book_id` |
| `status` | String | Book state (§4.5) |
| `attempts` | Int32 | Downloads started |
| `claim_id` | String | Lease UUID; only in `DOWNLOADING` |
| `owner` | String | `worker_id` of the worker downloading it; only in `DOWNLOADING` |
| `lease_until` | Date | Lease end; only in `DOWNLOADING` |
| `locations` | [String] | Nodes that hold its header and body, the downloader's first (§4.6); absent until `DOWNLOADED` |
| `sha256` | String | Digest of the stored document (§4.6); absent until `DOWNLOADED` |
| `bytes` | Int32 | UTF-8 bytes of its header plus its body; absent until `DOWNLOADED` |
| `batch_id` | ObjectId | Batch that claimed it; only in `INDEXING` and `PUBLISHED` |
| `generation` | Int32 | Generation of the last batch that claimed it; absent until then |
| `last_error` | String or null | Last error (§4.5), also while the book is retried; `null` after a successful download and when a `FAILED` book is retried |
| `enqueued_at` | Date | Last time it was put on a queue, with `$$NOW` |
| `downloaded_at`, `published_at` | Date | When it last reached that state; absent until then |
| `updated_at` | Date | Last write |

**`metadata_g<n>`**: one document per book.

| Field | Type | Content |
| --- | --- | --- |
| `_id` | Int32 | `book_id` |
| `title` | String or null | `Title:` from the header |
| `author` | String or null | `Author:` as it comes |
| `author_terms` | [String] | Author words through the tokenizer, without repeats |
| `languages` | [String] | ISO 639-1 codes, in header order; a name without a code does not appear here |
| `language_names` | [String] | Names as they come (`English`), including those without a code |
| `year` | Int32 or null | Year from `Release date:`, never confused with the number in `[eBook #1342]` |
| `original_year` | Int32 or null | Year from `Original publication:` |

**`postings_g<n>`**: one document per term and batch. The field is called `term`, as in Stage 1, never `word`.

| Field | Type | Content |
| --- | --- | --- |
| `_id` | ObjectId | Automatic |
| `term` | String | Tokenizer term |
| `batch_id` | ObjectId | Batch that wrote it |
| `book_ids` | [Int32] | Books of the batch that contain the term, ascending |
| `tfs` | [Int32] | Term frequency in each book, at the same position as in `book_ids` |

**`batches_g<n>`**: one document per batch, in both designs.

| Field | Type | Content |
| --- | --- | --- |
| `_id` | ObjectId | `batch_id`, created by the indexer |
| `status` | String | Batch state (§4.5) |
| `claim_id` | String | UUID of the indexer's lease |
| `owner` | String | `worker_id` of the worker writing it |
| `lease_until` | Date | Lease end; only in `WRITING` |
| `book_ids` | [Int32] | Empty in `WRITING`; once published, the final books, ascending and at least one |
| `term_count` | Int32 | Terms the batch wrote, one segment each; set when it is published |
| `posting_count` | Int32 | Pairs of term and book the batch wrote; set when it is published |
| `opened_at`, `published_at`, `abandoned_at` | Date | When it reached that state; absent until then |

**`index_state`**: two documents.

| `_id` | Fields | Content |
| --- | --- | --- |
| `"current"` | `generation` Int32, `switched_at` Date, `design` String, `degraded_at` Date or null | Generation served by `query`. It starts at 1, and the first process of a deployment creates it with “Create the pointer”, which also records the index design of the deployment. `degraded_at` is only set in design `grid`, when a member finds the index of that generation incomplete (§11.3) |
| `"rebuild"` | `target_generation` Int32, `status` String, `requested_at` Date, `switched_at` Date or null | Rebuild in progress, or the last one finished; `switched_at` is `null` while `RUNNING` |

**`workers`**: one document per worker that ever registered (§13).

| Field | Type | Content |
| --- | --- | --- |
| `_id` | String | `worker_id`: `<node>-w<k>`, as in `n3-w1` |
| `node` | String | The physical computer it runs on |
| `host`, `port` | String, Int32 | Address other workers and `bench` use to reach its HTTP port |
| `design` | String | Its `TARANTINO_INDEX_DESIGN` |
| `roles_assigned` | [String] | Roles it must run: `TARANTINO_ROLES` at its first registration, and afterwards only what “Assign roles” writes |
| `assignment` | Int32 | How many assignments it has had, starting at 1 |
| `roles_active` | [String] | Roles it reports as running |
| `threads` | Document | Its thread counts, as in `{"http": 250, "downloads": 8, "index": 1, "grid_executor": 8}` |
| `commit` | String | Short git commit of its jar |
| `started_at`, `assigned_at`, `heartbeat_at` | Date | When this process registered, when its roles were last assigned and its last heartbeat, all with `$$NOW` |

A worker is alive while its `heartbeat_at` is newer than `$$NOW − TARANTINO_WORKER_TIMEOUT_SECONDS`, and a node is alive while one of its workers is. Documents of workers that stopped are kept: they are the record of who ran where.

**`cluster_state`**: one document.

| `_id` | Fields | Content |
| --- | --- | --- |
| `"control-leader"` | `holder` String, `term` Int32, `lease_until` Date | The `control` instance that reconciles, `control-<node>`, how many times the leadership has changed hands, and the end of its lease (§5.3). `holder` is absent until the first take, `term` starts at 0 and `lease_until` starts at the creation time, so the lease starts expired; if the document is deleted, it is created again and `term` starts over from 0 |

### 4.4 Indexes

Each process ensures at startup the indexes of the collections it uses, and the indexer ensures those of a generation before its first write to it. The indexes of `postings_g<n>` are only created in design `local`, and `metadata_g<n>` is only read by `_id`. The definitions are in `common` and `createIndex` is idempotent.

| Collection | Index | Purpose |
| --- | --- | --- |
| `book_states` | `{status: 1, enqueued_at: 1}` | Lost messages and `GET /ingest/list` |
| `book_states` | `{status: 1, lease_until: 1}` | Downloads with an expired lease |
| `book_states` | `{batch_id: 1}` | Books of a batch when publishing or releasing it |
| `book_states` | `{generation: 1, status: 1}` | Reindexing and books pending in a rebuild |
| `postings_g<n>` | `{term: 1, batch_id: 1}`, unique | Indexer upserts, design `local` |
| `postings_g<n>` | `{batch_id: 1}` | Loading a batch into a local copy, and deleting the postings of an abandoned batch, design `local` |
| `batches_g<n>` | `{status: 1, lease_until: 1}` | Published batches and expired batches |
| `index_state` | `_id` only | |
| `book_states` | `{locations: 1, status: 1}`, multikey | Documents of a node, for the repair and the integrity check |
| `workers` | `{node: 1}` | Workers of a node |
| `workers` | `{heartbeat_at: 1}` | Alive workers |
| `cluster_state` | `_id` only | |

### 4.5 States and codes

They are written in uppercase and only these. In Java they are `common` enums, and in Mongo and JSON they travel as their name.

| Book (`book_states.status`) | Meaning | Written by |
| --- | --- | --- |
| `QUEUED` | Waiting in `books-to-download` | `control` when seeding and when releasing an expired download; `POST /ingest`; `crawler` when retrying a failed download |
| `DOWNLOADING` | Claimed by a `crawler` worker | `crawler` |
| `DOWNLOADED` | On every node of its `locations`, waiting for a batch | `crawler`; `indexer` when releasing a book it could not read; `control` when releasing a batch's books or reindexing |
| `INDEXING` | Claimed by a `WRITING` batch | `indexer` |
| `PUBLISHED` | Searchable in its batch's generation | `indexer`; `control` when completing a publication |
| `FAILED` | No more retries; the reason is in `last_error` | `crawler`, `indexer` or `control` |

| Batch (`batches_g<n>.status`) | Meaning | Written by |
| --- | --- | --- |
| `WRITING` | The indexer is writing its metadata and postings | `indexer`, when opening it |
| `PUBLISHED` | Visible to `query`; never changes again | `indexer`, with its lease alive |
| `ABANDONED` | Its lease expired; it will never be seen | `control` |

The rebuild (`index_state.rebuild.status`) only has `RUNNING`, written by `POST /index/rebuild`, and `DONE`, written by `control`.

| `last_error` (`BookErrorCode`) | Written by | What happens |
| --- | --- | --- |
| `NOT_FOUND` | `crawler` | Gutenberg or the mirror does not have the book: `FAILED` without retries |
| `MISSING_MARKERS` | `crawler` | The text lacks the start and end markers: `FAILED` without retries |
| `NETWORK_ERROR` | `crawler` | The network or the mirror read failed: `QUEUED` up to `TARANTINO_MAX_ATTEMPTS` |
| `STORAGE_ERROR` | `crawler` | Writing to the datalake failed: `QUEUED` up to `TARANTINO_MAX_ATTEMPTS` |
| `LEASE_EXPIRED` | `control` | A download lease expired: `QUEUED`, or `FAILED` if `TARANTINO_MAX_ATTEMPTS` were already used |
| `NOT_IN_DATALAKE` | `indexer` | Every node of its `locations` is alive and answered, and none served a copy with the right digest: `FAILED`; `POST /ingest` retries it |
| `DOCUMENT_UNAVAILABLE` | `indexer` | No copy could be read and some node of its `locations` is not alive or gave no `200` or `404` in time: the book goes back to `DOWNLOADED` without failing and `control` enqueues it again (§4.6) |

| Error `code` (`ProblemCode`) | HTTP | When |
| --- | --- | --- |
| `MISSING_PARAMETER` | 400 | `q` is missing or blank |
| `INVALID_PARAMETER` | 400 | A malformed or out-of-range parameter, id or body |
| `BOOK_NOT_FOUND` | 404 | The book is not in `book_states`, in `query` it is not in the index state, or an internal route does not have it on its node |
| `WORKER_NOT_FOUND` | 404 | `PUT /control/workers/{worker_id}/roles` for a worker that never registered |
| `NOT_DOWNLOADED` | 409 | `POST /index/update` for a book that is not downloaded |
| `NOT_READY` | 503 | A search route on a worker whose role `query` is not active or not ready (§12.2) |
| `DEPENDENCY_UNAVAILABLE` | 503 | Mongo or Hazelcast do not answer, the generation pointer does not exist yet, another worker did not acknowledge a document, this node could not write a document to its datalake, or the gateway finds no instance (§6.6) |
| `NOT_A_MEMBER` | 403 | The desktop service's peer API, for a computer that is not in the group or whose `machine_key` is wrong (§14.4) |
| `SEAT_TAKEN` | 409 | A seat another computer already holds, or a computer that already holds another one (§14.3) |
| `GROUP_BUSY` | 409 | An operation that changes a group's deployment while another one holds its lock (§14.2) |

### 4.6 Datalake and documents

- Each node has its own datalake, at `TARANTINO_DATALAKE`, with the Stage 1 `batch` layout: `<root>/<book_id / 1000>/<book_id>.header.txt` and `<book_id>.body.txt`, with integer division. The paths come from `DatalakePaths`, in `common`. Two workers on one node share it.
- Each file is written to `<final name>.<uuid>.tmp`, in the same directory, and renamed with `Files.move(tmp, final, ATOMIC_MOVE)`, which replaces any existing file. Header first and body second.
- A book is on a node when its final header and body exist there. A header without a body is a write that did not finish: it does not count and is overwritten.
- **Digest.** A document's `sha256` is the SHA-256, in lowercase hexadecimal, of the UTF-8 bytes of its header followed by those of its body. `workload/documents.sha256` holds the expected digest of every book of the corpus, computed once from the mirror by `bench corpus documents` with the crawler's own split, so the integrity check (§8.5) does not depend on what the cluster recorded.
- **Placement.** The worker that downloads a book stores it on its own node and on `min(TARANTINO_DOCUMENT_REPLICAS, alive nodes) − 1` others, the first ones of `Placement.order`: the other alive nodes in descending order of the SHA-256 of the UTF-8 text `<book_id>:<node>`, compared as lowercase hexadecimal strings. That order spreads the copies evenly and gives every worker and `control` the same answer. It sends each copy with `PUT /internal/documents/{book_id}` (§6.8) to an alive worker of that node, and the receiver checks the digest before its own atomic rename. A target that does not answer `201` within `TARANTINO_PEER_TIMEOUT_SECONDS` is replaced by the next node of the order.
- **Completion.** When the copies it needs are acknowledged, “Finish a download” (§5.1) records the nodes that hold the book in `locations`, the downloader's first, with the digest and the size. A book is `DOWNLOADED` only then: that is the completion point of ingestion (§9), and only after it does the book get its `BookTask` in `books-to-index`. If every alive node of the order was tried and fewer acknowledged than needed, the download fails with `STORAGE_ERROR` (§4.5) and is retried like any other.
- **Reading.** A worker reads a book from its own node when the node is in `locations`, and otherwise from the alive nodes of `locations` in their order, with `GET /internal/documents/{book_id}`. Every copy it reads, its own included, must have the digest in `book_states.sha256`; a copy that does not, or a node that does not answer, is skipped for the next one. A node whose workers cannot be reached, by a refused connection or no answer within `TARANTINO_PEER_TIMEOUT_SECONDS`, is not asked again for `TARANTINO_WORKER_TIMEOUT_SECONDS`, so a frozen node costs one timeout and not one per book; meanwhile it counts as not answering. It keeps no copy of what it fetched.
- **Unavailable is not lost.** When no copy can be read, the book is `NOT_IN_DATALAKE` only if every node of its `locations` is alive and answered, its own node by reading its files and the others with `200` or `404`, and none had a copy with the right digest. Otherwise, when some node of its `locations` is not alive, or is alive and gave no `200` or `404` within `TARANTINO_PEER_TIMEOUT_SECONDS` (a refused connection, an error status or no answer), the book is temporarily inaccessible: the indexer gives it back with “Release an unreadable book” and `DOCUMENT_UNAVAILABLE`, and it is indexed once a node returns or the repair has made another copy. The same split makes a book `inaccessible` or `lost` in §8.5.
- **Repair.** The `control` leader gives another copy to each book that has had fewer than `min(TARANTINO_DOCUMENT_REPLICAS, alive nodes)` copies on alive nodes for `TARANTINO_REPAIR_SECONDS` (§5.3, step 8). A location on a node that stopped is kept: the node may come back with its files.
- A `.tmp` only exists while it is being written, because the whole book is in memory before saving. A `.tmp` whose `mtime` is older than `TARANTINO_TMP_MAX_AGE_SECONDS` is an orphan. Each worker deletes the orphans of its own node every `TARANTINO_CLEANUP_SECONDS`, comparing with its own clock, and nothing else is ever deleted from a datalake. `control` no longer does it, because it does not mount the datalakes.
- No datalake path is ever exposed through the public API.

### 4.7 Configuration

Every variable has a default that works on one machine, and `cluster/deploy.sh` sets the addresses of each node (§2.4). `TarantinoConfig`, in `common`, reads and validates every variable at startup, in the worker and in `control`. An invalid configuration stops the process with a message that names the variable.

| Variable | Default | Used by | Purpose |
| --- | --- | --- | --- |
| `TARANTINO_PORT` | 7000 and 7004 | All | HTTP port of `worker` and `control` |
| `TARANTINO_HTTP_THREADS` | Javalin's | All | Maximum request threads (8 to 250 in Javalin 6) |
| `TARANTINO_MONGO_URI` | `mongodb://localhost:27017` | All | MongoDB; on the cluster, the three members with `replicaSet=tarantino-rs&w=majority` |
| `TARANTINO_HAZELCAST` | `localhost:5701` | All | Addresses of the workers' Hazelcast members, comma-separated: the join list of a member and the address list of a client |
| `TARANTINO_HAZELCAST_CLUSTER` | `tarantino` | All | Cluster name |
| `TARANTINO_HAZELCAST_PORT` | 5701 | `worker` | Port of its embedded member |
| `TARANTINO_HAZELCAST_FAILURE_SECONDS` | 10 | `worker` | Seconds without a heartbeat after which a member is removed from the cluster |
| `TARANTINO_INDEX_DESIGN` | `local` | All | Index design (§11): `local` or `grid` |
| `TARANTINO_NODE` | The hostname | All | Name of the physical computer the process runs on |
| `TARANTINO_WORKER_ID` | `<TARANTINO_NODE>-w1` | `worker` | Its identity (§13) |
| `TARANTINO_ADVERTISE_HOST` | The IPv4 address of the process's host name | All | Address other nodes use to reach this process: its HTTP port, its Hazelcast member and its Consul registration |
| `TARANTINO_ROLES` | `crawler,indexer,query` | `worker` | Roles at its first registration (§13); it may be empty |
| `TARANTINO_WORKER_HEARTBEAT_SECONDS` | 2 | `worker` | How often it writes its heartbeat and reads its assignment |
| `TARANTINO_WORKER_TIMEOUT_SECONDS` | 10 | All | Age of `heartbeat_at` after which a worker is not alive |
| `TARANTINO_CONSUL` | None | `worker`, `control` | URL of the node's Consul agent, `http://localhost:8500` on the cluster; without it nothing is registered |
| `TARANTINO_CHECK_SECONDS` | 2 | `worker`, `control` | Interval of the Consul checks it registers (§12.1) |
| `TARANTINO_READY_MAX_LAG_SECONDS` | 25 | `worker` | How long a published batch may be missing from a search instance that still counts as ready (§12.2) |
| `TARANTINO_DATALAKE` | `datalake` | `worker` | Datalake root of the node |
| `TARANTINO_DOCUMENT_REPLICAS` | 2 | `worker`, `control` | Nodes that hold each book (§4.6) |
| `TARANTINO_PEER_TIMEOUT_SECONDS` | 5 | `worker`, `control`, `bench integrity` | Timeout of a request to another worker's internal routes |
| `TARANTINO_REPAIR_SECONDS` | 60 | `control` | Time a book stays under-replicated before the repair copies it |
| `TARANTINO_WORKLOAD` | `workload` | All | `workload/` directory: `stopwords.txt` and the id lists |
| `TARANTINO_MIRROR` | None | `worker`, `control` | Path of a local Gutenberg mirror (`<id>/pg<id>.txt`); without it, the role `crawler` downloads over HTTP |
| `TARANTINO_CANDIDATES` | `sample_ids.txt` | `control` | Books seeded by the leader: a file in `TARANTINO_WORKLOAD` with one id per line, `mirror` for every book in the local mirror, or `none`, which seeds nothing |
| `TARANTINO_PARALLEL_DOWNLOADS` | 8 | `worker` | Download workers of the role `crawler` |
| `TARANTINO_MAX_ATTEMPTS` | 3 | `worker`, `control` | Downloads of a book before `FAILED` |
| `TARANTINO_INDEX_BATCH` | 250 | `worker` | Books per batch (1 = book by book); 250, as the Stage 2 report chose (its §7.3) |
| `TARANTINO_QUEUE_TAKE` | `transactional` | `worker` | How a worker takes its messages: inside a Hazelcast transaction committed after the job, or `plain`, Stage 2's take, only for `queue-take` (§4.2, §9) |
| `TARANTINO_TAKE_TIMEOUT_SECONDS` | 120 | `worker` | Timeout of the take's transaction: Hazelcast gives back the messages of a worker that neither commits nor dies after it |
| `TARANTINO_BATCH_TIMEOUT_SECONDS` | 30 | `worker` | Maximum wait, from the first book, to close a batch |
| `TARANTINO_LEASE_SECONDS` | 60 | `worker`, `control` | Duration of a book or batch lease |
| `TARANTINO_HEARTBEAT_SECONDS` | 20 | `worker` | How often a book or batch lease is renewed |
| `TARANTINO_RECONCILE_SECONDS` | 30 | `control` | How often the leader reconciles |
| `TARANTINO_REQUEUE_SECONDS` | 120 | `control` | Age of `enqueued_at` after which a book whose message is missing is enqueued again |
| `TARANTINO_GC_SECONDS` | 600 | `control` | Wait before deleting what an `ABANDONED` batch wrote or an old generation |
| `TARANTINO_TMP_MAX_AGE_SECONDS` | 600 | `worker` | Age after which a `.tmp` is an orphan |
| `TARANTINO_CLEANUP_SECONDS` | 3600 | `worker` | How often it cleans the datalake of its node |
| `TARANTINO_SNAPSHOT_SECONDS` | 5 | `worker` | Periodic refresh of the index state of the role `query` |
| `TARANTINO_LEADER_LEASE_SECONDS` | 6 | `control` | Duration of the leader lease |
| `TARANTINO_LEADER_HEARTBEAT_SECONDS` | 2 | `control` | How often an instance renews the leadership or tries to take it |
| `TARANTINO_GRID_BACKUPS` | 1 | `worker`, design `grid` | Synchronous backups of each partition of the index maps |
| `TARANTINO_GRID_EXECUTOR_THREADS` | 8 | `worker`, design `grid` | Threads of the `tarantino-query` executor on each member |
| `TARANTINO_CORS_ORIGIN` | `*` | `worker` | Origin the search routes allow through CORS |
| `TARANTINO_CRASH_AT` | None | `worker` | Process-failure tests only: the `<role>:<point>` of §8.2 where the worker stops |

Besides every number being a positive integer, these are required:

- `TARANTINO_HEARTBEAT_SECONDS ≤ TARANTINO_LEASE_SECONDS / 3`, `TARANTINO_WORKER_HEARTBEAT_SECONDS ≤ TARANTINO_WORKER_TIMEOUT_SECONDS / 3` and `TARANTINO_LEADER_HEARTBEAT_SECONDS ≤ TARANTINO_LEADER_LEASE_SECONDS / 3`.
- `TARANTINO_GC_SECONDS ≥ 10 × TARANTINO_LEASE_SECONDS` and `TARANTINO_TMP_MAX_AGE_SECONDS ≥ 10 × TARANTINO_LEASE_SECONDS`.
- `TARANTINO_REQUEUE_SECONDS > TARANTINO_BATCH_TIMEOUT_SECONDS` and `TARANTINO_TAKE_TIMEOUT_SECONDS > TARANTINO_BATCH_TIMEOUT_SECONDS`.
- `TARANTINO_QUEUE_TAKE` is `transactional` or `plain`.
- `TARANTINO_READY_MAX_LAG_SECONDS ≥ TARANTINO_HAZELCAST_FAILURE_SECONDS + TARANTINO_PEER_TIMEOUT_SECONDS + TARANTINO_SNAPSHOT_SECONDS` (startup budget guard; operationally it must also exceed the empirically measured member-eviction and backup-readiness time plus `TARANTINO_PEER_TIMEOUT_SECONDS + TARANTINO_SNAPSHOT_SECONDS`).
- `TARANTINO_INDEX_DESIGN` is `local` or `grid`, and `TARANTINO_ROLES` holds only `crawler`, `indexer` and `query`, without repeats.
- `TARANTINO_GRID_BACKUPS` goes from 0 to 6, Hazelcast's maximum; it is the only number that may be 0.
- `TARANTINO_CRASH_AT`, if set, is a point of §8.2.
- `TARANTINO_CANDIDATES=mirror` requires `TARANTINO_MIRROR`.
- The variables of a design the process does not run are still read and validated.

`cluster/timing.env` is the timing every official run uses, in both designs and every configuration, and it keeps these invariants: `TARANTINO_LEASE_SECONDS=15`, `TARANTINO_HEARTBEAT_SECONDS=5`, `TARANTINO_RECONCILE_SECONDS=5`, `TARANTINO_BATCH_TIMEOUT_SECONDS=5`, `TARANTINO_REQUEUE_SECONDS=20`, `TARANTINO_GC_SECONDS=150`, `TARANTINO_TMP_MAX_AGE_SECONDS=150`, `TARANTINO_SNAPSHOT_SECONDS=2`, `TARANTINO_READY_MAX_LAG_SECONDS=20`, `TARANTINO_REPAIR_SECONDS=30`, and the defaults above for the worker heartbeat, the leader lease, the Consul checks, peer timeouts and Hazelcast's failure detection.

`TARANTINO_COORDINATION`, `TARANTINO_SNAPSHOT_ON_PUBLISH`, `TARANTINO_ACTIVEMQ`, `TARANTINO_ACTIVEMQ_PERSISTENT`, `TARANTINO_POLL_MILLIS`, the `TARANTINO_ORCHESTRATOR_*` variables and `TARANTINO_LOCAL_DOWNLOAD_CAPACITY` and `TARANTINO_LOCAL_INDEX_CAPACITY` are gone with the coordination modes Stage 3 does not carry (§10).

The scripts in `scripts/` and `cluster/`, and the gateway, also read these. `TarantinoConfig` does not, because no Java process uses them:

| Variable | Default | Used by | Purpose |
| --- | --- | --- | --- |
| `TARANTINO_SSH_USER` | The current user | `cluster/`, `scripts/chaos/` | User of the SSH connection to each node |
| `TARANTINO_ACCEPT_ELECTED_PRIMARY` | `false` | `cluster/mongo/init-replica-set.js` | `true` waits for any elected primary instead of `n1` (§2.4, §14.3) |
| `TARANTINO_ROUTING` | `readiness` | The gateway (§12.3) | Which check feeds the port-80 upstream: `tarantino-query`, or `tarantino-worker` with `liveness`, only for `routing-readiness` (§9) |
| `TARANTINO_GATEWAY_RETRY` | `on` | The gateway (§12.3) | Whether port 80 retries a failed search on another instance; `off` only for `gateway-retry` (§9) |
| `TARANTINO_PUBLIC_PORT` | 80 | `cluster/` | Public port of both gateways on the lab, in `cluster/resources.env`: 8080 if F0 finds that a container cannot publish port 80 on the lab computers (§6.1) |
| `TARANTINO_REPETITIONS` | 3 | Every experiment with trials, `local-comparison` included | Repetitions of each configuration (§9) |
| `TARANTINO_DESIGNS` | `local grid` | `design-comparison`, `local-comparison`, `all.sh` | Designs to run, space-separated |
| `TARANTINO_LOCAL_PROCESSES` | `1 2 3 4` | `local-comparison` | Worker processes of each trial on one computer, space-separated: `P1` to `P4` (§9) |
| `TARANTINO_CONFIGURATIONS` | `W1 W2 W3 W4` | `design-comparison` | Scaling configurations to run (§9); `W2P4` runs only when named, since the campaign cuts it |
| `TARANTINO_CLIENTS_LIST` | `8 32` | `design-comparison`, `local-comparison` | Concurrent clients of each search phase |
| `TARANTINO_PHASE_TIMEOUT_SECONDS` | 1800 | Every experiment | Longest wait for a phase before the run gives up |
| `TARANTINO_FAULT_SECONDS` | 120 | `node-loss` | Time the stopped nodes stay down together (§8.4) |
| `TARANTINO_FAULT_RATE` | 50 | `node-loss`, `routing-trace` | Requests per second of the open-loop load |

The `bench` and `checks` jars read these, and nothing else does:

| Variable | Default | Used by | Purpose |
| --- | --- | --- | --- |
| `TARANTINO_WARMUP_SECONDS` | 10 | `bench load` | Requests of each phase before the measurement, which are not recorded (reduced from 30 s by the §9 planning cuts) |
| `TARANTINO_MEASUREMENT_SECONDS` | 30 | `bench load` | Measured part of each phase (reduced from 120 s by the §9 planning cuts) |
| `TARANTINO_REQUEST_TIMEOUT_SECONDS` | 20 | `bench load`, `checks` | Absolute client-side request timeout (`HttpRequest.timeout()`, distinct from `connectTimeout`, §6.7 and §12.3); 2 in the open-loop load of the fault tests |
| `TARANTINO_PUBLIC_URL` | `http://localhost:8080` | `bench`, `checks` | Public port of a gateway (§6.1): `http://<address of n1>:<TARANTINO_PUBLIC_PORT>` on the cluster |
| `TARANTINO_OPERATIONAL_URL` | `http://localhost:8081` | `bench`, `checks` | Operations port of a gateway |

The desktop service (§14) reads these, and nothing else does:

| Variable | Default | Purpose |
| --- | --- | --- |
| `TARANTINO_HOME` | `%LOCALAPPDATA%\QueryTarantino` on Windows, `~/Library/Application Support/QueryTarantino` on macOS, `$XDG_DATA_HOME/query-tarantino` or `~/.local/share/query-tarantino` on Linux | Its state: identity, group, seat, `node.env`, mirror, jobs and runs |
| `TARANTINO_DESKTOP_PORT` | 7070 | The web interface and the admin API, on `127.0.0.1` |
| `TARANTINO_PEER_PORT` | 7071 | The peer API, on the LAN address |
| `TARANTINO_DISCOVERY_PORT` | 7072 | UDP discovery of the groups |
| `TARANTINO_LAN_ADDRESS` | The first site-local IPv4 address of an interface that is up | The address the other computers of the group use |

`builds.fill-cache [--candidates <file>] [--books <n>|all] [--parallel <n>]`, which prepares the corpus once and starts nothing, takes as arguments what `scripts/fill_cache.sh` took as variables: the candidate list (`workload/book_ids.txt`), how many downloadable books to keep (2800) and how many requests run at once (16). It reads every book over HTTP from the mirror `fill_cache.sh` used with `TARANTINO_CACHE_SOURCE=http`, the source CI already used; `rsync` is gone, since a job starts no process but `docker` (§14.2) and the nodes take the corpus from the `tarantino-corpus` image (§2.4). A book that fails now is left for the next run, which then ends with an error.

### 4.8 Logs

Every line that proves work was done carries the worker that did it and the node it ran on, because the report must say which node performed each task (PDF §2.2). They are written at INFO level by classes of `common`, with these keys in this order; `-` marks what does not apply. `bench` reads them searching from the first word, because `slf4j-simple` puts its prefix in front.

```text
transition entity=book id=1342 from=QUEUED to=DOWNLOADING batch_id=- generation=- enqueued_at=2026-11-21T10:05:00Z at=2026-11-21T10:05:02.481Z worker=n3-w1 node=n3
```

- `transition`, by `TransitionLog`: one line for every book or batch state change a process achieves (§5.1), and one for every message `control` enqueues again, with equal `from` and `to`. `entity` is `book` or `batch`, `id` the `book_id` or the `batch_id`; in a batch line `batch_id` is `-`. `from` is `-` when the document is created. `enqueued_at` is the one from the `BookTask` when the transition comes from a message, the earliest if a batch polled several for one book. `at` is `Instant.now()` when the write finishes. It is only written when the conditional write matches. In `control`, `worker` is its id, `control-<node>`.
- After “Publish a batch”, the indexer and `control` mark a book `PUBLISHED` with the same write, so each book has one `INDEXING`→`PUBLISHED` line, from whichever matched. A book is published at the `at` of its batch's `WRITING`→`PUBLISHED` line.

```text
snapshot batch_id=6716f0c2a1b2c3d4e5f60718 generation=1 index_version=g1-b28-3f2a9c1e load_ms=412 at=2026-11-21T10:06:00.250Z worker=n2-w1 node=n2
role name=indexer from=STARTING to=ACTIVE assignment=3 at=2026-11-21T10:07:10.004Z worker=n2-w1 node=n2
replica book_id=1342 to=n3 bytes=726114 sha256=9f2c…e1 took_ms=18 at=2026-11-21T10:05:02.502Z worker=n1-w1 node=n1
leader holder=control-n2 from=FOLLOWER to=LEADER term=4 at=2026-11-21T10:09:41.120Z node=n2
task name=term-postings request_id=5f1c9e0a7b3d4c21 term=love postings=2311 took_us=412 at=2026-11-21T10:10:00.031Z worker=n3-w1 node=n3
task name=term-postings-rpc request_id=5f1c9e0a7b3d4c21 term=love status=ok target_owner=n3-w1 target_remote=true owner=n3-w1 remote=true roundtrip_us=1185 at=2026-11-21T10:10:00.032Z worker=n1-w1 node=n1
migration event=finished planned=90 completed=90 took_ms=1840 at=2026-11-21T10:11:02.700Z worker=n1-w1 node=n1
partition-lost map=postings-g1 partition=113 at=2026-11-21T10:11:00.900Z worker=n1-w1 node=n1
```

- `snapshot`, by `SnapshotLog`: one line per batch that becomes searchable on that worker, right after it sets its new index state (§7). `index_version` is the state the batch completed, and `load_ms` the time to fetch the batch and merge it into the local copy; in design `grid` it is 0. When the generation changes, every batch of the new one counts as added.
- `role`, by `RoleLog`: one line per change of a role's state on a worker (§13.3): `STOPPED`, `STARTING`, `ACTIVE` and `STOPPING`.
- `replica`, by `ReplicaLog`: one line per copy of a document another node acknowledged, at download or at repair. Its `sha256` is the whole 64-character digest, which the example shortens.
- `leader`, by `LeaderLog`: one line when a `control` instance takes or loses the leadership (§5.3).
- `task`, by `TaskLog`: only for requests that carry `X-Tarantino-Trace: 1`. In design `grid`, the executing member writes `name=term-postings` when `TermPostingsTask` runs (`took_us` measured locally with monotonic time), and the coordinating worker writes `name=term-postings-rpc` for every submitted task with `status` (`ok`, `timeout`, `member_left` or `error`), `target_owner` and `target_remote` (owner observed via `PartitionService.getPartition(term).getOwner()` before dispatch, or `-` if unknown), `owner` and `remote` (actual executing worker returned by `TermPostingsResult` strictly when `status=ok`, and `-` otherwise) and `roundtrip_us` (caller-observed monotonic duration in microseconds). During an in-flight partition migration, the executing member need not remain the partition owner for the full duration of the operation; `owner` records the actual task executor without claiming zero-hop local reads during active migration. Correlated pairs by `(request_id, term)` are guaranteed only for `status=ok`; failed, timed-out and orphaned lines are excluded from successful latency percentiles and counted separately. In design `local`, one line with `name=local-postings` per term, by the worker that answered. It is the evidence of what ran where (PDF §3.2) without one line per request of a benchmark.
- `migration` and `partition-lost`, by `GridLog`, design `grid` only: `migration` written by the master, which planned the moves, when Hazelcast finishes moving partitions after a member joins or leaves, and `partition-lost` by every member when a partition loses its owner and every backup (§11.3).

Each gateway writes one JSON line per request with `time`, nginx's `$msec`, which is seconds since the epoch with milliseconds; `request_id`, `method`, `uri`, `status`, `upstream_addr`, `upstream_status`, `request_time` and `upstream_response_time`. Every answer of the gateway, its own errors included, carries that `request_id` in `X-Request-Id`, and a request it retried lists both instances in `upstream_addr`. After each render of its upstreams it writes, with the members in ascending order, or `members=-` when `query_ready` has none:

```text
routing upstream=query_ready members=10.0.0.11:7000,10.0.0.12:7000 at=2026-11-21T10:12:00Z gateway=n1
```

## 5. Conditional writes and reconciliation

### 5.1 Conditional writes

Dates compared across processes use the Mongo server's time (`$$NOW`), never the process's, so changes are update pipelines. In the table, `L` is `TARANTINO_LEASE_SECONDS` in milliseconds, `R` is `TARANTINO_REQUEUE_SECONDS` in milliseconds, `M` is `TARANTINO_MAX_ATTEMPTS`, `C` is the lease UUID (a new one when claiming; in `control`, the `claim_id` it read), `B` is the `batch_id`, `w` is the write generation, `g` is `current.generation`, `t` is `rebuild.target_generation`, `W` is the `worker_id` of the writer, `d` is its `TARANTINO_INDEX_DESIGN`, `me` is `control-<node>` and `LL` is `TARANTINO_LEADER_LEASE_SECONDS` in milliseconds.

- Whoever fails its write does not retry: it leaves the work to whoever succeeded or to `control`.
- When the next step depends on how the document ended up, use `findOneAndUpdate` with `ReturnDocument.AFTER`, never a separate `find`.
- The ones marked *(common)* live in `common`; the rest, in the Mongo adapter of the service that performs them.
- Each one has a test with two claimants at once, on Testcontainers MongoDB.
- “Renew a book” and “Renew a batch” run on the lease heartbeat in `common`, on their own thread. A renewal that throws is retried on the next heartbeat; only one that does not match loses the lease. The worker checks whether its lease was lost before each write of its job and, if so, drops the job without writing anything else.

| Operation | Who | Filter | Change | If it does not match |
| --- | --- | --- | --- | --- |
| Create the pointer *(common)* | All, at startup | `{_id: "current"}`, with upsert and `findOneAndUpdate` with `ReturnDocument.AFTER` | `[{$set: {generation: {$ifNull: ["$generation", 1]}, switched_at: {$ifNull: ["$switched_at", "$$NOW"]}, design: {$ifNull: ["$design", d]}}}]` | It existed: no change. If the `design` it returns is not `d`, the process exits with code 1: a deployment has one design (§11.1) |
| Create the state *(common)* | `control` when seeding; `POST /ingest` | `{_id: id}`, with upsert | `[{$set: {status: {$ifNull: ["$status", "QUEUED"]}, attempts: {$ifNull: ["$attempts", 0]}, enqueued_at: {$ifNull: ["$enqueued_at", "$$NOW"]}, updated_at: {$ifNull: ["$updated_at", "$$NOW"]}}}]`; if `upsertedId` is not null, `BookTask` to `books-to-download` | It existed: not enqueued |
| Retry a `FAILED` book | `POST /ingest` | `{_id: id, status: "FAILED"}` | `[{$set: {status: "QUEUED", attempts: 0, last_error: null, enqueued_at: "$$NOW", updated_at: "$$NOW"}}]`; then `BookTask` to `books-to-download` | No longer `FAILED`: its state is returned |
| Claim a book | `crawler` | `{_id: id, status: "QUEUED"}` | `[{$set: {status: "DOWNLOADING", claim_id: C, owner: W, lease_until: {$add: ["$$NOW", L]}, attempts: {$add: ["$attempts", 1]}, updated_at: "$$NOW"}}]` | Duplicate or stale message: dropped |
| Renew a book | `crawler`, every `HEARTBEAT` | `{_id: id, status: "DOWNLOADING", claim_id: C}` | `[{$set: {lease_until: {$add: ["$$NOW", L]}}}]` | Lease lost: leaves the book without marking anything |
| Finish a download | `crawler` | `{_id: id, status: "DOWNLOADING", claim_id: C}` | `[{$set: {status: "DOWNLOADED", locations: nodes, sha256: S, bytes: n, downloaded_at: "$$NOW", enqueued_at: "$$NOW", updated_at: "$$NOW", last_error: null}}, {$unset: ["claim_id", "owner", "lease_until"]}]`; then `BookTask` to `books-to-index` | Does not enqueue: whoever claims it next finds it on its own node or downloads it again, and sends the copies again |
| Fail a download | `crawler` | `{_id: id, status: "DOWNLOADING", claim_id: C}`, with `findOneAndUpdate` | `[{$set: {status: {$cond: [{$and: [E, {$lt: ["$attempts", M]}]}, "QUEUED", "FAILED"]}, last_error: code, updated_at: "$$NOW"}}, {$set: {enqueued_at: {$cond: [{$eq: ["$status", "QUEUED"]}, "$$NOW", "$enqueued_at"]}}}, {$unset: ["claim_id", "owner", "lease_until"]}]`, with `E` = `true` for `NETWORK_ERROR` and `STORAGE_ERROR` and `false` for `NOT_FOUND` and `MISSING_MARKERS`; if it ends `QUEUED`, `BookTask` to `books-to-download` | Lease lost: nothing |
| Release an expired download | `control` | `{_id: id, status: "DOWNLOADING", claim_id: C, $expr: {$lte: ["$lease_until", "$$NOW"]}}`, with `findOneAndUpdate` | `[{$set: {status: {$cond: [{$lt: ["$attempts", M]}, "QUEUED", "FAILED"]}, last_error: "LEASE_EXPIRED", updated_at: "$$NOW"}}, {$set: {enqueued_at: {$cond: [{$eq: ["$status", "QUEUED"]}, "$$NOW", "$enqueued_at"]}}}, {$unset: ["claim_id", "owner", "lease_until"]}]`; if it ends `QUEUED`, `BookTask` to `books-to-download` | The worker renewed or finished: nothing |
| Requeue a lost message | `control`, when the queue holds fewer messages than books wait for it | `{_id: id, status: S, $expr: {$lte: ["$enqueued_at", {$subtract: ["$$NOW", R]}]}}`, with `S` = `QUEUED` for `books-to-download` and `DOWNLOADED` for `books-to-index` | `[{$set: {enqueued_at: "$$NOW", updated_at: "$$NOW"}}]`; then `BookTask` to that queue | Someone moved or enqueued it: nothing |
| Open a batch | `indexer` | `{_id: B}` in `batches_g<w>`, with upsert | `[{$set: {status: "WRITING", claim_id: C, owner: W, lease_until: {$add: ["$$NOW", L]}, book_ids: [], opened_at: "$$NOW"}}]` | Cannot happen: `B` is new |
| Claim its books | `indexer` | `updateMany` with `{_id: {$in: ids}, status: "DOWNLOADED"}` | `[{$set: {status: "INDEXING", batch_id: B, generation: w, updated_at: "$$NOW"}}]`; then `find({batch_id: B, status: "INDEXING"})` gives the batch's books | The others are ignored; if none is left, it stops renewing the batch and `control` abandons it when it expires |
| Renew a batch | `indexer`, every `HEARTBEAT` | `{_id: B, status: "WRITING", claim_id: C}` | `[{$set: {lease_until: {$add: ["$$NOW", L]}}}]` | Lease lost: stops writing |
| Fail at indexing | `indexer` | `{_id: id, status: "INDEXING", batch_id: B}` | `[{$set: {status: "FAILED", last_error: "NOT_IN_DATALAKE", updated_at: "$$NOW"}}, {$unset: "batch_id"}]`, keeping `generation`; the book leaves the batch, and if none is left the batch is not published, as in “Claim its books” | No longer in this batch: nothing |
| Publish a batch | `indexer` | `{_id: B, status: "WRITING", claim_id: C, $expr: {$gt: ["$lease_until", "$$NOW"]}}`, with `findOneAndUpdate` | `[{$set: {status: "PUBLISHED", published_at: "$$NOW", book_ids: books, term_count: terms, posting_count: postings}}, {$unset: "lease_until"}]`, with `books` never empty; then, for each book of `books`, “Complete a publication” with `B`, whose line it only writes if the write matched, and `BatchPublished` from the document it returns (§4.2) | Lease lost: neither marks books nor notifies |
| Abandon a batch | `control` | `{_id: B, status: "WRITING", $expr: {$lte: ["$lease_until", "$$NOW"]}}` | `[{$set: {status: "ABANDONED", abandoned_at: "$$NOW"}}, {$unset: "lease_until"}]` | It was published or renewed: untouched |
| Release its books | `control` | `{_id: id, status: "INDEXING", batch_id: B}`, with `B` `ABANDONED` or without a document | `[{$set: {status: "DOWNLOADED", enqueued_at: "$$NOW", updated_at: "$$NOW"}}, {$unset: "batch_id"}]`, keeping `generation`; then `BookTask` to `books-to-index` | Someone changed it first: nothing |
| Complete a publication *(common)* | `indexer`, after “Publish a batch”; `control`, in step 3 of §5.3 | `{_id: id, status: "INDEXING", batch_id: B}`, with `B` `PUBLISHED` | `[{$set: {status: "PUBLISHED", published_at: "$$NOW", updated_at: "$$NOW"}}]` | Already done |
| Reindex into another generation | `control` | `{_id: id, status: "PUBLISHED", generation: {$lt: w}}` | `[{$set: {status: "DOWNLOADED", enqueued_at: "$$NOW", updated_at: "$$NOW"}}, {$unset: "batch_id"}]`, keeping `generation`; then `BookTask` to `books-to-index` | Already reindexed: nothing |
| Open a rebuild | `POST /index/rebuild`, and `control` in design `grid` (§5.3, step 7) | `{_id: "rebuild", status: {$ne: "RUNNING"}}`, with upsert and `findOneAndUpdate` with `ReturnDocument.AFTER` | `[{$set: {target_generation: {$add: [{$ifNull: ["$target_generation", g]}, 1]}, status: "RUNNING", requested_at: "$$NOW", switched_at: null}}]` | One is already running: the upsert fails with code 11000 and the existing one is returned (§5.4) |
| Switch generation | `control` | `{_id: "current", generation: t - 1}` | `[{$set: {generation: t, switched_at: "$$NOW", degraded_at: null}}]` | Someone already switched it |
| Finish the rebuild | `control` | `{_id: "rebuild", status: "RUNNING", target_generation: t}` | `[{$set: {status: "DONE", switched_at: "$$NOW"}}]` | Already finished |
| Register a worker *(common)* | `worker`, at startup | `{_id: W}`, with upsert | `[{$set: {node: n, host: h, port: p, design: d, threads: T, commit: c, started_at: "$$NOW", heartbeat_at: "$$NOW", roles_active: [], roles_assigned: {$ifNull: ["$roles_assigned", roles]}, assignment: {$ifNull: ["$assignment", 1]}, assigned_at: {$ifNull: ["$assigned_at", "$$NOW"]}}}]`, with `roles` from `TARANTINO_ROLES` | It existed: it keeps the roles it was assigned, so a restart does not undo an assignment |
| Beat as a worker *(common)* | `worker`, every `WORKER_HEARTBEAT` | `{_id: W}`, with `findOneAndUpdate` and `ReturnDocument.AFTER` | `[{$set: {heartbeat_at: "$$NOW", roles_active: active}}]`; the document it returns carries `roles_assigned` and `assignment` (§13.2) | No document: it registers again |
| Assign roles | `PUT /control/workers/{worker_id}/roles` | `{_id: W}`, with `findOneAndUpdate` and `ReturnDocument.AFTER` | `[{$set: {roles_assigned: roles, assignment: {$add: ["$assignment", 1]}, assigned_at: "$$NOW"}}]` | No such worker: `404` |
| Create the leader lease | Each `control`, at startup before its first beat and after a take or renewal that matched nothing | `{_id: "control-leader"}`, with upsert | `[{$set: {term: {$ifNull: ["$term", 0]}, lease_until: {$ifNull: ["$lease_until", "$$NOW"]}}}]` | It existed: nothing |
| Take or renew the leadership | Each `control`, every `LEADER_HEARTBEAT` | `{_id: "control-leader", $or: [{holder: me}, {$expr: {$lte: ["$lease_until", "$$NOW"]}}]}`, with `findOneAndUpdate` and `ReturnDocument.AFTER` (no upsert) | `[{$set: {term: {$cond: [{$eq: ["$holder", me]}, "$term", {$add: [{$ifNull: ["$term", 0]}, 1]}]}, holder: me, lease_until: {$add: ["$$NOW", LL]}}}]` | Another instance holds a live lease, or the document does not exist: this one stays a follower and creates the lease again |
| Release an unreadable book | `indexer` | `{_id: id, status: "INDEXING", batch_id: B}` | `[{$set: {status: "DOWNLOADED", last_error: "DOCUMENT_UNAVAILABLE", enqueued_at: "$$NOW", updated_at: "$$NOW"}}, {$unset: "batch_id"}]`, keeping `generation` and sending no `BookTask`: step 4 of §5.3 enqueues it after `TARANTINO_REQUEUE_SECONDS`, which is the wait before trying again. The book leaves the batch, as in “Fail at indexing” | No longer in this batch: nothing |
| Add a location | `control`, in the repair | `{_id: id, status: {$in: ["DOWNLOADED", "INDEXING", "PUBLISHED"]}, sha256: S}` | `[{$set: {locations: {$cond: [{$in: [node, "$locations"]}, "$locations", {$concatArrays: ["$locations", [node]]}]}, updated_at: "$$NOW"}}]` | The book was downloaded again with another digest: nothing |
| Mark the index degraded | `worker`, design `grid` | `{_id: "current", generation: g, degraded_at: null}` | `[{$set: {degraded_at: "$$NOW"}}]` | Already marked, or the generation changed: nothing |

### 5.2 Why a book never ends up in two published batches

Only a `DOWNLOADED` book can be claimed. An `INDEXING` book only goes back to `DOWNLOADED` once `control` has abandoned its batch or the indexer has released it from that batch, and an `ABANDONED` batch cannot be published, because publishing requires `WRITING`. So each book is in at most one live batch and, therefore, in a single published batch per generation. Even so, `query` deduplicates by `book_id` when reading postings and logs an error if it finds a repeat.

### 5.3 What `control` does

**Leadership.** `control` runs on `n1`, `n2` and `n3`, each instance with the id `control-<node>`. Every `TARANTINO_LEADER_HEARTBEAT_SECONDS` each one applies “Take or renew the leadership”. Only the holder seeds, reconciles and repairs, and it checks that its lease is still alive before each step; the others answer the HTTP routes and wait. Every write of the leader is conditional and idempotent, so a leader that lost its lease without noticing can only repeat what the new one does. A leadership change takes at most `TARANTINO_LEADER_LEASE_SECONDS` plus one heartbeat. `deploy.sh` starts `control-n1` first (§2.4), so it is the leader of every run that does not stop `n1`.

**When an instance becomes leader**, after “Create the pointer” and ensuring its indexes, it seeds only while its lease is still live by `$$NOW` (as before each step of the reconciliation): it reads the candidates from `TARANTINO_CANDIDATES`, applies “Create the state” to each one and enqueues only the ones it created, without calling any worker. A later leader finds them created and enqueues nothing. Then it reconciles for the first time.

**Reconciliation**, every `TARANTINO_RECONCILE_SECONDS` and in this order. Each step is idempotent, and every write of `control` that enqueues, seeding included, sends its `BookTask` right after it: a crash halfway leaves at most books in their new state without their message, which step 4 enqueues.

1. Expired downloads: find `{status: "DOWNLOADING", $expr: {$lte: ["$lease_until", "$$NOW"]}}` and apply “Release an expired download” to each. This is how the downloads of a node that stopped go to other workers.
2. Expired batches: in every `batches_g<k>` that exists, find the `WRITING` ones whose `lease_until` has passed and apply “Abandon a batch” to each.
3. `INDEXING` books: look up each one's batch in `batches_g<book's generation>`. If it is `WRITING`, leave it; if it is `ABANDONED` or missing, “Release its books”; if it is `PUBLISHED`, “Complete a publication”.
4. Missing messages: for `books-to-download`, compare its size with the number of `QUEUED` books; for `books-to-index`, with the number of `DOWNLOADED` books. When the queue holds fewer messages than books wait for it, apply “Requeue a lost message” to that many of the waiting books, the oldest first, among those whose `enqueued_at` is older than `$$NOW − R`. This also rebuilds the queues if every member restarts, and it enqueues again a book released as `DOCUMENT_UNAVAILABLE`. That is why `REQUEUE > BATCH_TIMEOUT`: an indexer holds the messages of its batch for up to `BATCH_TIMEOUT` before claiming them. A message taken inside an open transaction is not counted by the queue's size, so under a backlog the oldest waiting books are the ones the workers just took: the leader requeues a book only when a pass at least `R` earlier already found it among the missing with the same `enqueued_at`, and keeps those candidates in memory, so a new leader only requeues one `R` later. Stage 2 only enqueued into an empty queue, which left the index messages lost in a broker restart waiting until the whole queue drained. With the transactional take (§4.2), a message held by a worker that died usually comes back to its queue; this step finds those that did not and what was lost some other way.
5. Abandoned batches: for each `ABANDONED` batch whose `abandoned_at` is older than `$$NOW − TARANTINO_GC_SECONDS`, delete what it wrote: `deleteMany({batch_id: B})` in `postings_g<k>` in design `local`, and, in design `grid`, `removeAll` on `postings-g<k>` with the predicate `__key.batch_id = B` (§4.2). The batch stays `ABANDONED` until its generation is dropped, so this step repeats on every reconciliation and also deletes what a zombie indexer (§8.2) writes after the first deletion. Metadata is not deleted: it is per book and is overwritten when the book is published in another batch.
6. Generations:
   1. Apply “Reindex into another generation” to every `PUBLISHED` book with `generation < w`, where `w` is the target if a rebuild is `RUNNING` and `current.generation` otherwise.
   2. With a `RUNNING` rebuild targeting `t`: if `current.generation` is `t − 1` and the condition in step 4 of §5.4 holds, apply “Switch generation” and then “Finish the rebuild”. If `current.generation` is already `t` because the leader changed between the two, only “Finish the rebuild”.
   3. If `current.switched_at` is older than `$$NOW − TARANTINO_GC_SECONDS`, drop every generation `k < current.generation`: `batches_g<k>` always, `metadata_g<k>` and `postings_g<k>` in design `local`, and the maps `metadata-g<k>` and `postings-g<k>` in design `grid`.
7. Degraded grid, design `grid` only: if `current.degraded_at` is set and no rebuild is `RUNNING`, apply “Open a rebuild” (§11.3).
8. Repair: a node counts as gone once none of its workers has written a heartbeat for `TARANTINO_REPAIR_SECONDS`. For each book in `DOWNLOADED`, `INDEXING` or `PUBLISHED` with fewer than `min(TARANTINO_DOCUMENT_REPLICAS, nodes not gone)` locations on nodes that are not gone, at most 200 books per pass: ask a worker of a node that holds it, with `POST /internal/documents/{book_id}/replicate` (§6.8), to copy it to the first node without it in the order of §4.6, and apply “Add a location” when it answers `200`. A book with no location on an alive node is left as it is and counted in `under_replicated` (§6.5).

`control` writes `roles_assigned` only when someone asks through its API (§6.5 and §13.2): it never moves a role on its own.

### 5.4 Rebuild

A generation pointer is used, not `renameCollection`: renaming three collections is not atomic, and between one rename and the next `query` would see postings from one generation with batches from another. Switching the pointer is a single write.

1. `POST /index/rebuild` reads `g = current.generation` and applies “Open a rebuild”, which targets the generation after the last rebuild's `target_generation`, or after `g` if there never was a rebuild. A rebuild only finishes once the pointer is at its target, so both are `g + 1`; taking the old target inside the same write keeps a switch that lands between the read and the write from opening a rebuild of the generation already served. The answer's `generation` is the new target minus one. If one is already running, the filter `{_id: "rebuild", status: {$ne: "RUNNING"}}` does not match and MongoDB tries to insert another document with the same `_id`, which fails with code 11000 (Duplicate Key). The driver throws a `MongoWriteException` with `updateOne` and a `MongoCommandException` with `findOneAndUpdate`, and both extend `MongoServerException`. The service catches `MongoServerException` and, if `getCode() == 11000`, reads the existing document in `index_state` and answers `202` with its current state instead of failing; with any other code, the exception propagates.
2. The write generation is `target_generation` while a rebuild is `RUNNING`, and `current.generation` otherwise. Each indexer reads it before opening each batch and ensures that generation's indexes before its first write to it.
3. On every reconciliation, `control` sends back to `DOWNLOADED`, and enqueues, every `PUBLISHED` book with `generation < target_generation`, including those that an old batch that was already open publishes late.
4. When no book is left with `generation < target_generation` except the `FAILED` ones, and no book with `generation == target_generation` is in state `DOWNLOADED` or `INDEXING`, `control` switches the pointer with “Switch generation” and marks the rebuild with “Finish the rebuild”. Books without `generation` (never indexed) do not count. The books that block the switch are those matching `{$or: [{generation: {$lt: t}, status: {$ne: "FAILED"}}, {generation: t, status: {$in: ["DOWNLOADED", "INDEXING"]}}]}`; that filter lives in `common` and both `control` and `books_pending` (§6.5) use it.
5. `query` sees the new generation on its next refresh and swaps its whole index state. While the rebuild runs it keeps serving the old generation, and new books are not visible until the switch.
6. Once `TARANTINO_GC_SECONDS` have passed since `current.switched_at`, `control` `drop`s the collections of the old generations and, in design `grid`, destroys their maps (§5.3, step 6).

In design `grid` the `control` leader also opens a rebuild by itself when the index is degraded (§5.3, step 7, and §11.3): the documents are the durable copy, and a rebuild reads them again.

## 6. HTTP API

`api/openapi.yaml` is derived from this section and its `info.version` follows this file's version. If the two disagree, the OpenAPI gets fixed.

### 6.1 Entry ports and endpoints

The entry points are the gateways on `n1` and `n2`: nginx, with its upstreams rendered by consul-template from what Consul reports as healthy (§12.3). A client uses one of the two addresses; there is no virtual address in front of them (§8.1).

- **Port 80, the public search API.** It routes `/documents/`, `/search`, `/search/filters` and `/books/` to the workers whose `tarantino-query` check passes, and any other path gives `404`. It is the default port of the course load client. If F0 finds that a container cannot publish port 80 on the lab computers, `TARANTINO_PUBLIC_PORT` moves it to 8080 on both gateways; the course load client takes the address with its port, which the professors expect us to adjust.
- **Port 8081, operations.** It routes `/ingest/` and `/index/` to any worker whose `tarantino-worker` check passes, because their handlers only write state and enqueue, whatever roles that worker runs, and `/control/` to any `control` instance whose check passes. It has no authentication and is deliberately exposed to the lab network only, for the operator machine (PDF §3.3).
- **Path translation.** The gateway performs one, with `rewrite ^/documents/(.*)$ /search?q=$1? break;` on port 80: `GET /documents/{words}` becomes `GET /search?q={words}`, and the final `?` drops any query string of the original request. `GET /documents/` with nothing after it becomes `GET /search?q=`, a `400` with `MISSING_PARAMETER`. Whether a `+` between words reaches the worker as a `+` or as a space, the tokenizer splits there, as on every character that is not a letter, so no route of the worker knows about `/documents/`. Every other route is passed without rewriting. So `GET /documents/{words}` answers exactly what `GET /search?q={words}` answers: the first page, with `total` counting every match, or a `503`, never a partial answer (§11.3). A `200` is not all the course asks: the answers must be complete and come from the real search (§9).
- **What stays inside.** `/health`, `/ready/query` and `/internal/` exist only on the ports of the workers and of `control`, 7000 and 7004, which no gateway proxies: the public API has no health, readiness or internal operation in it.
- The gateway gives every request an id, nginx's `$request_id`, passes it to the worker in `X-Request-Id` (§6.3) and returns it in `X-Request-Id` on every answer, its own errors included.

| Inventory | Process (port) | Gateway port | Method and path | Consumer | Responses |
| --- | --- | --- | --- | --- | --- |
| Public | `worker`, role `query` (7000) | 80 | `GET /documents/{words}`, sent as `GET /search?q={words}` | Course load client, `bench`, checks | `200`, `400`, `503` |
| Public | `worker`, role `query` (7000) | 80 | `GET /search` | Front-end, `bench`, checks | `200`, `400`, `503` |
| Public | `worker`, role `query` (7000) | 80 | `GET /books/{book_id}` | Front-end, checks | `200`, `400`, `404`, `503` |
| Public | `worker`, role `query` (7000) | 80 | `GET /search/filters` | Front-end, checks | `200`, `503` |
| Operational | `worker`, any (7000) | 8081 | `POST /ingest/{book_id}` | Load and admin scripts | `202`, `200`, `400`, `503` |
| Operational | `worker`, any (7000) | 8081 | `GET /ingest/status/{book_id}` | Whoever got a `202`; checks | `200`, `400`, `404`, `503` |
| Operational | `worker`, any (7000) | 8081 | `GET /ingest/list` | Checks | `200`, `503` |
| Operational | `worker`, any (7000) | 8081 | `POST /index/update/{book_id}` | Admin | `202`, `200`, `400`, `404`, `409`, `503` |
| Operational | `worker`, any (7000) | 8081 | `GET /index/status/{book_id}` | Whoever got a `202` | `200`, `400`, `404`, `503` |
| Operational | `worker`, any (7000) | 8081 | `POST /index/rebuild` | Admin | `202`, `503` |
| Operational | `worker`, any (7000) | 8081 | `GET /index/status` | Admin and benchmarks | `200`, `503` |
| Operational | `control` (7004) | 8081 | `GET /control/status` | Admin and benchmarks | `200`, `503` |
| Operational | `control` (7004) | 8081 | `GET /control/workers` | Admin, `cluster/status.sh`, benchmarks | `200`, `503` |
| Operational | `control` (7004) | 8081 | `PUT /control/workers/{worker_id}/roles` | Admin and `role-rotation` | `200`, `400`, `404`, `503` |
| Health | `worker` and `control`, on their own port | None | `GET /health` | Compose healthchecks and the Consul checks of `tarantino-worker` and `tarantino-control` | `200`, `503` |
| Readiness | `worker` (7000) | None | `GET /ready/query` | The Consul check of `tarantino-query`; `bench` | `200`, `503` |
| Internal | `worker` (7000) | None | `PUT /internal/documents/{book_id}` | Other workers, at download and at repair | `201`, `400`, `503` |
| Internal | `worker` (7000) | None | `GET /internal/documents/{book_id}` | Workers with the role `indexer` | `200`, `400`, `404` |
| Internal | `worker` (7000) | None | `GET /internal/documents/{book_id}/digest` | `bench integrity` | `200`, `400`, `404` |
| Internal | `worker` (7000) | None | `POST /internal/documents/{book_id}/replicate` | `control`, in the repair | `200`, `400`, `404`, `503` |
| Internal | `worker` (7000) | None | `GET /internal/placement` | `bench`, `cluster/status.sh` | `200` |
| Internal | `worker` and `control` | None | `GET /internal/time` | `bench`, for the clock offsets | `200` |

Besides the responses in the table, every endpoint answers `500` to an unexpected exception, as §6.6 says. The coordination between workers that is not HTTP, the queues, the topic and the grid, is in §4.2.

### 6.2 Book state

`GET /ingest/status/{book_id}` and `GET /index/status/{book_id}` return the same thing, read from `book_states`, and it is also the body of every `200` and every `202` from `POST /ingest/{book_id}` and `POST /index/update/{book_id}`:

```json
{"book_id": 1342, "status": "INDEXING", "attempts": 1, "last_error": null, "updated_at": "2026-10-21T10:05:00Z"}
```

An id that is not a positive integer that fits in an Int32 (`^[1-9][0-9]*$`, at most 2147483647) gives `400` (`INVALID_PARAMETER`, `parameter: "book_id"`), and on the `GET`s a book without a document gives `404`. Every `{book_id}` route, including `GET /books/{book_id}`, uses the parser in `common`. Every `202` carries a `Location` pointing to the book's state: `/ingest/status/{book_id}` from `/ingest` and `/index/status/{book_id}` from `/index/update`. `200` responses carry no `Location`.

| Request and book state | Response |
| --- | --- |
| `POST /ingest`, no document | “Create the state” and enqueue: `202` with the state (`QUEUED`) |
| `POST /ingest`, in `FAILED` | “Retry a `FAILED` book”: `202` with the state (`QUEUED`, `attempts` back to 0) |
| `POST /ingest`, in `QUEUED` or `DOWNLOADING` | `202` with its state, without enqueuing it again |
| `POST /ingest`, in `DOWNLOADED`, `INDEXING` or `PUBLISHED` | `200` with its state |
| `POST /index/update`, no document | `404` (`BOOK_NOT_FOUND`) |
| `POST /index/update`, in `QUEUED`, `DOWNLOADING` or `FAILED` | `409` (`NOT_DOWNLOADED`); for a `FAILED` book, the way forward is `POST /ingest` |
| `POST /index/update`, in `DOWNLOADED` | `202` with its state, and a `BookTask` to `books-to-index`: a duplicate does no harm |
| `POST /index/update`, in `INDEXING` | `202` with its state, without enqueuing |
| `POST /index/update`, in `PUBLISHED` | `200` with its state |

`POST /ingest/{book_id}` follows this order: “Create the state”; if it already existed, “Retry a `FAILED` book”; if that does not match either, it reads the state and answers according to the table. If Hazelcast fails after writing to Mongo, it answers `503`: the book stays `QUEUED` and `control` enqueues it (§5.3). Any worker answers these routes, whatever its roles.

### 6.3 `GET /search`

`GET /search?q={terms}&author={name}&language={code}&year={YYYY}&offset={n}&limit={n}`. With filters, the books come from the filter fields of the index state (§7) and are intersected with the postings; without filters, only the metadata of the page is read.

| Parameter | Rule |
| --- | --- |
| `q` | Required. It is tokenized with the `common` tokenizer, the same one used for indexing, and books must contain every word. If missing or blank, `400` (`MISSING_PARAMETER`); if it only has stopwords or no words, `200` with no results. Through `/documents/{words}` it is never missing. |
| `author` | Every author word, with the same tokenizer, must be in `author_terms`: `austen` finds “Jane Austen”. If no word is left, `400`. |
| `language` | Two-letter lowercase ISO 639-1 code (`^[a-z]{2}$`); a book with several languages matches any of them. Malformed, `400`; no books, empty `200`. |
| `year` | Four digits (`^[0-9]{4}$`), equal to the Gutenberg publication year (`year`). Malformed, `400`. |
| `offset`, `limit` | Integers; `0` and `20` by default, `offset ≥ 0` and `limit` from 1 to 100. Out of range or non-numeric, `400`. |
| Order | Descending TF-IDF, summing `(1 + ln tf) × ln(N / df)` per word; ties broken by ascending `book_id` (§7). |
| `total` | Matches with the filters applied, not just those on the page. |

An optional parameter that is empty or only whitespace (`author=`) counts as absent; any other value must follow its rule exactly as received, without trimming. The parameters are checked in the table's order, `q`, `author`, `language`, `year`, `offset` and `limit`: the first one that fails gives the `400`, naming it in `parameter`, and the search only runs once all of them are valid. So `q` with only stopwords and an `author` with no words gives `400`, not an empty `200`.

```json
{
  "query": "pride prejudice",
  "filters": {"author": "austen", "language": "en"},
  "total": 1,
  "offset": 0,
  "limit": 20,
  "results": [
    {"book_id": 1342, "title": "Pride and Prejudice", "author": "Jane Austen", "language": "en", "year": 1998}
  ]
}
```

- `query` is `q` as received, and `filters` the filters present as received, with `year` as a number; without filters, `{}`.
- `offset` and `limit` are the ones applied, including when they are the defaults.
- Each result carries `book_id`, `title`, `author`, `language` and `year`, never the datalake path. `language` is the first code in `languages`, or `null`.

**`GET /documents/{words}`.** The route of the course load client: `{words}` is one word, or several joined with `+`, as in `/documents/pride+prejudice`. The gateway sends it as `GET /search?q={words}` (§6.1), so it answers what `/search?q=pride prejudice` answers with the default `offset` and `limit`: the same `total` and the same `results`. Only `query` may differ, because it echoes `q` as the worker received it. Words that are all stopwords give `200` with no results, like any other `q`.

**Headers.** Every answer of the four public routes carries:

| Header | Content |
| --- | --- |
| `X-Request-Id` | The id the gateway gave the request, or one the worker creates when it arrives without |
| `X-Tarantino-Worker`, `X-Tarantino-Node` | The worker that answered and the node it runs on |
| `X-Tarantino-Index-Version` | The index state the answer was computed on (§7); absent in a `503` |

A request with `X-Tarantino-Trace: 1` also leaves the `task` lines of §4.8 and, on `200` answers only, carries `X-Tarantino-Computed-By`: on `GET /search` and `GET /documents/{words}`, the distinct workers that completed a `TermPostingsTask` in design `grid` (ascending, comma-separated), or the answering worker in design `local` and on empty `200` answers that ran no tasks; on `GET /books/{book_id}` and `GET /search/filters`, the answering worker. On error responses (`400`, `404`, `500`, `503`), `X-Tarantino-Computed-By` is omitted. The load generator stores these headers with each request (§9), which is how a run tells which instance served what, on which state.

### 6.4 Books and filters

**`GET /books/{book_id}`.** `200` if the book is in a published batch of the index state, `404` (`BOOK_NOT_FOUND`) otherwise, `400` if the id is not a positive integer and `503` (`NOT_READY`) without an index state. It carries the fields of a search result plus `languages` and `original_year`.

```json
{"book_id": 1342, "title": "Pride and Prejudice", "author": "Jane Austen", "language": "en", "languages": ["en"], "year": 1998, "original_year": null}
```

**`GET /search/filters`.** It takes no parameters, so it answers `200` or `503`. It is computed once per index state and only with that state's books. `languages` goes from most to fewest books, with the name from the `common` language table; `total_books` is `N`. With no books, `languages` is `[]` and `min` and `max` are `null`.

```json
{"languages": [{"code": "en", "name": "English", "books": 2380}, {"code": "fr", "name": "French", "books": 95}], "years": {"min": 1971, "max": 2026}, "total_books": 2800}
```

### 6.5 Operational endpoints

| Request | Response |
| --- | --- |
| `GET /ingest/list` | `{"count": 3, "books": [5, 17, 1342]}`: books in `DOWNLOADED`, `INDEXING` or `PUBLISHED`, ascending |
| `POST /index/rebuild` | `202` with `{"generation": 1, "target_generation": 2, "status": "RUNNING"}` and `Location: /index/status`; if one is already running, `202` with the existing one |
| `GET /index/status` | `{"design": "local", "generation": 1, "index_version": "g1-b28-3f2a9c1e", "books_indexed": 2800, "batches_published": 28, "last_update": "2026-11-21T10:06:00Z", "index_size_mb": 512.4, "degraded": false, "rebuild": null}` |
| `GET /control/status` | `{"design": "local", "generation": 1, "leader": "control-n1", "books": {"QUEUED": 10, "DOWNLOADING": 8, "DOWNLOADED": 0, "INDEXING": 100, "PUBLISHED": 2680, "FAILED": 2}, "queues": {"books-to-download": 10, "books-to-index": 0}, "workers_alive": 4, "under_replicated": 0, "last_reconciliation": "2026-11-21T10:06:30Z"}` |
| `GET /control/workers` | `{"workers": [{"worker_id": "n1-w1", "node": "n1", "host": "10.0.0.11", "port": 7000, "threads": {"http": 250, "downloads": 8, "index": 1, "grid_executor": 8}, "alive": true, "roles_assigned": ["crawler", "indexer", "query"], "roles_active": ["crawler", "indexer", "query"], "assignment": 1, "started_at": "2026-11-21T10:00:00Z", "heartbeat_at": "2026-11-21T10:06:31Z"}]}`, ordered by `worker_id` |
| `PUT /control/workers/{worker_id}/roles` | Body `{"roles": ["crawler", "query"]}`, which may be an empty list. `200` with that worker as in the list above, after “Assign roles”; `400` for a role outside the three, a repeated role or another body; `404` (`WORKER_NOT_FOUND`) |
| `GET /health` | `200` with `{"status": "UP"}`; `503` with `Retry-After: 5` and `{"status": "DOWN", "down": ["mongo"]}` |

`GET /index/status` fields, all for the current generation:

- `index_version`: the version (§7) of all its `PUBLISHED` batches, read from MongoDB: what every ready search instance serves once the batches it is still loading are in.
- `books_indexed`: books in its `PUBLISHED` batches, the sum of their `book_ids`.
- `batches_published` and `last_update`: its `PUBLISHED` batches and the `published_at` of the last one, or `null`.
- `index_size_mb`, in MiB with one decimal. In design `local`, `storageSize` plus `totalIndexSize` of its three collections, from `$collStats`: the shared copy, to which §9 adds the copy in each search instance. In design `grid`, the owned and backup entry memory cost of `postings-g<n>` and `metadata-g<n>` that every member reports to an `IndexMemoryTask` (§4.2), added up, plus `storageSize` and `totalIndexSize` of `batches_g<n>`. It waits at most `TARANTINO_PEER_TIMEOUT_SECONDS` for the results: if a member has not answered by then, or its task failed, `index_size_mb` is `null` and the rest of the answer is unchanged.
- `degraded`: whether `current.degraded_at` is set (§11.3).
- `rebuild`: `null` if no rebuild is `RUNNING`; if one is, `{"target_generation": 2, "status": "RUNNING", "books_pending": 1200}`, where `books_pending` counts the books matching the filter in step 4 of §5.4.

In `GET /control/status`, `leader` is the holder of a live lease or `null`, `books` always carries all six states, `queues` the size of both queues, `workers_alive` the workers that are alive (§4.3), `under_replicated` the books with fewer copies on alive nodes than §4.6 asks, and `last_reconciliation` when the leader last finished a whole pass, or `null`. Every instance answers it, leader or not, with what it reads from MongoDB and Hazelcast.

In `GET /health`, `down` can hold `mongo` and `hazelcast`. It says the process is alive and reaches what it depends on, not that it can serve searches: that is `GET /ready/query` (§6.8). It is sent as `application/json`, not as Problem Details.

### 6.6 Errors

Problem Details (RFC 9457), with `Content-Type: application/problem+json`, in the worker and in `control`, through the `common` handler. `code` is one of those in §4.5; `parameter` only appears in `400` responses, and every `503` carries `Retry-After: 5`. An unexpected exception gives `500` in the same format, without `code`.

The gateway's own errors use the same format. An unknown path on port 80 or 8081 gives `404` without `code`, and so does a path or method a worker lacks under a prefix the gateway routes to it, which the worker answers itself. When no instance can take a request, because its upstream is empty or every instance it tried failed, the gateway answers `503` with `code: "DEPENDENCY_UNAVAILABLE"` and `Retry-After: 5`.

```json
{"type": "about:blank", "title": "Bad Request", "status": 400, "code": "INVALID_PARAMETER", "parameter": "limit", "detail": "limit must be between 1 and 100"}
```

### 6.7 Asynchrony, retries and CORS

- Whatever changes state answers `202` and is checked later at its `Location`, or `200` if it was already done. An accepted book has finished when its state is `PUBLISHED`, and has failed when it is `FAILED`, with the reason in `last_error`.
- A book shows up in the answers of a search instance when that instance makes its batch searchable (§7): at once on `BatchPublished`, and at most `TARANTINO_SNAPSHOT_SECONDS` later if the message is lost. §9 measures that delay as index freshness. Two consecutive requests may reach instances that are a batch apart, for at most `TARANTINO_READY_MAX_LAG_SECONDS` (§12.2); `X-Tarantino-Index-Version` tells which state each answer used. During a rebuild, new books wait for the switch (§5.4).
- A book's state is not in step with the searches: it can read `INDEXING` while the book is already searchable, until the indexer marks it or `control` completes the publication, and `PUBLISHED` a moment before an instance shows it. So a client, and the checks, wait for `PUBLISHED` at the `Location` and then give `/search` up to `TARANTINO_SNAPSHOT_SECONDS`.
- Handlers never wait for long jobs: they answer in milliseconds when dependencies are up. If MongoDB does not answer, its clients give up selecting a server after 2 s and the handler answers `503`. In design `grid`, the coordinator bounds its remote search waits (`TermPostingsTask` and page `metadata-g<n>.getAll`) with a single monotonic deadline of `TARANTINO_PEER_TIMEOUT_SECONDS` (5 s), passing remaining time between phases and answering `503` (`DEPENDENCY_UNAVAILABLE`) if exhausted (§11.3). Normal clients (`checks`, `bench load`) enforce an absolute client request timeout of `TARANTINO_REQUEST_TIMEOUT_SECONDS` (20 s by default, distinct from TCP connect timeout), whereas nginx's `proxy_read_timeout` and `proxy_next_upstream_timeout` do not cap total request duration (§12.3); on a `503`, clients retry after `Retry-After`. While the replica set elects a primary, about ten seconds, the routes that write answer `503` and the search routes keep answering.
- Repeating a `POST` duplicates nothing: state lives in Mongo and every transition is conditional.
- On the public port, the gateway retries a search on a second instance on `error`, `timeout` (`proxy_read_timeout` 7 s between consecutive upstream reads) or `http_503`, within `proxy_next_upstream_timeout` (15 s for passing to a next server), up to `proxy_next_upstream_tries 2` (§12.3). Operational routes on port 8081 (and any other non-retried operational endpoints) set `proxy_next_upstream off` explicitly so nginx never retries a `POST`, `PUT` or operational `GET`.
- The role `query` allows CORS from `TARANTINO_CORS_ORIGIN`; the gateway adds no headers of its own besides `X-Request-Id`.

### 6.8 Readiness and internal routes

They are reachable on the worker's port from the lab network and are never proxied by a gateway.

**`GET /ready/query`.** Whether this worker can answer searches on the published index state, by the rule of §12.2:

```json
{"ready": true, "worker_id": "n1-w1", "node": "n1", "design": "local", "generation": 1, "index_version": "g1-b28-3f2a9c1e", "books": 2800, "lag_seconds": 0, "reasons": []}
```

It answers `200` when `ready` is true and `503` otherwise, with the same body and, in `reasons`, one or more of `role_not_active`, `loading`, `lagging`, `grid_not_joined` and `grid_degraded`. It is sent as `application/json`.

**Documents of the node** (§4.6). The `{book_id}` of every route uses the parser in `common`.

| Request | Response |
| --- | --- |
| `PUT /internal/documents/{book_id}`, body `{"header": "…", "body": "…", "sha256": "…"}` | Writes both files atomically and answers `201` with `{"book_id": 1342, "node": "n3", "sha256": "…", "bytes": 726114}`, also when the node already had the same copy. `400` (`INVALID_PARAMETER`, `parameter: "sha256"`) if the digest is not the one of the content, and nothing is written |
| `GET /internal/documents/{book_id}` | `200` with `{"book_id": 1342, "header": "…", "body": "…", "sha256": "…"}`, the digest computed from the files as they are; `404` (`BOOK_NOT_FOUND`) if this node does not hold it |
| `GET /internal/documents/{book_id}/digest` | `200` with `{"book_id": 1342, "node": "n3", "sha256": "…", "bytes": 726114}`, without the text; `404` if this node does not hold it |
| `POST /internal/documents/{book_id}/replicate`, body `{"target": "n4"}` | Sends this node's copy to an alive worker of that node with the `PUT` above. `200` with what the target answered; `404` if this node does not hold it; `400` (`INVALID_PARAMETER`, `parameter: "target"`) if `target` is missing or names a node without an alive worker; `503` (`DEPENDENCY_UNAVAILABLE`) if the target did not acknowledge |

**`GET /internal/placement`.** What this worker holds, for data placement and memory reports (PDF §2.3 and §3.2) and integrity verification (§8.5). With `?gc=true` it asks the JVM for a collection before reading the heap. Because computing logical `published_*` metrics in design `grid` materializes owned keys and deserializes segments, this route must never be called inside timed search, indexing or fault-load measurement windows; it is called only at quiet boundaries (`empty`, `loaded`, `baseline` and `recovered`).

```json
{"worker_id": "n3-w1", "node": "n3", "design": "grid", "index_version": "g1-b28-3f2a9c1e", "heap_used_mb": 812.5, "documents": 1411, "document_bytes": 571204113,
 "local": null,
 "grid": {"members": ["n1-w1", "n2-w1", "n3-w1", "n4-w1"], "cluster_safe": true, "partitions_owned": 68,
          "entries_owned": 702311, "entries_backup": 699845,
          "metadata_owned": 700, "metadata_backup": 700, "owned_cost_mb": 96.2, "backup_cost_mb": 95.8,
          "published_entries_owned": 702311, "published_postings_owned": 4551220, "published_metadata_owned": 700}}
```

Every response carries `index_version`, the logical index state of this worker's role `query`, or `null` when that role is not active or has not loaded its first state yet.

`documents` and `document_bytes` are those of the worker's node: the books whose final header and body are both in its datalake (§4.6), and the bytes of both files. Every worker of one node reports the same, so a report takes one value per node.

In design `grid`, `local` is `null` and `grid` is computed strictly through Hazelcast 5.7.0's public API (never `com.hazelcast.internal.*`), separating physical and logical metrics:

- **Primary ownership and physical storage (`PartitionService` and `LocalMapStats`):** `members` (ascending `worker_id`), `cluster_safe` (`PartitionService.isClusterSafe()`: no migration running and every backup in sync), `partitions_owned` (from `PartitionService.getPartitions()`), `entries_owned`, `entries_backup`, `metadata_owned`, `metadata_backup`, `owned_cost_mb` and `backup_cost_mb` (aligned with `IndexMemoryResult`, §4.2). Physical counts include `WRITING` and `ABANDONED` entries awaiting GC and unreferenced metadata from abandoned or failed books.
- **Logical published counts (against this worker's current `Snapshot`):** `published_entries_owned` (owned `PostingKey` entries whose `batch_id` is in `snapshot.batchIds()`), `published_postings_owned` (sum of `PostingSegment.bookIds().length` over those published keys) and `published_metadata_owned` (owned `metadata-g<n>` keys whose `book_id` is in `snapshot.bookIds()`). When `index_version` is `null`, all three `published_*` fields are `null`; when `index_version` is an empty published generation (`g<n>-b0-e3b0c442`), they are `0`. The initial candidate implementation uses `IMap.localKeySet()` plus chunked `getAll()` (subject to `hazelcast.query.result.size.limit` if enabled; default `-1`); its heap viability in `W1`/`W4` is validated in F2/F3. If it proves inviable, logical verification moves to a single cluster-wide aggregation run once per `bench integrity` check (after verifying identical non-null `index_version` across all members), keeping `GET /internal/placement` limited to physical and partition metrics.
- With `?term=love` in design `grid`, the response adds `"term": {"term": "love", "partition": 113, "owner": "n3-w1"}` from `PartitionService.getPartition(term)`. This matches the postings partition because `PostingKey` implements `PartitionAware<String>` returning `term` (§4.2). Backup replication is reported via aggregate `entries_backup`, `metadata_backup`, `backup_cost_mb` and `HOST_AWARE` partition groups (§4.2).

In design `local`, `grid` is `null` and `local` is `{"batches": 28, "entries": 2809440, "postings": 18204881, "books": 2800}` while role `query` is active, or `null` otherwise.

**`GET /internal/time`.** `{"now": "2026-11-21T10:05:02.481Z"}`, the clock of the process. `bench` asks every node at the start and at the end of a run to record its offset from the operator machine (§9).

## 7. Search in `query`

**The index state.** A worker whose role `query` is active keeps one immutable index state behind an `AtomicReference`. A single thread refreshes it: when the role starts, on each `BatchPublished` and every `TARANTINO_SNAPSHOT_SECONDS`. Requests only read the reference, and the topic listener does not refresh: it asks that thread to.

1. Read `current.generation`. If it changed, build the state of the new generation from every `PUBLISHED` batch of `batches_g<n>`, and keep serving the old one until the new one is complete.
2. If it did not change, ask for the `_id` of the `PUBLISHED` batches and take the ones it did not have. Compare by `_id`, never by `published_at`: two simultaneous publications can write their dates out of order.
3. Make each new batch searchable as its design says (§11): in `local`, load its postings and its metadata into the local copy; in `grid`, where the entries are already in the maps, read only its `book_ids` and, from `metadata-g<n>`, the filter fields of its books. The filter fields of a book are its `author_terms`, `languages` and `year`.
4. Build a new state with `generation`, `batch_ids`, the set of `book_ids`, the filter fields of every book, `N = book_ids.size()`, its index version, the `GET /search/filters` summary and, in `local`, the index copy. When batches are added the summary only needs the new books; when the generation changes, it is recomputed in full.
5. Set the reference and write one `snapshot` line per batch added (§4.8).
6. Until it has its first state, the search routes answer `503` (`NOT_READY`) and `GET /ready/query` says `loading`.

**The index version** names a logical index state, so two answers can be compared only when they carry the same one: `g<generation>-b<number of batches>-<first 8 hexadecimal characters of the SHA-256 of the batch ids, sorted and joined with commas>`, as in `g1-b28-3f2a9c1e`. It depends on which batches are in the state, not on the order in which they were loaded or on the design. The hash is over the UTF-8 bytes of the 24-character ids, in ascending order, joined with `,`, in lowercase hexadecimal; a state without batches is `g<generation>-b0-e3b0c442`.

**A `GET /search` request.** It starts by validating the parameters in the order of §6.3. `SearchCommand` runs the same steps in both designs, through its ports.

1. Read the index state once and use it for the whole request. `N` comes from it, never from a count of a collection or of a map.
2. Get the terms of `q` with the `common` tokenizer, without repeats. If none is left, or `N` is 0, answer `200` with `total: 0`.
3. With filters, keep the books of the state whose filter fields match: every author word in `author_terms`, the code in `languages` and the year equal to `year`, with only the filters present. The state holds those fields, so this step reads nothing and is the same code in both designs. If none is left, `total: 0`.
4. Read, from the index of the design, the postings of those terms in the batches of the state: for each term and batch, its books and each `tf`.
5. Group in Java a `Map<String, Map<Integer, Integer>>` from term to book and `tf`. A book repeated within a term counts once and an error is logged, so `df(t)` is always the number of distinct books.
6. If any term has no books, `total: 0`. Otherwise, intersect starting with the term with the fewest books and, with filters, also with the ids from step 3.
7. Score each book with the sum of `(1 + ln tf) × ln(N / df)` over the terms, in the order of step 2, and sort by descending score and ascending `book_id`. `total` is the size of the intersection.
8. Cut the page `[offset, offset + limit)` and read its metadata through the `MetadataReader` of the design in a single read, answering in page order.

In Java, step 7 is `score += (1 + Math.log(tf)) * Math.log((double) N / df)` for each term. Since both designs run these steps on the same `tf`, `df` and `N`, for the same published batches they return the same books, in the same order, with the same `total`. `checks equivalence` (§9) verifies it on every instance against an oracle that uses neither design, before any speed is compared.

## 8. Failures

Two kinds of failure are tested, with different tools. A process that stops at a chosen transition is tested on one machine in CI (§8.2), as in Stage 2: it guards the conditional writes. A node that stops is tested on the lab cluster, under load, in both designs (§8.3 to §8.5): it is the chaos testing the PDF asks for. Availability and data integrity are measured and reported separately (PDF §5).

### 8.1 Declared tolerance and dependencies

What is replicated, how far, and what the cluster still depends on when every application service is replicated (PDF §2.3):

| What | Copies | Concurrent node losses it tolerates | Beyond that |
| --- | --- | --- | --- |
| Ingestion and indexing | Any worker can run `crawler` and `indexer` | All but one worker | Work waits in MongoDB |
| Search, design `local` | Every worker with the role `query` holds the whole index | All but one of them | No search |
| Search, design `grid` | Each partition on `1 + TARANTINO_GRID_BACKUPS` members | `TARANTINO_GRID_BACKUPS`, 1 | Partitions are lost: no instance is ready until a rebuild from the documents switches generation (§11.3) |
| Documents | `TARANTINO_DOCUMENT_REPLICAS` nodes, 2 | 1 | A book whose every copy is on stopped nodes is inaccessible until one returns: unavailable, not lost |
| Book and batch state | MongoDB replica set of 3 | 1 of `n1`, `n2`, `n3` | No writes: ingestion and indexing stop; search goes on with the state each instance has |
| Queues and topic | One backup, and `control` rebuilds them from MongoDB | Any | Messages are enqueued again |
| Reconciliation | `control` on 3 nodes, one leader | 2 of `n1`, `n2`, `n3` | Nothing is repaired until one returns |
| Discovery | Consul servers on 3 nodes | 1 of `n1`, `n2`, `n3` | The gateways keep their last upstreams and only nginx's own retries react |
| Entry point | A gateway on `n1` and one on `n2`, no shared address | The gateway a client does not use | That client has no service until it uses the other address |

- **Supported failure limit: one node, in both designs.** With any single node stopped, ingestion, indexing and search continue, and no acknowledged document and no published batch is lost. Every scenario beyond it is a limit test (PDF §5.1): its outage, incomplete results or data loss are results to explain.
- **Single points that remain.** The gateway a client chose, for that client; the majority of `n1`, `n2` and `n3`, which MongoDB and Consul both need; and the lab network itself.

### 8.2 Process-failure matrix (CI)

Each row is a test run by `integration-test.recovery <nn> [<design> [<take>]]` (§14.8). It brings up the development stack with three workers that run the three roles, causes the failure as the last column says, restarts what stopped without `TARANTINO_CRASH_AT` and ends with `bench recovery`, which checks that every seeded book ends `PUBLISHED`, that `GET /books/{book_id}` answers `200` for each, that `/search` finds each one exactly once, and that no book is in two published batches of the current generation. CI runs the thirteen rows in each design on every pull request to `main`, and rows 05 and 06 also with `TARANTINO_QUEUE_TAKE=plain`; those are test runs and are never committed.

| Row | What stops | What is left | Who notices | How it recovers | How to cause it |
| --- | --- | --- | --- | --- | --- |
| 01 | Role `crawler` while downloading | `DOWNLOADING` book with a lease | `control`, when it expires | Back to `QUEUED` and to the queue | `crawler:after-claim` |
| 02 | Role `crawler` after writing the copy of its node | The book on one node, still `DOWNLOADING` | `control`, when it expires | Back to `QUEUED`; whoever claims it downloads it or finds it on its own node, replicates it and finishes | `crawler:after-datalake-write` |
| 03 | Role `crawler` after the other nodes acknowledged and before `DOWNLOADED` | Every copy in place, still `DOWNLOADING` | `control`, when it expires | The same; the copies are overwritten with identical files | `crawler:after-replication` |
| 04 | Role `crawler` after `DOWNLOADED` and before enqueuing | `DOWNLOADED` book without a message | `control`: fewer messages than waiting books | Enqueued again | `crawler:after-downloaded` |
| 05 | Role `crawler` after taking a message and before claiming it | `QUEUED` book whose message is in an open transaction | Hazelcast, when it removes the worker's member | The transaction rolls back and the message is usually back in the queue for another worker; when Hazelcast does not give it back, and always with `plain`, `control` enqueues it again (step 4 of §5.3) | `crawler:after-dequeue` |
| 06 | Role `indexer` after taking the messages of a batch | `DOWNLOADED` books whose messages are in an open transaction | Hazelcast, when it removes the worker's member | The same: the transaction rolls back and the messages are usually back in the queue; when Hazelcast does not give them back, and always with `plain`, `control` enqueues them again (step 4 of §5.3), which is why `REQUEUE` is greater than `BATCH_TIMEOUT` | `indexer:after-dequeue` |
| 07 | Role `indexer` while writing a batch | `WRITING` batch, `INDEXING` books, half of its index entries written | `control`, when the batch expires | `ABANDONED`; its books go back to `DOWNLOADED` and to the queue, and what it wrote is deleted after `GC` | `indexer:during-batch-write` |
| 08 | Role `indexer` after publishing and before marking the books | `PUBLISHED` batch, `INDEXING` books | `control` | Completes the publication | `indexer:after-publish` |
| 09 | Role `indexer` after marking the books and before notifying | `PUBLISHED` batch without `BatchPublished` | Every role `query`, on its refresh | Searchable within `TARANTINO_SNAPSHOT_SECONDS` | `indexer:after-mark` |
| 10 | A worker paused longer than its leases | A zombie that may still write a book or a batch | `control`, when the leases expire | Its renewals and its conditional writes fail on `claim_id`; its atomic renames only replace files with identical ones; what it writes late belongs to an `ABANDONED` batch, which no search reads and `control` deletes | `docker pause` for longer than `TARANTINO_LEASE_SECONDS`, then `docker unpause` |
| 11 | The `control` leader | At most books in their new state without their `BookTask` | Another instance, which takes the leadership when the lease expires | It reconciles from Mongo and enqueues those books | `docker kill` of the leader, with two instances running |
| 12 | MongoDB, the single member of the development stack | No half-done transition: each one is a single write | Healthchecks; the routes that write answer `503` | When it comes back, everything continues from the last state | `docker stop` and `docker start` |
| 13 | A worker while it answers searches | Nothing: the role `query` does not write | Its Consul check fails and the gateway stops routing to it | The others serve; when it restarts, it loads its index state again and becomes ready | `docker kill` of one worker while `bench` queries `/search` |

**`TARANTINO_CRASH_AT`.** The first time the worker reaches the named point, it stops with `Runtime.getRuntime().halt(1)`, without hooks or `finally`. A point is `<role>:<point>`, because two roles share a name; the points are in `CrashPoints`, in `common`.

| Point | Where the worker stops |
| --- | --- |
| `crawler:after-dequeue` | After taking a message from `books-to-download` and before “Claim a book” |
| `crawler:after-claim` | After “Claim a book” and before downloading |
| `crawler:after-datalake-write` | After renaming the header and the body on its own node and before sending the copies |
| `crawler:after-replication` | After every other node acknowledged its copy and before “Finish a download” |
| `crawler:after-downloaded` | After “Finish a download” and before enqueuing in `books-to-index` |
| `indexer:after-dequeue` | After taking the batch's messages and before “Open a batch” |
| `indexer:during-batch-write` | After writing the metadata and the first 1,000 terms of the batch, and before “Publish a batch” |
| `indexer:after-publish` | After “Publish a batch” and before marking its books |
| `indexer:after-mark` | After marking its books `PUBLISHED` and before sending `BatchPublished` |

- Each row starts with `docker compose -f docker-compose.dev.yml down -v`, brings the stack up with `--env-file scripts/recovery/recovery.env`, `--scale worker=3` and `--scale control=2`, and takes the design and the take from its arguments, or else from `TARANTINO_INDEX_DESIGN` and `TARANTINO_QUEUE_TAKE`. At a crash point it waits for a worker to exit with code 1, for at most 120 s or the run fails, and brings it back without the variable.
- `scripts/recovery/recovery.env` keeps the short timing of Stage 2 and the §4.7 invariants: `TARANTINO_LEASE_SECONDS=6`, `TARANTINO_HEARTBEAT_SECONDS=2`, `TARANTINO_RECONCILE_SECONDS=3`, `TARANTINO_BATCH_TIMEOUT_SECONDS=5`, `TARANTINO_REQUEUE_SECONDS=10`, `TARANTINO_GC_SECONDS=60`, `TARANTINO_TMP_MAX_AGE_SECONDS=60`, `TARANTINO_SNAPSHOT_SECONDS=2`, `TARANTINO_READY_MAX_LAG_SECONDS=20` and `TARANTINO_INDEX_BATCH=5`.
- A crash between two points is recovered like one of the rows, as in Stage 2, and if Mongo or Hazelcast fail halfway through a job the worker does the same as after a crash: it drops the job without marking anything, the leases expire and `control` redoes it.

### 8.3 Node-loss scenarios (lab)

Every scenario runs in each design, with the roles of every worker at their default, on the configuration of its row. The nodes a scenario stops are fixed, so two runs of a scenario stop the same roles and the same supporting processes.

| Scenario | Configuration | Nodes stopped at the same instant | What they host | Within tolerance | Runs per design |
| --- | --- | --- | --- | --- | --- |
| `F1-one-node` | `W4` | `n3` | A worker, a MongoDB secondary, a Consul server and a `control` follower | Yes | 3 |
| `F1p-one-node-paused` *(cut from campaign)* | `W4` | `n3`, by pausing every process instead of killing it | The same | Yes | 1 |
| `F2-two-nodes` | `W4` | `n3` and `n4` | Two workers, one MongoDB secondary, one Consul server and one `control` follower | No: limit test | 1 |
| `F3-three-nodes` | `W6` | `n4`, `n5` and `n6` | Three workers and nothing else | No: limit test | 2 |
| `L1-majority-loss` | `W4` | `n2` and `n3` | Two workers, two of the three MongoDB members and Consul servers, a gateway and two `control` followers | No: limit test | 1 |
| `P1-worker-process` *(cut from campaign)* | `W4` | None: only the worker of `n3`, with `kill-process.sh n3 worker` | Its worker; `n3`'s MongoDB secondary, Consul server and `control` follower keep running | Yes | 1 |
| `C1-cold-restart` *(cut from campaign)* | `W4` | `n1`, `n2`, `n3` and `n4` | Every process of the cluster: the four workers, the replica set, the Consul servers, both gateways and the three `control` | No: limit test | 1 |

- `F3-three-nodes` runs only in a session with six nodes and the operator machine, which the lab allows when it is idle or the other groups agree. If no such session happens, the report lists the scenario with that reason (PDF §5.1). With fewer than six nodes, stopping three would stop two of `n1`, `n2` and `n3`, which is `L1-majority-loss`, not a test of where the data lives.
- `scripts/chaos/kill-node.sh <node>` stops a node: over SSH, it sends `SIGKILL` to every container of the node's Compose project at once, and the node's operating system keeps running. `restore-node.sh <node>` starts them again from the node's `~/tarantino/node.env` (§2.4). `pause-node.sh <node>` freezes every container of the project at once with `docker pause`, and `resume-node.sh <node>` thaws them with `docker unpause`. None of them needs root. `kill-process.sh <node> <process>` and `start-process.sh <node> <process>` do the same for one process: `worker`, `worker2`, `control`, `mongo`, `consul` or `gateway`.
- Each run records the kind of failure it induced: `stop`, `pause`, or `process` when one process is killed on a node that keeps running. `P1-worker-process` and `C1-cold-restart` go beyond what the PDF asks (§5.1): the first shows a worker, with its crawler and indexer, dying while its node and the supporting processes on it stay up, and the second a whole cluster that comes back from its disks, which in design `grid` empties the maps. A killed process refuses connections at once, while a paused one keeps them open and never answers, so it is found only by timeouts. The two are detected at different speeds and never share a figure. In §8.4 and §8.5, a node is stopped while the scenario keeps its processes killed or paused.
- Before the fault, each script prints into the run's `log.txt` its row of the table above and its line of the table below, for its design. A result is compared with what was printed before it. Both tables change only in a `SPEC.md` PR merged before the run.

**Expected behaviour, fixed before any run.** The bounds use the timing of `cluster/timing.env`.

| Scenario | Design `local` | Design `grid` |
| --- | --- | --- |
| `F1-one-node` | No failed search: a search sent to `n3-w1` is refused at once and retried by the gateway on another instance, until Consul takes `n3-w1` out of `query_ready` when its gossip marks `n3` failed (§12.1), plus one render. The books and the batch `n3-w1` held are taken over within `TARANTINO_LEASE_SECONDS` + `TARANTINO_RECONCILE_SECONDS`, and the messages it had taken and not claimed are back in their queues once Hazelcast removes its member. Every book with a copy on `n3` still has another, and gets a new one after `TARANTINO_REPAIR_SECONDS`. No data loss | Until Hazelcast removes `n3-w1`'s member and promotes its backups, searches with a term owned by `n3-w1` hit the 5 s remote deadline (`TARANTINO_PEER_TIMEOUT_SECONDS`) and fail with `503`; `fault-load`, whose client timeout is 2 s, records timeouts before receiving that `503`. With `http_503` in `proxy_next_upstream` and `max_fails=1 fail_timeout=10s` (§12.3), those `503` answers mark healthy surviving workers unavailable for `fail_timeout` (and trigger `NGX_BUSY` / `503 DEPENDENCY_UNAVAILABLE` if all are marked unavailable simultaneously) until `fail_timeout` expires and a subsequent client request succeeds; then partitions migrate while searches go on. Ingestion, indexing and documents as in `local`. No data loss |
| `F1p-one-node-paused` | As `F1-one-node`, except for the searches sent to `n3-w1` before Consul marks `n3` failed: `n3` accepts TCP connections and never answers. Three distinct outcomes apply: (1) `fault-load` times out at 2 s; (2) under nginx's default `proxy_ignore_client_abort off`, when the client closes its connection at ~2 s, nginx aborts the proxied connection early (`499`) without reaching `proxy_read_timeout` (7 s), without retrying and without incrementing `max_fails` on `n3-w1`, so `n3-w1` continues receiving round-robin requests until Consul marks `n3` failed (exact client-abort behavior of `fault-load` verified in F2/F3); (3) only a client that keeps the connection open past `proxy_read_timeout` (7 s) causes nginx to time out the upstream, increment `max_fails` (skipping `n3-w1` for 10 s per worker process, or per gateway with `zone`) and retry on another instance. When `n3` resumes, its Hazelcast member, removed after `TARANTINO_HAZELCAST_FAILURE_SECONDS`, joins again, and its worker finds its leases expired: its renewals and conditional writes fail on `claim_id`, and it drops those jobs and goes on without a restart, as in row 10 of §8.2. No data loss | As `local` for the gateway (including the `proxy_ignore_client_abort off` distinction on paused `n3-w1`) and the work. Besides, until Hazelcast removes `n3-w1`'s member and promotes its backups, a search on a surviving worker for a term owned by `n3-w1` waits up to `TARANTINO_PEER_TIMEOUT_SECONDS` (5 s) and times out at the 2 s load client (also subject to client abort vs. upstream `503` / `max_fails=1` depending on whether the client closes at 2 s); then backups are promoted and searches go on. When `n3` resumes, its member joins again and partitions migrate to it; no entry it brings back is read unless its batch is in the index state (§11.3). No data loss |
| `F2-two-nodes` | No failed search: two instances keep the whole index. Books whose two copies were on `n3` and `n4` are inaccessible until the restore, so those of tranche 2 wait as `DOCUMENT_UNAVAILABLE` and are indexed after it. No data loss | Partitions whose owner and backup were on `n3` and `n4` are lost, so every instance becomes degraded and every search fails with `503` until the restore and the rebuild of §11.3 switch generation. No acknowledged document and no state is lost: the index is rebuilt from the documents |
| `F3-three-nodes` | As `F2-two-nodes`, with three instances left | As `F2-two-nodes` |
| `L1-majority-loss` | MongoDB has no primary: every write stops, so ingestion, indexing and reconciliation stop and the operational routes answer `503`. Search goes on from the state each instance has. While Consul has no quorum the gateway of `n1` keeps its last upstreams, so at most one search fails every 10 s, when nginx tries the stopped instances again (§12.3). Everything resumes after the restore. No data loss | As `local` for the writes. Partitions are lost as in `F2-two-nodes`, so every search fails with `503` from the loss until the restore and the rebuild. No data loss |
| `P1-worker-process` | No failed search: a search sent to `n3-w1` is refused at once and retried by the gateway on another instance, until `n3`'s own Consul agent, still running, finds `n3-w1`'s check critical within `TARANTINO_CHECK_SECONDS` and its 1 s timeout, plus one render: sooner than in `F1-one-node`, where gossip has to mark the whole node failed. The books and the batch `n3-w1` held, its crawler's downloads and its indexer's open batch, are taken over within `TARANTINO_LEASE_SECONDS` + `TARANTINO_RECONCILE_SECONDS`, and the messages it had taken and not claimed are back in their queues once Hazelcast removes its member. No MongoDB or Consul election happens. `n3`'s documents stay on its disk, but no worker serves them, so they count as missing copies and get new ones after `TARANTINO_REPAIR_SECONDS`. After the restore `n3-w1` registers again, is ready and claims work. No data loss | Searches as in `F1-one-node`, since Hazelcast removes the member the same way whether its node is up or not. The books and the batch `n3-w1` held, its crawler's downloads and its indexer's open batch, are taken over within `TARANTINO_LEASE_SECONDS` + `TARANTINO_RECONCILE_SECONDS`, and the messages it had taken and not claimed are back in their queues once Hazelcast removes its member. No MongoDB or Consul election happens. `n3`'s documents stay on its disk, but no worker serves them, so they count as missing copies and get new ones after `TARANTINO_REPAIR_SECONDS`. After the restore `n3-w1` registers again, is ready and claims work. No data loss |
| `C1-cold-restart` | No service from `failed_at` until the cluster is back: the gateway of `n1`, where the load goes, stops too, so every request fails with a connection error. At the restore every process starts again from its own disk at once, in no order: the workers and `control` retry their startup until MongoDB and Consul answer, MongoDB elects a primary, and one `control` takes the leader lease, which expired during the window. Each worker with the role `query` loads the whole published index from MongoDB before it is ready, and searches return with the first ready instance plus one render. The books and batches in flight are taken over at the new leader's first reconciliation, since their leases expired during the window, and tranche 2 completes. Every acknowledged write was a journaled majority write and every document was renamed into place, and the nodes' operating systems keep running, so no data is lost; a power cut, which also loses what the page cache had not written, is not tested | No service from `failed_at` until the cluster is back: the gateway of `n1`, where the load goes, stops too, so every request fails with a connection error. At the restore every process starts again from its own disk at once, in no order: the workers and `control` retry their startup until MongoDB and Consul answer, MongoDB elects a primary, and one `control` takes the leader lease, which expired during the window. The maps come back empty: at the first refresh with the cluster safe, each member finds `metadata-g<n>` with fewer entries than the published books, marks the index degraded and answers `503` (§11.3); the `control` leader opens a rebuild, the indexers read every document again into the next generation, and searches return when it is switched in. The outage is the window plus that rebuild. The books and batches in flight are taken over at the new leader's first reconciliation, since their leases expired during the window, and tranche 2 completes. Every acknowledged write was a journaled majority write and every document was renamed into place, and the nodes' operating systems keep running, so no data is lost; a power cut, which also loses what the page cache had not written, is not tested |

### 8.4 A fault run

`scripts/chaos/<scenario>.sh <design> [--run <n>]` runs these steps and leaves a run in `benchmarks/runs/` (§9), for every run of its row in §8.3 or, with `--run`, only run `n`. Instants are on the operator machine's clock unless a step says otherwise.

1. **Healthy baseline.** `cluster/teardown.sh` and a fresh `cluster/deploy.sh <design> <configuration of the scenario>` with `TARANTINO_CANDIDATES=tranche1_ids.txt`: the first 2,000 books of `workload/corpus.sha256`, in its order. Wait until all are `PUBLISHED` and every alive worker with the role `query` is ready on the same index version. `checks equivalence workload/expected/tranche1-queries.json` and `bench integrity` must pass, or the run stops here, says so and does not count. `GET /internal/placement?gc=true` of every worker is saved as `placement/<worker>-baseline.json`.
2. **Load.** `bench fault-load` starts: `TARANTINO_FAULT_RATE` requests per second in an open loop, so that an outage shows as failed requests instead of fewer requests, to the gateway of `n1`, which no scenario but `C1-cold-restart` stops, with a 2 s timeout and no retry of its own. Every request is `GET /documents/{words}`: four in five take the next query of `workload/queries.txt`, its words joined with `+`, and one in five the next probe of `workload/expected/probes.json`. It runs until step 7 and stores every request (§9): while it runs, in `load/fault-load.csv`, uncompressed and flushed row by row in the order the requests end; when it stops cleanly, it writes `load/fault-load.csv.gz` and deletes the uncompressed file. If it ends any other way, the uncompressed file stays, there is no `.csv.gz` and the run does not count. `bench health` starts with it and writes `health.csv` until step 7, and so does `bench record`, under `nodes/`.
3. **Work in flight.** `POST /ingest/{book_id}` for each book of `workload/tranche2_ids.txt`, the other 800, one after the other. When 200 of them are `PUBLISHED`, `bench held` saves in `held.json` what the workers of the nodes about to stop hold: their `DOWNLOADING` books and their `WRITING` batches, read from MongoDB, and the processes and roles of those nodes, from `GET /control/workers` and `cluster/status.sh`. Then the fault is injected; `failed_at` is the instant right before the command.
4. **Window.** The nodes stay stopped, killed or paused, together for `TARANTINO_FAULT_SECONDS`.
5. **Restore.** `restore-node.sh`, or `resume-node.sh` after a pause, for each node; `restored_at` is the instant right before the first command.
6. **Declared recovery condition.** All four hold: every book of both tranches is `PUBLISHED`; every alive worker with the role `query` is ready on the same index version, the one `GET /index/status` reports; `GET /control/status` reports `under_replicated` 0; and the load has had no failed or timed-out request for 30 s, read from `load/fault-load.csv` over the 30 s of `scheduled_at` that end at the last request of its longest run of `sequence` from 1 without a gap: every request planned up to there has ended, however late the generator sent it. `bench fault <run dir> recovered` polls the four every second and writes `recovered_at`, the first instant all four hold. It gives up `TARANTINO_PHASE_TIMEOUT_SECONDS` after `restored_at`: `recovered_at` stays `null`, it says which condition did not hold and exits non-zero.
7. **Final checks.** The load, `bench health` and `bench record` stop first, so that none of these checks falls inside the measured load (§6.8): the period after has already had the 30 s of step 6. Then `bench integrity` (§8.5), `checks equivalence workload/expected/corpus-queries.json` on every instance, and `placement/<worker>-recovered.json` of every worker.
8. **Collect.** `cluster/collect.sh` runs, `bench integrity <run dir> work` adds the work checks to `integrity.json` (§8.5), and `bench availability` writes `timeline.csv` and the run's `summary.csv`; it refuses a run without `load/fault-load.csv.gz`. `bench usage` adds to `summary.csv` the resource use of every node and process in each period. The next run starts again from step 1: a fresh deployment is the comparable baseline between independent runs (PDF §5.1).

Why the probes: while tranche 2 is being indexed, `N` grows and the order of most answers changes with it, so they cannot be checked one by one. A probe is a single term found in 3 to 50 books of tranche 1 and in no book of tranche 2. With one term every score is the same factor `ln(N / df)` times `1 + ln tf`, so the books, their order and `total` depend only on each `tf` and never on `N`: every probe answer of the run, before, during and after the fault, is checked exactly. `bench oracle` takes the 20 such terms with the lowest SHA-256 of their text.

The load is split in three periods by `scheduled_at`, the instant the open loop planned each request: before, from its first request to `failed_at`; during, from `failed_at` to `restored_at`; and after, from `restored_at` to its end. Every second of the open loop plans `TARANTINO_FAULT_RATE` requests, whatever the generator managed to send, so every second of a period has requests to judge. A request with `error_kind` `saturated` or `cancelled` was never sent, or was cut by the end of the load: it counts only in `requests_saturated`, never as a failure, a timeout or in an outage. `bench availability` reports, in `summary.csv`:

| Metric | Unit | Definition |
| --- | --- | --- |
| `requests_ok`, `requests_failed`, `requests_timeout` | requests | Per period: answers with `200`; answers with another status, or a connection error; no answer within the 2 s timeout |
| `requests_saturated`, `start_lag_p99` | requests, ms | Per period: requests the generator dropped because it had no capacity left, and the p99 of `started_at` minus `scheduled_at` over the requests sent. A run with `requests_saturated` above 0 was limited by its generator, and `fault-summary` says so next to its figures |
| `gateway_retries` | requests | Per period: requests the gateway sent to a second instance, from its log (§4.8) |
| `stale_responses` | requests | `200` answers whose index version is of an older generation, or counts fewer batches than were published in that generation more than `TARANTINO_READY_MAX_LAG_SECONDS` before the request was sent. Publication instants come from the batches' `WRITING`→`PUBLISHED` lines, shifted by the indexer node's clock offset |
| `incorrect_responses` | requests | Probe answers whose `total` or ordered `book_id`s differ from `workload/expected/probes.json`, or whose body is not a search answer: the rows whose `probe` is neither empty nor `ok`. A `503` is a failed request, never an incorrect one |
| `unavailable_seconds`, `longest_outage_seconds` | s | Seconds of the load, by `scheduled_at`, in which at least one request was sent and none got a `200`, and the longest run of consecutive such seconds. A run had no observed interruption only if `unavailable_seconds`, `requests_failed` and `requests_timeout` are 0 in every period |
| `latency_p50`, `latency_p95`, `latency_max` | ms | Per period, over the `200` answers |
| `detection_seconds` | s | From `failed_at` to the first `routing` line of the gateway of `n1` without any worker of the stopped nodes, shifted by `n1`'s clock offset |
| `takeover_seconds` | s | From `failed_at` to the first claim, by a surviving worker, of a book of `held.json` or of a book of one of its batches: the earliest `to=DOWNLOADING` or `to=INDEXING` of one of them. Empty when `held.json` holds nothing, and the run says so; who took over each book is in `timeline.csv` |
| `books_retried`, `batches_abandoned` | books, batches | Books of `held.json` downloaded again, and batches of `held.json` that ended `ABANDONED` |
| `rejoin_search_seconds`, `rejoin_work_seconds` | s | From `restored_at` to the first answer of a restored worker in the load, by its `X-Tarantino-Worker`, and to its first claim, from its transition lines |
| `recovery_seconds` | s | From `failed_at` to `recovered_at`. A service that came back after an outage is reported with both numbers: it recovered, and it was not continuously available |

`timeline.csv` has one row per second of the load, with the answers, failures, timeouts, retries and stale and incorrect answers of that second, the workers in `query_ready`, the Consul state of each `tarantino-query` instance and the events of that second: the fault, the restore, each `role`, `leader`, `migration` and `partition-lost` line and each claim of held work. A figure can put the fault, the rerouting, the takeover and the return on one axis.

### 8.5 Integrity checks

`bench integrity <run dir>` reads MongoDB, the internal routes of every alive worker and the expected files of `workload/`, writes the documents, states and index checks into `integrity.json` and fails if any list it marks as data loss is not empty. The work checks need the transition lines, which a run only has once `cluster/collect.sh` has brought back its logs: `bench integrity <run dir> work` reads them, `held.json`, `fault.json` and MongoDB, adds `work` to that `integrity.json` and fails in the same way. The baseline of step 1 has no `held.json` and no work checks.

- **Documents.** For every book in `DOWNLOADED`, `INDEXING` or `PUBLISHED`: its `sha256` must equal the one in `workload/documents.sha256`, and every node of its `locations` is asked `GET /internal/documents/{book_id}/digest`. A copy is `ok` if the digest matches, `corrupt` if it does not, and `unreachable` if the node has no alive worker or none of its workers answers `200` or `404` within `TARANTINO_PEER_TIMEOUT_SECONDS`. The book is `ok` with as many good copies as §4.6 asks, `under_replicated` with fewer but at least one, `inaccessible` with no good copy while some copy is `unreachable`, and `lost` with no good copy while none is. `corrupt` and `lost` are data loss. `inaccessible` is the temporary kind and must be empty once the recovery condition holds.
- **States.** Every seeded or ingested book is `PUBLISHED`. No `book_id` is in two `PUBLISHED` batches of the current generation, and every `PUBLISHED` book is in a `PUBLISHED` batch of its generation.
- **Index.** Every ready instance reports the index version of `GET /index/status`. In design `local`, each ready instance's `local.entries`, `local.postings` and `local.books` from `GET /internal/placement` (§6.8) equal the summed `term_count`, summed `posting_count` and published books of the current generation's `PUBLISHED` batches. In design `grid`, `bench integrity` first waits until every member reports `cluster_safe` true and a non-null `index_version` equal to `GET /index/status`, asking every 5 s, because each answer computes the `published_*` counts on the member, and failing the check after `TARANTINO_PHASE_TIMEOUT_SECONDS`; only then does it sum `grid.published_entries_owned`, `grid.published_postings_owned` and `grid.published_metadata_owned` across all members, reading nothing but `GET /internal/placement`, and verify equality with the summed `term_count`, summed `posting_count` and published books (physical `LocalMapStats` fields are kept separately). `GET /books/{book_id}` answers `200` for every published book on every ready instance.
- **Work.** Every document and every index update acknowledged before `recovered_at` is in the final state: `missing` lists those that are not. A document is acknowledged at its book's `DOWNLOADING`→`DOWNLOADED` line and is in the final state while its book is `DOWNLOADED`, `INDEXING` or `PUBLISHED`; an index update is acknowledged at its batch's `WRITING`→`PUBLISHED` line and is in the final state while every book of the batch is `PUBLISHED`. `duplicated` lists a `book_id` in two published batches of the current generation. `stale` lists instances still on an older index version once the recovery condition holds. For each book and batch of `held.json`, how it ended: finished by its owner before the fault, taken over by another worker, or downloaded or indexed again, with the worker and instant from the transition lines. That is how unacknowledged work was retried or resumed (PDF §5.3). `missing` and `duplicated` are data loss.

`bench fault-summary <run dir>…` writes `fault-summary.csv`, one row per fault run, with the columns `scenario`, `design`, `run_id`, `configuration`, `nodes_lost`, `failure_kind`, `within_tolerance`, `interruption` and `data_loss`. `nodes_lost` is the number of nodes the scenario stopped, and 0 for kind `process`, whose node keeps running. `interruption` is `yes` when the run had an observed interruption by the definition of §8.4, and `data_loss` is `yes` when `integrity.json` lists any data loss. For each design the report states from it, separately, how many concurrent node losses were tested, which runs had no observed interruption and which had no observed data loss, each linked to its run (PDF §5.3).

## 9. Tests, experiments and runs

**Tests.**

- Each conditional write has a test with two claimants at once, on Testcontainers MongoDB, in the module that owns it.
- One contract test for the index: what an `IndexWriter` writes for a batch, the `PostingsReader` and the `MetadataReader` of the same design read back identically. Design `local` runs it on Testcontainers MongoDB and design `grid` on two Hazelcast members inside the test JVM, so a difference between the designs fails a unit test before it reaches the lab.
- Every Hazelcast feature the design relies on has a test on two members inside the test JVM: the compact and `IdentifiedDataSerializable` types, `PartitionAware` keys with `submitToKeyOwner`, `removeAll` by a key predicate, the partition-lost and migration listeners, `HOST_AWARE` backups, and the transactional take: an acknowledged message is gone for good, and one whose take is rolled back, or whose commit fails after `TARANTINO_TAKE_TIMEOUT_SECONDS`, is back in the queue (a member leaving before commit is measured by rows 05 and 06 of §8.2 and `queue-take`).
- Each role has a test that starts and stops it twice in one process, and the worker has one where an assignment changes its roles without a restart.
- The documents have a test with two workers on two temporary datalakes: a copy with a wrong digest is refused, a target that does not answer is replaced, and a book missing on the reader's node is fetched.
- The functional API checks live in `checks`, run through a gateway against a running deployment and validate every response against `api/openapi.yaml`. CI runs them, and `checks equivalence workload/expected/sample-queries.json`, on the development stack in both designs. The filters are covered there, in both designs, by `checks/expected.json`; on the lab, the equivalence covers the ranking over the whole corpus.
- The JMH benchmarks of Stage 2 stay in each module's `src/test/java` and run as before. Stage 3 adds none and its report cites none: its questions are about the cluster.

**The question, written before measuring (PDF §4.1).** For the 2,800 books of the corpus and keyword queries, what does a complete index copy on every search instance cost and buy against one index partitioned in the memory of the workers: in query throughput and latency, in memory and network per node, in the time from a published update to correct answers, and in what happens when nodes are lost, as the worker nodes go from one to four? Each script prints its hypotheses, with the numbers it expects, before its first trial, and the report keeps the ones that failed.

**Controls.** A pair of runs differs in the design and in nothing else:

| Held equal | How |
| --- | --- |
| Corpus | The 2,800 books of `workload/corpus.sha256`, from the mirror on each node, checked there before every run |
| Tokenizer and stopwords | The `common` tokenizer and `workload/stopwords.txt`, the same jar on every node |
| Query set | `workload/queries.txt`, in the same circular order for every client, each query sent as `GET /documents/{words}` with its words joined by `+` |
| Expected results | `workload/expected/`, computed once by `bench oracle` from the corpus cache, with the crawler's split and the `common` tokenizer and with neither design |
| Logical index state | `checks equivalence` passes on every instance, all on the same index version, before any search is timed |
| Resource budgets | The same `TARANTINO_WORKER_HEAP`, thread counts and `cluster/timing.env` on every node |
| Load | The same clients, split evenly between the gateways of `n1` and `n2`, and the same warm-up, window, timeout and repetitions, from the same operator machine |
| Routing and caches | The same gateway configuration and round-robin policy; no result cache anywhere and no caching in nginx |
| Documents | The same `TARANTINO_DOCUMENT_REPLICAS` and the same nodes, in the same order |

What cannot be equal is the design itself. These differences are listed in the report next to the results they affect:

- Where the postings live: in `local`, in MongoDB and again in the heap of every search instance; in `grid`, once in the heap of the members, plus their backups. Memory per node is compared with both counted.
- How an update reaches the searches: in `local`, every instance loads each batch from MongoDB; in `grid`, the batch is already in the maps. Freshness and indexing throughput include that difference.
- Where a query computes: in `local`, entirely on the worker that received it; in `grid`, partly on the members that own its terms, with one network round trip per term. Search latency includes it.
- What a lost node costs: a copy of the index in `local`, and partitions that must be promoted or rebuilt in `grid`. The fault scenarios measure it.

**Configurations.** Physical computers and service instances are reported separately (PDF §4.1). MongoDB, Consul, `control` and the gateways stay on the same nodes in all of them (§2.4).

| Configuration | Nodes with a worker | Worker processes | Instances of each service | Used by |
| --- | --- | --- | --- | --- |
| `W1` | 1: `n1` | 1 | 1 | `design-comparison`: the matched baseline of the scaling. It is below the two instances the deployment requires and is never shown as a deployed design |
| `W2` | 2: `n1`, `n2` | 2 | 2 | `design-comparison`: scaling by machines |
| `W3` | 3: `n1` to `n3` | 3 | 3 | `design-comparison`: scaling by machines; the start of `routing-trace` |
| `W4` | 4: `n1` to `n4` | 4 | 4 | `design-comparison`: scaling by machines; every other experiment, and the fault scenarios except `F3-three-nodes` |
| `W2P4` | 2: `n1`, `n2` | 4, two per node | 4 | `design-comparison`: process scaling, reported as such: the same instances as `W4` on half the computers |
| `W6` | 6: `n1` to `n6` | 6 | 6 | `F3-three-nodes` only |

In `W1` a book has one copy and a partition no backup, because there is one node: it measures the cost of one instance, not a redundant design. The professors accept a one-node baseline (November 24). `W2`, `W3` and `W4` are the three scaling configurations by machines the PDF asks for besides it (PDF §4.1), and `W2P4` puts the instances of `W4` on two computers, which separates what more processes give from what the network costs: the professors warn that the lab network is slow.

**Experiments.** Each one is a script that deploys what it needs, measures and writes its own run. Each experiment's script in `scripts/bench/`, and each `scripts/chaos/<scenario>.sh`, also takes `--dry-run`, which prints its hypotheses, or its expected behaviour (§8.3), and the trials or steps it would run, and runs nothing.

| Experiment | Script | Owner | Runs on | Measures (PDF §4.2) |
| --- | --- | --- | --- | --- |
| `design-comparison` | `scripts/bench/design-comparison.sh` | B | Both designs, `W1` to `W4`, and `W2P4` when `TARANTINO_CONFIGURATIONS` names it, `TARANTINO_REPETITIONS` each | Ingestion, indexing, search, resource use and the cost of the copies |
| `index-batch` *(cut from campaign)* | `scripts/bench/index-batch.sh` | B | Both designs at `W4` with `TARANTINO_INDEX_BATCH=100`, `TARANTINO_REPETITIONS` each, without search phases, against the `W4` trials of `design-comparison`, which have 250 | The batch size of the Stage 2 report, §7.3, on the cluster |
| `doc-replicas` *(cut from campaign)* | `scripts/bench/doc-replicas.sh` | A | Design `local` at `W4` with `TARANTINO_DOCUMENT_REPLICAS=1`, `TARANTINO_REPETITIONS` times, without search phases, against the `W4` `local` trials of `design-comparison`, which have 2 | What the second copy of every document costs |
| `grid-backups` | `scripts/bench/grid-backups.sh` | B | Design `grid` at `W4` with `TARANTINO_GRID_BACKUPS=0`, `TARANTINO_REPETITIONS` times, against the `W4` grid trials of `design-comparison`, which have 1 | The effect of replication on indexing, search, memory and network (PDF §3.2) |
| `index-freshness` | `scripts/bench/index-freshness.sh <design>` | B | Both designs at `W4` | Index freshness |
| `routing-trace` | `scripts/bench/routing-trace.sh <design>` | C | Both designs, from `W3` to `W4` | Discovery, readiness, rerouting and, in `grid`, rebalancing (§12.4) |
| `routing-readiness` *(cut from campaign)* | `scripts/bench/routing-readiness.sh <design>` | C | Cut from the official campaign under the §9 planning cut (`TARANTINO_ROUTING=liveness` stays supported by the gateway) | What routing by readiness avoids (§12.4) |
| `gateway-retry` *(cut from campaign)* | `scripts/bench/gateway-retry.sh <design>` | C | Cut from the official campaign under the §9 planning cut (`TARANTINO_GATEWAY_RETRY=off` stays supported by the gateway) | What the gateway's retry adds to availability (§12.4) |
| `role-rotation` | `scripts/bench/role-rotation.sh <design>` | D | Both designs at `W4` | The node-by-task matrix (§13.4) |
| `node-loss` | `scripts/chaos/<scenario>.sh <design>` | D | Both designs, on the configuration of each scenario (§8.3) | Recovery, availability and integrity (§8.4, §8.5) |
| `course-client` | `scripts/bench/course-client.sh <design> <path to load-test.jar>` | C | Both designs at `W4` | The course load client for its whole ramp, and whether its answers were the complete search |
| `local-comparison` | `integration-test.local-comparison`, which replaces `scripts/bench/local-comparison.sh` | B | The development stack on one computer: both designs with one to four worker processes, `P1` to `P4`, the whole corpus, `TARANTINO_REPETITIONS` each (below) | Indexing, search and resource use per process of both designs on one host, apart from every lab figure |
| `queue-take` | `integration-test.queue-take <take>` | D | The development stack on one computer, design `local`: rows 05 and 06 of §8.2, five times each, with each take (below) | How fast a message held by a worker that dies comes back, next to Stage 2's `activemq-persistent` |
| `lab-network` | `cluster/session.sh start` or `integration-test.session-start`, which run `bench network` | D | Every session, first, on all its computers | The network every other run of the session crossed (below) |

**A `design-comparison` trial**, named `design-<design>-config-<configuration>-rep-<n>`, and a `grid-backups` trial, named `backups-0-rep-<n>`, follow the same steps. An `index-batch` trial, `batch-100-design-<design>-rep-<n>`, which names its design because the experiment runs both, and a `doc-replicas` trial, `replicas-1-rep-<n>`, follow them without step 5:

1. `cluster/teardown.sh`, then `cluster/deploy.sh <design> <configuration>` with `TARANTINO_CANDIDATES=mirror`. `bench record` starts (below). `GET /internal/placement?gc=true` of every worker, before it has any data, is saved as `placement/<trial>/<worker>-empty.json`.
2. The leader seeds the corpus. Ingestion and indexing are measured from the transition lines until every book is `PUBLISHED`.
3. Wait until every worker with the role `query` is ready on the index version of `GET /index/status` and, in design `grid`, until the cluster is safe: no migration running and every backup in place. `bench ready` waits for both, asking every 5 s and reading `cluster_safe` from the placement of every worker only once every instance is ready. `placement/<trial>/<worker>-loaded.json` again, with the index loaded.
4. `checks equivalence workload/expected/corpus-queries.json` on every instance, saved as `equivalence/<trial>.json`. If it fails, the trial stops and nothing is timed.
5. One search phase per value of `TARANTINO_CLIENTS_LIST`: that many closed-loop clients on virtual threads, half on the gateway of `n1` and half on that of `n2`, send `GET /documents/{words}` with the queries of `workload/queries.txt`, for `TARANTINO_WARMUP_SECONDS` that are discarded and `TARANTINO_MEASUREMENT_SECONDS` that are stored. One request in 100 carries `X-Tarantino-Trace: 1`. After the last phase, `bench search-latency <run dir> <trial>` adds the search measures of every phase to `summary.csv`. Once every trial of the run is done, `bench ingest-throughput` and `bench coordination` add the ingestion and coordination of each.
6. `bench record` stops, `cluster/collect.sh` runs, `bench indexing <run dir> <trial>` adds the trial's `index_throughput` and `index_postings_throughput` to `summary.csv`, `bench copies <run dir> <trial>` adds its `index_memory`, `index_backup_memory` and `document_bytes` from the `empty` and `loaded` placement, `bench usage <run dir> <trial>` adds its resource use per node, process and phase, and `bench manifest trial` records the trial. `bench indexing` reads the `posting_count` of the published batches in MongoDB, so it runs before the next trial tears the deployment down. Each row of a trial in `summary.csv` names the trial's factors as its configuration, as `design=grid,config=W4` or `batch=100,design=local`, which is how `bench comparison` finds its cell.

The repetitions are interleaved: repetition 1 of every design, configuration and variant of the block, then repetition 2, so drift over a long session spreads across every configuration. `TARANTINO_REPETITIONS` is 3, because each trial deploys a cluster, and 5 if the trial durations measured in F4 show that it fits in the lab hours. Each script of block `comparison` takes `--repetition <n>` and then runs only the trials of that repetition, in a run of its own; without it, it runs every repetition, interleaved, in one run. `all.sh` calls the four scripts with repetition 1, then with repetition 2, and so on, and `bench comparison <run dir>…` reads every run of the block and writes its three files into a run of its own, `<…>-comparison-<commit>`, whose manifest lists the runs it read; it fails if they do not all come from one commit. It only reads runs, so it runs on any computer once every run of the block is on `dev`, from a clean commit of `dev`: its manifest names the block's commit next to its own, it reaches `dev` in an ordinary pull request reviewed by the owners of the four scripts, and it is official when every run it read is. The flags and the trial steps of the block live in `scripts/bench/comparison-block.sh`.

**Measures.** Each has one name and one unit in `summary.csv`, the same in both designs:

| Measure | Metric and unit | From, to and what counts |
| --- | --- | --- |
| Ingestion | `ingest_throughput`, books/s | From the first `to=DOWNLOADING` to the last `to=DOWNLOADED`. A book counts when every copy is acknowledged and “Finish a download” matched (§4.6) |
| Indexing | `index_throughput`, books/s; `index_postings_throughput`, postings/s | From the first `to=INDEXING` to the last batch `to=PUBLISHED`. A book counts when its batch is published; the postings are the `posting_count` of those batches |
| Whole pipeline | `pipeline_throughput`, books/s; `time_to_publication`, ms | From the first `to=DOWNLOADING` to the last batch published; per book, from the `enqueued_at` its claim to `DOWNLOADING` carried to its batch's publication, shifted by the clock offsets of both nodes |
| Search | `search_throughput`, successful requests/s; `search_latency_mean`, `search_latency_p95` and `search_latency_max`, ms; `search_errors` and `search_timeouts`, requests | Per clients value, over the measurement window. Successful means `200`, and the latencies are over the `200` answers; an error is any other status or a failed connection; a timeout is no answer within `TARANTINO_REQUEST_TIMEOUT_SECONDS`. The load generator never retries |
| Remote access, design `grid` | `local_task_roundtrip_us`, µs; `remote_task_roundtrip_us`, µs; `remote_task_exec_us`, µs; `remote_task_share`, % | From correlated `(request_id, term)` pairs with `status=ok` in the `task` lines of traced requests (§4.8): caller-observed `roundtrip_us` for `remote=false` and `remote=true`, owner-side `took_us` for `remote=true`, and share of `status=ok` tasks with `remote=true`. Failed, timed-out and orphaned task lines are excluded from latency percentiles and counted per search phase: `task_failures`, the calls whose `status` is not `ok`, and `task_orphans`, an `ok` call without its `term-postings` line or a `term-postings` line that no call matches. Differential costs (`remote_task_roundtrip_us − local_task_roundtrip_us`, or `roundtrip_us − owner_exec_us`) include queuing, serialization, scheduling, execution and transport, and are never reported as pure network RTT (which comes from `network.csv`) |
| Index freshness | `index_freshness`, ms, per eligible backend; `index_freshness_all`, ms | From a book's acknowledged update to the first correct answer of an eligible backend, and to that of the last of them (below) |
| Resource use | `node_cpu`, percent of one core; `node_memory`, MiB; `node_network_in` and `node_network_out`, MiB/s, and `node_network_in_mib` and `node_network_out_mib`, the MiB behind them; `process_cpu` and `process_memory` per process, the mean of the phase, and `process_memory_max`, its maximum | Per node and per window, from `nodes/<node>/host.csv` and `stats.csv`, by `bench usage <run dir> <trial>`: ingestion and indexing as one window, `phase=ingestion-indexing`, from the first download claim to the last batch published, on the clocks of the nodes that wrote those transition lines, which the offsets recorded at the end of the run bound; and each search phase, `clients=<n>`, from the first to the last request of its load file. In a fault run, per period, `period=before`, `during` and `after`, by `bench usage <run dir>` (§8.4). Each figure is one value per window: the mean of its samples, and for `process_memory_max` their maximum; `node_network_in_mib` and `node_network_out_mib` are the counters' difference between the first and the last sample of the window, and `node_network_in` and `node_network_out` that difference over the seconds between those two samples. Each process is a Compose service, `worker`, `worker2`, `control`, `mongo`, `consul` or `gateway`, so the supporting processes are reported next to the workers |
| Cost of the data copies | `index_memory` and `index_backup_memory`, MiB per worker; `index_store`, MiB per MongoDB member; `document_bytes`, MiB per node | `heap_used_mb` of `loaded` minus that of `empty` (§6.8), minus `index_backup_memory`: what the index costs in that worker's heap as owner or as a local copy; the backup part, `backup_cost_mb` of `GET /internal/placement`, 0 in design `local`; `index_size_mb` of `GET /index/status` in design `local`, which every member of the replica set stores; the `document_bytes` of each node |
| Rebalancing, design `grid` | `migration_seconds`, s; `migration_latency_p95`, ms | From `routing-trace`: how long each migration took, from its `migration` line, and the search p95 of the load while it ran, next to the p95 of the 30 s before it (§12.4) |
| Recovery | The metrics of §8.4 | From the `node-loss` runs |

**Index freshness.** `scripts/bench/index-freshness.sh <design>` deploys the design at `W4` with `TARANTINO_CANDIDATES=tranche1_ids.txt` and waits for tranche 1 to be published. Then it takes, one at a time, the first 30 books of `workload/tranche2_ids.txt` whose term in `workload/expected/book-terms.json` is in at most 100 books of the corpus:

1. Ask `GET /ready/query` of every worker. The eligible backends of this book are those that answer `200`.
2. `POST /ingest/{book_id}` through the gateway of `n1`, which must answer `202` with `QUEUED`; a book it does not queue as new is not timed. One thread asks `GET /index/status/{book_id}` there every 10 ms until it reads `PUBLISHED`: that instant is the acknowledged update. A book not acknowledged within 60 s of the `POST` is not timed either. A book is marked `PUBLISHED` right after its batch is published and before `BatchPublished` is sent (§5.1), so an instance learns of it only afterwards.
3. Meanwhile, one thread per eligible backend asks `GET /search?q=<the book's term>&limit=100`, at that worker's own address and not through a gateway, every 10 ms, until the book is in the answer: that instant is its first correct answer. A backend that has not shown the book 60 s after the update is recorded as `not_visible` and counted in `freshness_failures`.
4. The next book starts once every eligible backend has shown this one or given up.

Both instants are on the operator machine's clock, so no clock offset enters. `freshness.csv` keeps both instants and their raw difference for each book and backend. `index_freshness` pools the differences of every backend, counting as 0 a negative one, which only the resolution can produce; `index_freshness_all` takes, for each book that every eligible backend showed, the last of them: the moment every eligible backend answers correctly. `freshness_failures` counts backends: one for each book and backend that gave up. The report states the resolution, 10 ms plus one request.

**Local benchmark.** `integration-test.local-comparison [--repetition <n>] [--dry-run]`, which replaces `scripts/bench/local-comparison.sh`, compares the two designs on one computer, the one that runs it, with the development stack, built from the checkout's source: it runs from a clone after `mvn -DskipTests package`, and a package refuses it. Its `bench` and `checks` run inside the stack, as `docker compose run` of its `bench` and `checks` services, because only there are the instances reachable; `bench stats` and `bench manifest` run in the desktop service. Before the first trial it checks the mirror against `workload/corpus.sha256` in Java, and refuses to start while containers of another project run on the computer, which `bench stats` would count. Each repetition is one run `local-comparison`, whose trials `design-<design>-config-P<n>-rep-<repetition>` interleave both designs with one to four worker processes. Each trial starts the stack afresh with `TARANTINO_CANDIDATES=mirror` and `--scale worker=<n>`, waits until the corpus is `PUBLISHED` and every instance is ready (`bench ready` against the stack's gateway), runs `checks equivalence workload/expected/corpus-queries.json`, which stops the trial when it fails, then the three phases of `bench load` through the stack's gateway and `bench search-latency`, and collects the logs of `worker`, `control` and `gateway` into `logs/<trial>/local/` for `bench indexing`. `bench stats`, on the computer, records `nodes/local/stats.csv`, one row per container every second, for the whole run, and `host.csv` at the run's root; `bench usage` then reads each trial's windows, per process. `bench manifest` runs on the computer too, where `docker` is. `bench comparison` over the repetitions gives `comparison.csv`, `pairs.csv` and `scaling.csv` with `P1` as the baseline and every scaling of processes. Its figures come from one host, where every process and the load generator share the same cores, memory and disk and nothing crosses a network between nodes: they are compared with each other and never with a lab figure, and they show nothing about distribution across machines, which the lab's `e2e-<design>` and fault runs show.

**Lost messages.** `integration-test.queue-take <take>` brings up the development stack with `scripts/recovery/recovery.env` and `TARANTINO_QUEUE_TAKE=<take>` and runs rows 05 and 06 of §8.2 five times each. `integration-test.recovery-delay <run dir>…` runs `bench recovery-delay`, kept from Stage 2, which reads their transition lines into `recovery-delay.csv`: for each book a crash left behind, the seconds from the crash to its requeue by `control`, empty when there was none, and to its next claim, with their medians per row and take. With `local-comparison`, it is an official result not measured on the lab cluster: it measures how a message comes back, not how the cluster is deployed, and it stands next to Stage 2's single-host run `20261106-073911-recovery-delay-c1376c7` (§10). It runs from a clean commit of `dev`, outside `all.sh`, and its manifest names the computer.

**Expected results.** `bench oracle` computes them once from the corpus cache, with the crawler's split, the `common` tokenizer and the ranking of §7, and with neither design. Each answer is the `total` and the complete ordered list of `book_id`s, and `checks equivalence` reads every page of `limit=100` to compare them.

| File | Content |
| --- | --- |
| `workload/expected/corpus-queries.json` | Every query of `workload/queries.txt` over the 2,800 books |
| `workload/expected/tranche1-queries.json` | The same over the 2,000 books of `workload/tranche1_ids.txt` |
| `workload/expected/sample-queries.json` | The same over the 20 books of `workload/sample_ids.txt`, for CI |
| `workload/expected/probes.json` | The 20 probe terms of §8.4, each with its `total` and its first page of 20 books |
| `workload/expected/book-terms.json` | For each book of tranche 2, its term in the fewest books of the corpus, the first in alphabetical order on a tie, and in how many books it is, as `{"<book_id>": {"term": "<term>", "books": <n>}}` |

**The network.** `bench network <run dir>` runs on the operator machine. For every ordered pair of the session's computers, the operator machine included, it starts `bench network-server` on the second over SSH and `bench network-client` on the first, both from `tarantino-bench`: 1,000 round trips of 64 bytes on one TCP connection, then 10 s of bulk transfer on another. It writes `network.csv` with `from`, `to`, `rtt_p50_us`, `rtt_p99_us` and `throughput_mib_s`. Every run of the session names this run in its manifest, and the report puts each node's `node_network_in` and `node_network_out` next to the throughput its links reached, so a result limited by the network is called so.

**Recording resources.** `bench record <run dir>` runs on the operator machine and opens two SSH streams to every node of the deployment: `docker stats --format '{{json .}}'`, and a loop that prints `/proc/stat`, `/proc/meminfo` and `/proc/net/dev` every second. It writes `nodes/<node>/stats.csv`, the CPU and memory of each container, and `nodes/<node>/host.csv`, the CPU of the whole node in percent of one core, its memory in use and the bytes received and sent on `TARANTINO_INTERFACE_<node>`, each sample with the instant it arrived. The two streams carry under 1 KiB/s per node. A trial of block `comparison` records from step 1 to step 6, and a fault run from step 2 to step 7 of §8.4. From the desktop service the operator machine writes the same files from `monitor.node-samples containers` and `host` on every node seat (§14.7), started where `bench record` started and stopped where it was stopped, and `host.csv` has one more column, `source`, `host` or `docker-vm` (§14.4).

**Statistics.** As in Stage 2: the mean, the sample standard deviation and the half-width of the 95 % CI of the mean are over the repetitions of one configuration, one value per repetition, with Student's t for n − 1 degrees of freedom; p50, p95 and p99 are nearest-rank over the pooled values when the metric has them. `bench comparison` writes `comparison.csv`, the `summary.csv` rows with `design` and `configuration` in front; `pairs.csv`, with one row per configuration and metric: both means, their difference, the half-width of its 95 % CI and whether they differ; and `scaling.csv`, with each configuration's mean over that of `W1` for each design, and its kind, `machines` or `processes`. The CI of a difference uses Welch's t, with the Welch–Satterthwaite degrees of freedom, and `differ` is `yes` or `inconclusive`. The percentiles of `comparison.csv` are over the pooled raw values, and stay empty for a metric with one value per repetition. `scaling.csv` has no `W1` rows, and its ratio is empty when the mean of `W1` is 0. For `grid-backups`, `index-batch` and `doc-replicas` it writes the same `pairs.csv` against the `W4` trials of `design-comparison` of the same design, with the metrics each has. A difference smaller than its CI is reported as inconclusive, with the experiment that would settle it (PDF §4.3).

**Decision rule, fixed before measuring.** The design the report recommends is chosen by these steps, in this order. A step decides only where `pairs.csv`, or the fault summary for steps 1, 2 and 6, shows a difference between the designs; otherwise the next step is taken.

1. A design that fails `checks equivalence` in any trial, or that loses acknowledged data in a scenario within tolerance, is out.
2. In `F1-one-node`, a design with an observed interruption (§8.4) in any run loses to one without.
3. At `W4` with 32 clients, the lower `search_latency_p95`, and then the higher `search_throughput`.
4. At `W4`, the lower `index_memory` plus `index_backup_memory` per worker, and then the lower `node_network_in` plus `node_network_out` during the search phases.
5. The lower `index_freshness_all` at p95. `index-freshness` runs once per design, with no repetitions and no `pairs.csv` row, so this step decides only when the p95 of one design is below the p50 of the other.
6. In `F2-two-nodes`, the shorter mean `recovery_seconds`.

The report gives every step with its runs, says which one decided, where the chosen design has limits and what would change the decision. If no step decides, the report says so and names the experiment that would settle it.

**Runs.** Every figure in the report can be traced to a run: the footer of each table and chart carries its `run_id`, and the run keeps the command, the configuration and the raw data.

- `run_id` is `<YYYYMMDD-HHMMSS>-<experiment>-<short commit>`, as in `20261128-153000-design-comparison-3f2a9c1`. A run of one design adds it, as in `<…>-index-freshness-grid-3f2a9c1`. A fault run is `<…>-<scenario>-<design>-r<n>-<commit>`, as in `20261129-101500-F1-one-node-grid-r2-3f2a9c1`, and a process-failure run `<…>-recovery-<nn>-<design>-<commit>`. `bench fault-summary` writes into a run of its own, `<…>-fault-summary-<commit>`, as `bench comparison` does, whose manifest lists the runs it read.
- A run is official when it comes from one clean commit of `dev`, on the lab cluster, launched from the operator machine by its script in a session started at that commit, and reaches `dev` through the pull request of its session's branch `runs/<session_id>` (§2.4), which the owners of the experiments in it review. The runs of `bench comparison`, of `queue-take` and of `local-comparison` are the exceptions: they are official as their paragraphs say. A `local-comparison` run is official when it comes from one clean commit of `dev`, runs on a computer that runs nothing else, and reaches `dev` in a pull request that its owner reviews, with its manifest naming the computer. Other runs on the development stack are test runs and are not committed.
- Before `session.sh end`, the operator archives all of `benchmarks/runs` in `runs-<session_id>.tar` (`integration-test.session-end` writes it as `runs-<session_id>.zip`), copies it to a USB drive and uploads it to the team's Drive the same day. Each run's `gateway/` and `load/` files are kept in that archive outside GitHub. Report figures must cite files committed with the run.
- Scripts only start containers, launch jars and run commands on the nodes over SSH. The load generator, the checks, the recording and every result are Java, in `bench` and `checks`.
- Before measuring, a script checks the corpus of every node against `workload/corpus.sha256` and stops if one does not match.
- `benchmarks/figures.csv` maps every table and figure of the report to its runs, with the columns `item`, `caption`, `run_id`, `file` and `command`. `bench figures` fails if a `run_id` or a file it names is not in `benchmarks/runs/`, and CI runs it.
- The course load client is the professors' source code, given as a base for our load tests, with the address and other details ours to adjust (November 24). Our load generator in `bench` keeps its route and its words joined with `+`, and adds what §8.4 and this section measure. The client itself is not in the repository and runs unchanged except for its address: a `course-client` run records the SHA-256 of the jar it used and its command, `java -jar load-test.jar http://<address of n1>:<TARANTINO_PUBLIC_PORT>`, run with the Java of `tarantino-bench`. The client prints one line per minute; the gateway log of the run has every one of its requests. The jar the professors published, compiled in 2023, does not start on Java 25 (`NoClassDefFoundError: sun/misc/IOUtils`), so the jar the runs use is built without changes from their `JDK9+` source, with its jsoup and `words.txt`; its SHA-256 is `fed53e274468d61e478b21d6e3b56532ea9b7134b85b3fdabdb4f5ab0395155d`, which each run records, and `integration-test.course-client` and the campaign refuse any other jar. The client never ends: after its ramp, from 1 to 8 threads and from 100 ms to 1 ms of pause in about 13 to 14 min, `integration-test.course-client` stops its container at 15 min, kills it 30 s later if it has not stopped, and counts either as its end.
- A `200` is not all the professors check: the answers must be complete and come from the real search. So after the client stops, `checks documents <run dir>` asks every distinct `/documents/` path of that gateway log again, through the gateway and as `/search?q=` at every ready instance's own address, and fails unless every answer is `200` and all of them are equal. It writes `documents.json`.

| Run file | Content |
| --- | --- |
| `manifest.json` | `run_id`, commit, branch and whether the tree was clean, exact command, start and end, design and configuration, or per trial in a run with trials. The session: its `session_id`, the `run_id` of its `lab-network` run, its `cluster/inventory.env` and whether Docker runs rootless. The operator machine: CPU, cores, RAM, OS and its round-trip time to every node. For each node: name, address, CPU, cores, RAM, disk, OS, Docker version, its clock offset at the start and at the end, the processes it runs, and each worker with its `worker_id`, roles and thread counts. The network: the link speed of each node's lab interface and the round-trip times between nodes. Data placement and backups: `TARANTINO_DOCUMENT_REPLICAS`, `TARANTINO_GRID_BACKUPS`, the replica-set members and the Consul servers. The JVM and its flags per process, every `TARANTINO_*` variable, and the client concurrency, warm-up, window and repetitions |
| `corpus.json` | Corpus ids in order, their combined SHA-256 and the number of books and terms |
| `load/<trial>-<phase>.csv.gz` | One row per request of the load generator, with the columns `instant`, `path`, `status`, `latency_us`, `request_id`, `worker`, `node`, `index_version`, `computed_by` and `error_kind`: send instant, path, status, latency in µs, `request_id`, worker, node, index version and `X-Tarantino-Computed-By`, or the kind of error. The phase of a search phase is `clients-<n>`. In a fault or trace run, `load/fault-load.csv.gz`, with the columns `sequence,scheduled_at,started_at,completed_at,path,kind,status,latency_us,request_id,worker,node,index_version,error_kind,probe`, in the order the requests end: `sequence` numbers the requests in the order the open loop planned them, from 1 and without a gap, one row each, also for a request never sent; `started_at` is empty when the request was never sent; `kind` is `query` or `probe`; `error_kind` is empty with a `200`, and otherwise `http_error`, `timeout`, `connection_error`, `saturated` or `cancelled`; `probe` is empty unless a probe got a `200`, and then `ok`, `incorrect_total`, `incorrect_book_ids`, `incorrect_total_and_book_ids` or `invalid_body`. While the load runs, `load/fault-load.csv` (§8.4) |
| `tasks/<trial>-<phase>.csv` | Design `grid`: traced task records from `term-postings-rpc` correlated with `term-postings` by `(request_id, term)`: `request_id`, `term`, `status`, `target_owner`, `target_remote`, `owner`, `remote`, `caller_worker`, `caller_node`, `owner_node`, `roundtrip_us`, `owner_exec_us` and `postings` |
| `gateway/<trial>/<node>.log.gz` | Written by `cluster/collect.sh <run dir> <trial>` in runs with trials, and `gateway/<node>.log.gz` in runs without trials (`node-loss`, `routing-trace`): the nginx JSON request lines and `routing` lines of that gateway (§4.8, §12.3 and §12.4) used by routing/trace and availability analysis |
| `nodes/<node>/stats.csv`, `nodes/<node>/host.csv` | The samples of `bench record` |
| `logs/<trial>/<node>/<process>.log` | `docker compose logs --no-color --timestamps` of each process of each node; `logs/<node>/<process>.log` in a run without trials |
| `placement/<trial>/<worker>-<moment>.json` | `GET /internal/placement?gc=true` of each worker, `empty` and `loaded`; `placement/<worker>-baseline.json` and `-recovered.json` in a fault run |
| `equivalence/<trial>.json` | What `checks equivalence` compared: each instance, its index version and each query |
| `coordination.csv` | Queue wait, download, indexing and time to publication of each book, from the transition lines |
| `comparison.csv`, `pairs.csv`, `scaling.csv` | The run of `bench comparison` over block `comparison`: `design-comparison` and `grid-backups`, and the `pairs.csv` of `index-batch` and `doc-replicas`, as said above |
| `freshness.csv` | `index-freshness` only: one row per book and eligible backend, with both instants and their raw difference |
| `health.csv`, `routing.csv`, `trace.csv` | The Consul state of each `tarantino-query` instance every 200 ms, as `instant,worker_id,state,error_kind`, written by `bench health <run dir>` row by row until it is stopped: `state` is `passing`, `warning` or `critical`, the aggregate of the instance's checks, so an instance in maintenance, whose maintenance check is critical, or with any other status reads `critical`; a poll Consul answered with no instance is one row with only `instant`; and a poll Consul did not answer is one row without `worker_id` and `state`, with `error_kind` `timeout`, `connection_error`, `http_error` or `invalid_body`, as in `fault-load.csv`, the members of `query_ready` after each render, and the events of a routing trace (§12.4) |
| `matrix.csv` | `role-rotation` only: the node-by-task matrix (§13.4) |
| `held.json`, `timeline.csv`, `integrity.json` | `node-loss` only (§8.4 and §8.5) |
| `fault.json` | `node-loss` only: `scenario`, `design`, `configuration`, `stopped_nodes`, `failure_kind` (`stop` or `pause`) and `within_tolerance` of its row of §8.3, and `failed_at`, `restored_at` and `recovered_at` (§8.4), `null` until reached; `recovered_at` stays `null` when the recovery condition never held. The scenario writes it with `bench fault <run dir> start <scenario> <design> <configuration> <failure kind> <within tolerance> <node>…` at step 1, and `bench fault <run dir> failed`, `restored` or `recovered` at each of those instants, on the operator machine's clock; `recovered` polls the recovery condition until it holds (§8.4). `bench integrity`, `bench availability` and `bench fault-summary` read it |
| `fault-summary.csv` | The rows of §8.5 for the fault runs it was given |
| `course-client.log` | `course-client` only: the output of the course client |
| `documents.json` | `course-client` only: each path `checks documents` asked again, and the answers it compared |
| `recovery-delay.csv` | `queue-take` only: for each book a crash left behind, the crash, its requeue and its next claim |
| `network.csv` | `lab-network` only: the round trip and throughput of every ordered pair of the session's computers |
| `summary.csv` | The figures the report cites: metric, configuration, mean, sample standard deviation, half-width of the 95 % CI, p50, p95, p99 and unit |
| `charts/` | The run's XChart charts in PNG, each with its `run_id` in the footer |
| `runs.txt` | `campaign` only: each step, its exit code and its run folders |
| `log.txt` | Full command output, with the hypotheses or the expected behaviour printed before the first measurement |

A node's clock offset is measured by asking `GET /internal/time` of a worker or of `control` on that node five times and keeping the answer with the shortest round trip: the node's clock minus the midpoint of that round trip on the operator machine. A shift uses the offset measured at the start of the run, and the one at the end only for a node without the first; offsets are never interpolated, and the end one shows the drift. Any figure that subtracts instants of two machines says so, with the offsets of its run.

**The campaign.** `integration-test.campaign`, which replaces `scripts/bench/all.sh`, runs everything in four blocks, each also on its own with `--only <block>`, and writes `runs.txt` with each step, its exit code and its run folders; each step is an operation of §14.8 run in the same job. It refuses to start unless the operator machine's session (`TARANTINO_HOME/session.env`, §2.4) was started at the checkout's commit, that commit is on `origin/dev`, the checkout is clean outside `benchmarks/runs/`, and the operator machine exports no `TARANTINO_*` variable that a process would read, which leaves only `TARANTINO_REPETITIONS` and the desktop service's own `TARANTINO_HOME`, `TARANTINO_DESKTOP_PORT`, `TARANTINO_PEER_PORT`, `TARANTINO_DISCOVERY_PORT` and `TARANTINO_LAN_ADDRESS`. A clone answers through git; a package, built by CI only from `dev` and `main`, is on `origin/dev` by construction and clean while every file of `distribution.json` keeps its SHA-256, and its fault summary over every commit keeps only the runs of its own commit, since it cannot diff two commits. No node is asked over SSH: each trial's `deployment.seat-up` loads that commit's images and checks the node's mirror, and fails that step when it cannot. With `course-client` in the plan, the operator machine also needs `tarantino-bench` of the commit, which runs the course client. `--dry-run` prints the steps and checks those same conditions, read-only, refusing as a real run would, without running anything. `--design <design>` keeps the steps of blocks `behaviour`, `faults` and `six` for one design, and is refused with block `comparison`, whose scripts run both designs; `--script <script>`, which may repeat, keeps the steps of those scripts and is refused with blocks `faults` and `six`, whose `bench fault-summary` reads every run of the block. A `--script` that names no step, and filters that leave no step, are refused. Block `behaviour` needs `--course-client <path to load-test.jar>`, because the course client's jar is not in the repository.

1. `comparison`: `design-comparison` and `grid-backups`, their repetitions interleaved.
2. `behaviour`: for each design, `index-freshness`, `routing-trace`, `role-rotation` and `course-client`.
3. `faults`: for each design, `F1-one-node` three times, `F2-two-nodes` once and `L1-majority-loss` once, the two designs alternating run by run: the campaign runs `integration-test.fault <scenario> <design> --run <n>`, one run each. Then `bench fault-summary` over the runs of each design.
4. `six`: only in a session with six nodes, `F3-three-nodes` twice for each design, alternating, and `bench fault-summary` again over every fault run of each design.

`queue-take` runs outside the campaign, on the development stack. A block may span sessions, once the runs of the earlier sessions are on `dev`, since `bench fault-summary` reads the fault runs in the clone; a trial, a run and a repetition of `design-comparison` never do. Every block runs from one commit. Two blocks may come from different commits only if the diff between them touches nothing under `common/`, `worker/`, `services/`, `cluster/` or `workload/`; otherwise the earlier block runs again.

The campaign runs in about four and a half hours of lab time, on two clusters of five computers at once, each its own session (§2.4) whose manifests name its own computers; the report says that both clusters' traffic shared the lab network: block `comparison` and block `behaviour` of design `local`, but for its `role-rotation`, on one; block `faults`, block `behaviour` of design `grid` and that `role-rotation` on the other. To fit it, every planning cut is applied: `TARANTINO_MEASUREMENT_SECONDS` reduced from 120 to 30 and `TARANTINO_WARMUP_SECONDS` from 30 to 10 in every trial of both designs (§4.7); `gateway-retry` and `routing-readiness` removed from block `behaviour`; `C1-cold-restart`, `P1-worker-process` and `F1p-one-node-paused`, whose scripts stay for a later session; `doc-replicas`, `W2P4` and `index-batch`; the 64-client phase; the second and third runs of `F2-two-nodes`; and the second and third repetitions of `routing-trace` (§12.4). Never cut: `W1` to `W4` in both designs with three repetitions, `grid-backups`, `queue-take`, which needs no lab time, `checks equivalence` in every trial, `F1-one-node` three times in each design, and the integrity check of every fault run.

## 10. Earlier stages

Stage 1 is legacy, as it already was: its repositories are not modified and its report is not redone.

`stage_3` was created on November 19, 2026 with one commit, `Initial structure`, whose tree is `stage_2` `main` at `86c2c03`, without its history. Stage 2 stays as delivered: its repository is not modified, and its history and runs stay there, where the Stage 3 report cites them.

- Reused from Stage 2: the book and batch states, the conditional writes, the leases and their heartbeat, the reconciliation, the batches and generations, the rebuild, the API and its checks, the search algorithm, the tokenizer, the datalake layout, the crash points, the `bench` tools for manifests, statistics, coordination, recovery delay and charts, and the recovery scripts, which become the process-failure matrix (§8.2).
- Not moved to `stage_3`: the coordination modes `activemq`, `activemq-persistent`, `polling` and `orchestrator`, with their code, their Compose overrides, the internal routes on port 8082, their experiments (`broker-latency`, `coordination-cost`, `coordination-variants`, `publication-visibility`) and their `bench` commands. Stage 2 measured the five modes and kept `hazelcast` (Stage 2 report §5.2); Stage 3 carries only that one, with what its §7.3 added (the table below).
- Not moved either: the single-host `docker-compose.yml` and its overrides, nginx with Docker's resolver, the `main` of `crawler`, `indexer` and `query`, the search path that read postings from MongoDB on every request, and `benchmarks/runs/` of Stage 2, which the first commit of `stage_3` removes. The Stage 3 report cites a Stage 2 figure by its Stage 2 `run_id`.
- If an inherited test contradicts this file, this file wins.

What the Stage 2 report proposed for Stage 3, in its §7.2 and §7.3, and what Stage 3 does with each. The Stage 3 report keeps this table.

| What the Stage 2 report proposed | What Stage 3 does |
| --- | --- |
| Take each book inside a Hazelcast transaction committed after the claim and the job (Stage 2 report §7.3) | Done (§4.2), measured by `queue-take` (§9) |
| Requeue lost messages without waiting for their queue to empty (Stage 2 report §7.3) | Done: step 4 of §5.3 |
| Elect the `control` leader through a lease in MongoDB (Stage 2 report §7.3) | Done (§5.3) |
| Repeat `coordination-variants` with `activemq-persistent` on the cluster, and switch to it if the transactional queue does not close the gap (Stage 2 report §7.3) | Not done: on the lab its broker would keep every message on one node's disk, with no shared storage to fail over to and nothing kept between sessions, a single point the cluster could not replicate. `queue-take` compares the transactional take with Stage 2's `activemq-persistent` run instead |
| Batches of 250 books once the indexer has a larger heap (Stage 2 report §7.3) | Done: `TARANTINO_INDEX_BATCH` 250 (§4.7), checked by `index-batch` (§9) |
| Postings sharded by term across a sharded MongoDB (Stage 2 report §7.2) | Replaced by design `grid`, whose postings are partitioned by term in the members' memory (§11.3); design `local` keeps them in MongoDB, out of the request path |
| Crawlers on several nodes, each with its own disk (Stage 2 report §7.2) | Done: the documents on the nodes' disks, with their copies and `locations` (§4.6) |
| The datalake on storage every node mounts (Stage 2 report §7.2) | Not done: the lab has no shared storage and gives no root; the copies replace it |
| `query` on several nodes behind a load balancer, reading a replica set (Stage 2 report §7.2) | Done (§6.1, §12) |
| A Hazelcast cluster in which every queue item has a synchronous backup on another member (Stage 2 report §7.2) | Done, with a member in every worker (§4.2) |
| Queues partitioned by `book_id` (Stage 2 report §7.2) | Not done: the owner of a queue handles two messages per book, far below the 8,500 messages per second Hazelcast took in Stage 2 (`20261106-123534-broker-latency-b4667d8`) |
| MongoDB as a replica set with majority writes (Stage 2 report §7.2) | Done (§4.3, §5.1) |

## 11. Index designs

### 11.1 What a design changes

`TARANTINO_INDEX_DESIGN` selects the adapters behind five ports and nothing else. A deployment has one design: every worker and `control` carry the same value, “Create the pointer” records it, and a process with another value exits (§5.1).

| Port | Design `local` | Design `grid` |
| --- | --- | --- |
| `IndexWriter`, in `indexer` | `metadata_g<n>` and `postings_g<n>` in MongoDB, as in Stage 2 | The maps `metadata-g<n>` and `postings-g<n>` |
| `IndexFootprint`, in `indexer` | `storageSize` plus `totalIndexSize` of `metadata_g<n>`, `postings_g<n>` and `batches_g<n>` | The owned and backup entry memory of both maps that every member reports, plus `batches_g<n>` |
| `PublishedBatches`, in `query` | `batches_g<n>` in MongoDB | The same |
| `PostingsReader`, in `query` | The copy in this worker's memory | One `TermPostingsTask` per term, on the member that owns it |
| `MetadataReader`, in `query` | The copy in this worker's memory | The map `metadata-g<n>`: the page, a book's details and the filter fields of the books of a new batch |

The same in both: the batch as the unit of publication, “Publish a batch” as the one write that makes it visible, the generations and the rebuild, the index state and its version (§7), the filters, which run on the filter fields of the index state, and `SearchCommand`.

### 11.2 `local`: complete local index copies

- **Writing.** The indexer writes the batch's metadata to `metadata_g<n>` and its postings to `postings_g<n>`, with `bulkWrite`s of 1,000 terms of `replaceOne` with upsert by `term` and `batch_id`. Those documents are the versioned copies: a batch is one version step, complete before “Publish a batch” and never changed after it.
- **Distribution.** `BatchPublished` tells every search instance, and each one pulls the batch: `find({batch_id: B})` in `postings_g<n>` and the metadata of its `book_ids`. It builds an immutable segment, with the books and `tf` of each term as `int[]` and the metadata of its books, adds it to its copy and sets its new state. A missed message is covered by the periodic refresh.
- **A new or reassigned instance** loads every published batch of the current generation before it is ready. Nobody copies a file to it.
- **Reading.** A request reads only the memory of the worker that received it: no MongoDB and no other node.
- **Visibility rule.** An instance shows a batch once it has loaded all of it and set its new state, never a part. Instances load it at different moments, so for a short time they are on different versions (§6.7).
- **Cost.** Every worker with the role `query` holds the whole index in its heap, next to the copy in MongoDB, and a generation switch needs room for the old copy and the new one until the swap.
- **Node loss.** The other instances still hold everything. An instance that returns loads its copy again from MongoDB.

### 11.3 `grid`: a distributed in-memory index

- **Writing.** The indexer puts the batch's metadata in `metadata-g<n>` and its postings in `postings-g<n>`, with `putAll`s of 1,000 terms, one `PostingKey` and `PostingSegment` per term. MongoDB only gets the batch document.
- **Placement.** A term's entries live in the partition of that term, on one member, with `TARANTINO_GRID_BACKUPS` backups on members of other nodes (§4.2). `GET /internal/placement` says how many partitions and entries each member owns and backs up and where a given term is, and every run saves it.
- **Update propagation.** There is nothing to distribute: the entries are in the grid before the batch is published, and each search instance only adds the batch's id, its books and their filter fields to its state.
- **Visibility rule.** A search only asks for the batches of its state, and a state only has `PUBLISHED` batches, so the entries of a `WRITING` or an `ABANDONED` batch are in the grid and are never read.
- **Reading and computing.** For each term, the worker that received the request submits a `TermPostingsTask` to the member that owns the term, all at once. Each task reads, with one `getAll` in its own partition, the entries of its term for the batches of the state, and returns them with the worker and node that ran it. The receiving worker intersects and ranks. The filters run on the filter fields of the state (§7), and the page's metadata is one `getAll` on `metadata-g<n>`.
- **No partial answers and remote deadline.** A search request enforces a single monotonic deadline of `TARANTINO_PEER_TIMEOUT_SECONDS` across its remote coordinator waits (`TermPostingsTask` futures and page `metadata-g<n>.getAll`), consuming remaining time (`remainingNanos`) across phases. Any remote exception (including during an active partition migration) or deadline exhaustion returns `503` (`DEPENDENCY_UNAVAILABLE`) without partial results, which the gateway retries on another instance. This deadline bounds remote waits only: it does not interrupt local CPU work (tokenization, intersection, ranking) or HTTP serialization, and `Future.cancel(true)` does not guarantee stopping an already-dispatched Hazelcast task.
- **Rebalancing.** When a member joins or leaves, Hazelcast moves partitions and makes new backups while searches continue; the `migration` lines and the load of that moment measure what it costs (§12.4).
- **Loss beyond the backups.** When a partition of `postings-g<n>` or `metadata-g<n>` loses its owner and every backup, every member gets the partition-lost event and, from that moment, is degraded: its `GET /ready/query` says `grid_degraded` and its search routes answer `503`, so the gateways answer `503` instead of incomplete results, also while MongoDB has no primary. A member also becomes degraded when, at a refresh with the cluster safe, `metadata-g<n>` holds fewer entries than the books of the published batches, which is how a cluster where every member restarted finds out. A degraded member applies “Mark the index degraded”, retried on every refresh until it matches; the `control` leader then opens a rebuild (§5.3, step 7), the indexers read the documents again into the next generation, and a member stops being degraded when its state moves to that generation, which “Switch generation” makes current. The outage lasts as long as that rebuild, and a MongoDB without a primary delays it.
- **Refresh timeouts and transient Hazelcast faults.** On each refresh in design `grid`, `metadata-g<n>.getAll` runs on a dedicated single-thread refresh executor protected by a persistent single-flight guard released only in the `finally` block of the underlying `getAll` task (never when the caller times out at `TARANTINO_PEER_TIMEOUT_SECONDS`). Single-flight prevents accumulating blocked refresh calls, threads and queued tasks, and `refreshOrKeep()` preserves the last valid `Snapshot`, but neither guarantees that `query_ready` stays populated if an in-flight `getAll` stalls longer than `TARANTINO_READY_MAX_LAG_SECONDS` while the lag clock runs (§12.2). A transient `getAll` timeout, a temporarily unreachable member or an unsafe cluster (`!isClusterSafe()`) aborts the tick without marking `grid_degraded`.
- **Cost.** Each member holds its share of the index and of the backups in its heap, whatever roles it runs. During a rebuild the maps of two generations are in memory, until step 6 of §5.3 destroys the old ones.

### 11.4 The two designs side by side

| | `local` | `grid` |
| --- | --- | --- |
| Index placement | The whole index in every search instance, and in MongoDB | One index split by term over every member |
| Data copies | One per search instance, plus the replica set's | `1 + TARANTINO_GRID_BACKUPS` per partition |
| Update propagation | Each instance pulls each published batch | One write into the grid |
| A search sees an update | When its instance has loaded the batch | When its instance has the batch's id in its state |
| Where a query computes | On the worker that received it | The postings of each term on the member that owns it; intersection and ranking on the worker that received it |
| Network on a request | None | One round trip per term, and one for the page |
| A new search instance needs | To load every published batch | To join the cluster and read the batch ids |
| Node losses search tolerates | All but one search instance | `TARANTINO_GRID_BACKUPS` |
| Durable copy of the index | MongoDB | None: the documents, through a rebuild |

## 12. Discovery, readiness and routing

Consul knows which instances exist and which are healthy; the gateways route by what it says. It is never asked who owns a job or what is published.

### 12.1 Registration

Once MongoDB and Hazelcast answer and the worker is in `workers`, it registers itself with the Consul agent of its node, at `TARANTINO_CONSUL`, and retries until the agent answers. Nothing lists the instances by hand: a new or replaced instance is found because it registered (PDF §3.3).

| Service | Id | Check | Feeds |
| --- | --- | --- | --- |
| `tarantino-worker` | `<worker_id>` | `GET http://<host>:<port>/health` | The upstream of port 8081 for `/ingest/` and `/index/` |
| `tarantino-query` | `<worker_id>-query` | `GET http://<host>:<port>/ready/query` | The upstream of port 80 |
| `tarantino-control` | `control-<node>` | `GET http://<host>:7004/health` | The upstream of port 8081 for `/control/` |

- Each service carries `TARANTINO_ADVERTISE_HOST`, its port and, as metadata, `worker_id`, `node` and `design`. Its check runs every `TARANTINO_CHECK_SECONDS` with a 1 s timeout, and Consul removes a service that has been critical for ten minutes.
- A worker registers both of its services whatever its roles. Without the role `query` its readiness check fails and it gets no search; when the role is assigned the check passes and it does, with no new registration.
- A process that stops in order deregisters itself. One that is killed stays registered and critical, and one whose node disappears is marked failed by Consul's own membership.
- A node's checks run on its own agent, which stops with the node, so a stopped node is found by the gossip of the other agents. With Consul's default LAN settings, `probe_interval` 1 s and `suspicion_mult` 4, it is marked failed between 4 s and 24 s after its first failed probe at this cluster size, and every service on it turns critical at once. `routing-trace` kills a worker and not its node, so there the check itself fails, within `TARANTINO_CHECK_SECONDS` plus its 1 s timeout.

### 12.2 The readiness rule

`GET /ready/query` answers `200` only when all of these hold, and otherwise names the ones that do not (§6.8):

1. The role `query` is `ACTIVE` on this worker: `role_not_active`.
2. It has an index state for the generation it last read: `loading`.
3. No `PUBLISHED` batch it knows of has been waiting to become searchable here for longer than `TARANTINO_READY_MAX_LAG_SECONDS`: `lagging`. `lag_seconds` is the age of the oldest such batch, 0 when there is none.
4. In design `grid`, its Hazelcast member is in the cluster, `grid_not_joined`, and it is not degraded, `grid_degraded`: it has seen no partition of the current generation lost (§11.3), and `current.degraded_at` was not set at its last refresh.

So the check says whether the instance can serve the published index state, not only whether the process is up (PDF §3.3). The lag allows the moment in which a batch has just been published and no instance has it yet: without it every instance would turn unready at once on each publication.

If a refresh fails because MongoDB does not answer, the instance keeps its state and stays ready. Nothing is published while the replica set has no primary, so what it holds is the last state it could know of, and `X-Tarantino-Index-Version` says which. Search stays available when the state store is not: a declared choice, measured in `L1-majority-loss`.

In design `grid`, the six fault conditions are strictly distinguished:

1. Transient timeout of `metadata-g<n>.getAll`: tick aborted, last valid state preserved, lag clock stays active (turning `lagging` if lag exceeds `TARANTINO_READY_MAX_LAG_SECONDS`), never `grid_degraded`.
2. Temporarily unreachable member before Hazelcast eviction: same as (1).
3. Unsafe cluster (`!isClusterSafe()`): metadata completeness check skipped, last valid state preserved, lag clock stays active, never `grid_degraded`.
4. Local member not joined or not running: `grid_not_joined` (`503`), not `grid_degraded`.
5. `PartitionLostEvent` on `postings-g<n>` or `metadata-g<n>` of the current generation: immediate `grid_degraded` (`503`) and “Mark the index degraded”.
6. Verified metadata incompleteness while `isClusterSafe()` is true: immediate `grid_degraded` (`503`) and “Mark the index degraded”.

### 12.3 The gateway

Each gateway is one container, `tarantino-gateway`, in which nginx runs as a daemon and consul-template in the foreground, against the Consul agent of its node.

- consul-template renders `cluster/gateway/upstreams.ctmpl` into three nginx upstreams from the instances whose check passes, with the explicit health filter `|passing`: `query_ready` from `tarantino-query`, `workers` from `tarantino-worker` and `control` from `tarantino-control`. An upstream with no passing instance gets one placeholder server marked `down`, so nginx answers `503` (§6.6) instead of failing to load. Its `wait` is disabled, so every change renders at once.
- After each render consul-template runs `nginx -s reload` and writes the `routing` line of §4.8 with the members of `query_ready` in ascending order: the effective routing membership, with its instant.
- `TARANTINO_ROUTING` and `TARANTINO_GATEWAY_RETRY` (§4.7), read when the container starts, exist only for `routing-readiness` and `gateway-retry` (§9): `liveness` renders `query_ready` from `tarantino-worker` instead of `tarantino-query`, and `off` sets `proxy_next_upstream off` on port 80. Every other run keeps `readiness` and `on`.
- Every server of an upstream gets `max_fails=1 fail_timeout=10s`, identical in both designs (§9 controls). A concrete `worker_processes` value and whether a shared `zone` is declared on `upstream` blocks are explicitly pinned and approved together in `cluster/gateway/` and kept identical across both designs (without `zone`, failure counters are per nginx worker process; with `zone`, they are shared across workers; with `worker_processes 1`, omitting `zone` gives no inter-worker isolation). nginx balances round robin and caches nothing.
- Every upstream keeps idle connections to its instances, `keepalive 32` per nginx worker process with `keepalive_timeout 20s`, and `nginx.conf` sends HTTP/1.1 with an empty `Connection` header for them, so a proxied request reuses a connection instead of opening one. The instances keep Jetty's default idle timeout of 30 s, longer than the gateway's 20 s, so that an instance never closes an idle connection nginx may still reuse; changing either timeout is a change to this section.
- `proxy_connect_timeout 1s` and `proxy_read_timeout 7s` (maximum idle interval between two consecutive upstream reads, not a total request duration cap). On the public port (`TARANTINO_PUBLIC_PORT`), `proxy_next_upstream error timeout http_503` with `proxy_next_upstream_tries 2` and `proxy_next_upstream_timeout 15s` (limits the retry pass window, not total response duration). On the operational port `8081` (and any other operational endpoints that must not be retried), `proxy_next_upstream off` is set explicitly to override nginx's `error timeout` default.
- Because `proxy_ignore_client_abort` stays at nginx's `off` default (unless all four members decide otherwise), an impatient client (such as `fault-load` at 2 s) closing its connection before `proxy_read_timeout` (7 s) causes nginx to abort the proxied request (`499`) without retrying and without counting toward `max_fails`; only an upstream failure or `proxy_read_timeout` observed while the client connection remains open increments `max_fails`.
- Because `http_503` counts towards `max_fails=1 fail_timeout=10s`, `503 DEPENDENCY_UNAVAILABLE` answers returned by healthy `grid` workers during a single-node outage (before Hazelcast evicts the lost partition owner) mark those healthy workers unavailable for `fail_timeout`. In official open-source nginx (verified in `nginx` 1.27.5), if every server in `query_ready` is marked unavailable simultaneously, `ngx_http_upstream_get_round_robin_peer` returns `NGX_BUSY` without resetting `peer->fails` and without running any active health check: after `fail_timeout` elapses, a worker may select the server again for a subsequent client request, and the server recovers only if that request succeeds. `error_page 502 504 =503` translates internal `502`/`504` responses to RFC 9457 Problem Details (`code: "DEPENDENCY_UNAVAILABLE"`, `Retry-After: 5`, `X-Request-Id`). Changing `http_503`, `zone`, `worker_processes` or `proxy_ignore_client_abort` requires four-member agreement because it affects `F1p`, `routing-readiness` and `gateway-retry` (§8.3, §9).
- The translation of `/documents/{words}` is the one `rewrite` of §6.1, in `cluster/gateway/nginx.conf`, and `checks` verifies it against `/search`.
- `proxy_set_header X-Request-Id $request_id` on every proxied route and `add_header X-Request-Id $request_id always` on every server, so every answer carries the id of its line in the gateway log.

### 12.4 Routing traces

`scripts/bench/routing-trace.sh <design>` deploys `W3` with `TARANTINO_CANDIDATES=mirror`, so that `n4` runs no worker, and waits until the corpus is published. It starts the open-loop load of §8.4 through the gateway of `n1`, and `bench health`, which records the Consul state of every `tarantino-query` instance every 200 ms. Then it runs the four cases below in this order, once (§9 cuts the second and third repetitions). Before each case it waits until every worker the case starts from is ready on the index version of `GET /index/status` and, in design `grid`, the cluster is safe. At the end, `kill-process.sh n4 worker` takes the cluster back to `W3`; its events are recorded and not counted.

1. **A new instance joins.** `start-process.sh n4 worker`. Events: the command, `/health` of `n4-w1` answers `200`, its role `query` is `ACTIVE`, its `/ready/query` answers `200`, Consul reports it passing, it is in `query_ready`, it answers its first routed request.
2. **An instance becomes unavailable.** `kill-process.sh n3 worker`. Events: the command, the first request the gateway retried or failed because of it, Consul reports it critical, it is out of `query_ready`.
3. **It recovers.** `start-process.sh n3 worker`, with the events of the first case.
4. **A role moves.** `PUT /control/workers/n2-w1/roles` with `["crawler", "indexer"]`, then, once it is out of `query_ready`, with the three roles again: it leaves the pool and enters it again with its process running.

`bench trace` writes `trace.csv`, one row per event with its case, repetition, instance and instant and the seconds since the command, and adds to `summary.csv`:

- `join_propagation`, `leave_propagation` and `recover_propagation`, in s: from the command to the first `routing` line with, or without, that instance;
- `join_ready_seconds`, in s: from the command to the first `200` of its `/ready/query`, which in design `local` includes loading the whole index;
- `requests_failed_while_leaving`, in requests: failed or timed-out requests between the command of case 2 and the routing change;
- `requests_retried` and `requests_failed`, in requests, for each case: requests the gateway retried, and requests that failed or timed out, from the case's command to its last event;
- in design `grid`, `migration_seconds` and `migration_latency_p95` for each join and each leave, from the `migration` lines and the load, next to the p95 of the 30 s before the command: the effect of rebalancing (PDF §3.2).

With the `request_id`, worker and node of every request in `load/` and in the gateway log, the run shows the health states, the effective routing membership and the backend of each request on one timeline (PDF §3.3).

## 13. Workers and roles

### 13.1 Identity

A worker is one `worker` process. It has a `worker_id`, `<node>-w<k>`, and runs on a node, the physical computer in `TARANTINO_NODE`. Nodes, workers, processes per node and threads are four different counts, and every run reports them apart (§9). The registry of §4.3 is where a worker says who it is, where it runs and what it is doing; `cluster/status.sh` and `GET /control/workers` print it.

### 13.2 Assignment

Every worker has the code of the three roles. Which ones it runs is `roles_assigned` in its `workers` document:

- At its first registration it takes `TARANTINO_ROLES`. That variable is only the first assignment: a restart keeps what was assigned later.
- `PUT /control/workers/{worker_id}/roles` changes it with “Assign roles”, for any subset of `crawler`, `indexer` and `query`, the empty one included.
- Every `TARANTINO_WORKER_HEARTBEAT_SECONDS` the worker applies “Beat as a worker”, compares `roles_assigned` with what it runs, starts what is missing and stops what is extra, and reports `roles_active` on its next beat.

A worker takes another role with the deployed software and this mechanism: no source change, no new image, no restart and no file copied by hand (PDF §2.2). `control` never changes an assignment by itself.

### 13.3 The life of a role

Each service implements `Role`, from `common`: `name()`, `start()`, `stop()` and `state()`, one of `STOPPED`, `STARTING`, `ACTIVE` and `STOPPING`. Every change writes a `role` line (§4.8).

| Role | `start()` | `stop()` |
| --- | --- | --- |
| `crawler` | Starts the `TARANTINO_PARALLEL_DOWNLOADS` download workers | Each worker finishes the book it holds and exits; a message it had taken and not claimed is enqueued again by `control` |
| `indexer` | Starts the batch loop | It finishes the batch it has open, or leaves it to expire if it loses its lease, and exits |
| `query` | Starts the index thread; the role is `STARTING` until its first index state is set, and only then `ACTIVE` | `GET /ready/query` fails at once, so the gateways stop routing to it; then the index thread stops and the local copy is released |

Whatever its roles, a worker is a Hazelcast data member, answers the operational routes, stores and serves the documents of its node, and cleans the orphan `.tmp` files of its datalake.

A worker that gets `indexer` needs no book on its own node: it reads each one from a node that holds it (§4.6). A worker that gets `query` loads the index state of its design by itself (§11). That is how a newly assigned worker reaches the documents and the index it needs (PDF §2.3).

### 13.4 The node-by-task matrix

`scripts/bench/role-rotation.sh <design>` produces the matrix the PDF asks for (§2.2): every worker performs each of the three tasks while it is the only worker assigned to it, so no other worker can take its share.

1. Deploy `W4` with `TARANTINO_CANDIDATES=none` and give every worker an empty list of roles.
2. Four rounds, `r` from 0 to 3. In round `r` the worker of `n<i>` gets the entry at position `(i − 1 + r) mod 4` of `crawler`, `indexer`, `query` and an empty list, through `PUT /control/workers/{worker_id}/roles`. So each round has exactly one worker per role and one with none, and over the four rounds every worker has each role once.
3. In each round, once every worker reports its assignment in `roles_active`: `POST /ingest/{book_id}` for the books at positions `100r + 1` to `100r + 100` of `workload/tranche1_ids.txt`, wait until they are `PUBLISHED`, then send 100 searches, the queries of `workload/queries.txt` in circular order, with `X-Tarantino-Trace: 1`, through the gateway of `n1`.
4. `bench matrix` reads the logs and the load of the run into `matrix.csv`: one row per worker and task, with `node`, `worker_id`, `task` (`ingestion`, `indexing` or `search`), `round`, `assignment`, `count`, and the evidence of the first operation it performed: `evidence_id`, which is the `book_id` of its first `to=DOWNLOADED`, the `batch_id` of its first batch `to=PUBLISHED` or the `request_id` of its first answer, its instant, and the log file and line where it is.

The run fails if a cell of the matrix is empty. The supporting infrastructure is listed apart, from `manifest.json`: the gateways, Consul, the replica set and `control`, each with its node.

## 14. Distribution, enrollment and operations

The cluster is also operated from a downloadable application, so that a lab computer only needs Docker to take part. Every computer of a group runs the same application, the desktop service, which enrolls it, brings up the processes of its seat and, on the operator machine, deploys, measures and breaks the cluster with the same Java operations the CLI runs. Nothing on the host needs Bash, WSL, Git Bash, SSH or GNU tools: the desktop service talks to Docker with separate process arguments and to the other computers over HTTP.

### 14.1 The package

| Artifact | Content |
| --- | --- |
| `tarantino-desktop-<version>-<os>-<arch>.<ext>` | `<os>` is `windows`, `linux` or `macos`, `<arch>` is `x64` or `arm64`, and `<ext>` is `zip` on Windows and macOS and `tar.gz` on Linux. A `jpackage` application image with its own Java 25 runtime, the `front-end` jar and its dependencies, `cluster/`, `workload/` and `distribution.json` |
| `SHA256SUMS` | The SHA-256 of every artifact of the release |

- `.github/workflows/desktop.yml` builds one artifact per system and architecture on a runner of that system, on every push to `dev` and `main` and on every pull request that touches `devops/`, `services/front-end/` or the workflow. On `dev` and `main` it publishes them, with `SHA256SUMS`, in the GitHub release `desktop-<short commit>`, a prerelease; on a pull request it keeps them as workflow artifacts only.
- `distribution.json` holds `version`, `commit`, the full 40-character SHA it was built from, `built_at` and `files`, the SHA-256 of every file of the image outside the runtime. The images the package deploys are `querytarantino/<image>:<commit>` (§2.4).
- Its version is `3.<run number>.0` of the workflow, because `jpackage` takes only numbers.
- The workflow builds the desktop jar, runs `delivery.stage <directory> <version>` from the clone and packs that directory with `jpackage --type app-image`. The operation copies the jar, `cluster/` and `workload/` without what git ignores there, and writes `distribution.json`; it refuses a package, a JVM that did not start from the jar and a directory that exists. The runtime holds `java.se`, `jdk.unsupported`, `jdk.management`, `jdk.httpserver`, `jdk.net`, `jdk.zipfs`, `jdk.charsets`, `jdk.localedata`, `jdk.naming.dns` and `jdk.crypto.cryptoki`, with `bin/java` kept, plus `jdk.crypto.mscapi` on Windows, where the service trusts the certificates Windows trusts (`javax.net.ssl.trustStoreType=Windows-ROOT`), as a proxy or an antivirus that inspects TLS needs.
- The launcher passes `tarantino.distribution`, the image's application folder, which holds `cluster/`, `workload/` and `distribution.json`. `bench` and `checks` read `workload/`, `cluster/` and `benchmarks/` from the working directory, so a service started anywhere else starts again in that folder with the same options and arguments, with `javaw` on Windows, and ends with its exit code. The CLI of §14.2 is `bin/query-tarantino <area> <operation>` on Linux, `query-tarantino.exe` on Windows, a second launcher with a console, and `Query Tarantino.app/Contents/MacOS/Query Tarantino` on macOS.
- The launcher, `Query Tarantino` on Windows and macOS and `bin/query-tarantino` on Linux, starts the desktop service and opens `http://127.0.0.1:<TARANTINO_DESKTOP_PORT>/` in the default browser. A second launch on the same computer only opens the browser: the first one holds the port.
- The page starts with the prerequisites, each `OK` or with the concrete action that fixes it and the button `Reintentar`: Docker installed, its daemon answering, Compose v2, the free ports of §14.4, the free disk and RAM of the `session.sh start` checks (§2.4) and an IPv4 address on the LAN. What needs permissions, such as installing Docker or opening the firewall, is shown and never done: the service runs without administrator rights. Once all of them pass, the page reaches `Configurar este equipo`.
- Launching again keeps everything in `TARANTINO_HOME`: the machine identity, the group, the seat, the jobs and the runs.

### 14.2 The desktop service

`devops/` holds the operations and `services/front-end/` the service that runs them:

| Module | Operations |
| --- | --- |
| `devops/core` | What every operation shares: the operation contract, the jobs and where they are kept, the desktop service's home and the runner of `docker` processes |
| `devops/builds` | The corpus mirror, `builds.fill-cache` (§4.7) |
| `devops/integration-test` | End to end, equivalence, the process-failure matrix (§8.2), the fault scenarios (§8.3), the experiments (§9) and the campaign |
| `devops/delivery` | The input of `jpackage`, `delivery.stage` (§14.1) |
| `devops/deployment` | Installation, groups and seats (§14.3), the inventory, the configuration, the corpus, deploying, stopping and restoring nodes and processes |
| `devops/monitor` | Readiness, progress, logs, metrics, the library (§14.6) and the runs |
| `services/front-end` | The desktop service: the launcher, the CLI, the admin API, the peer API and the web interface (§14.5) |

- Each operation has one name, `<area>.<operation>` as `deployment.deploy`, and runs the same Java code from the CLI, `query-tarantino <area> <operation> <argument>…`, and from the admin API, `POST /api/operations/<area>.<operation>` with `{"arguments": […]}`. Both start a job.
- A job is `{"job_id", "operation", "arguments", "group", "status", "started_at", "ended_at", "exit_code", "run_ids"}`, with `status` `RUNNING`, `SUCCEEDED` or `FAILED`. Its JSON and its full log are written to `TARANTINO_HOME/jobs/<job_id>/` as it runs, so a reloaded page or a restarted service finds it; a job that was `RUNNING` when its service stopped is `FAILED` with `exit_code` 130 at the next start. `GET /api/jobs`, `GET /api/jobs/<job_id>` and `GET /api/jobs/<job_id>/log?from=<byte>` read them.
- One group runs one job that changes its deployment at a time: deploying, tearing down, a fault, an experiment and the campaign each take the group's lock, held by its operator machine, and a second one is refused with `409` (`GROUP_BUSY`) and the job that holds it. Two groups never share a lock, so group `B` can start a job while group `A` runs one.
- `bench` and `checks` run inside the desktop service's JVM, from their own jars, with the arguments and environment their tools take (§9): the environment of the group's last `deployment.deploy`, which it keeps in `TARANTINO_HOME/deployment.env` as `deploy.sh` kept `cluster/deployment.env`. What they and the threads they start print goes to the log of the job that ran them. Their output files are the same, in the same `benchmarks/runs/<run_id>/`.
- Every process the desktop service starts is `docker` with its arguments as a list, never a shell command line.
- The model, ports, adapters and commands of §3 apply to every module of `devops/` and to `services/front-end`.

### 14.3 Groups and seats

A group is one cluster: five computers, the operator machine and `n1` to `n4`. Its name is `A` or `B`, so two groups can share a LAN and run at the same time, each with its own `n1`. Which index design it runs is a property of its deployment (§2.4), never of its name.

| Seat | Processes (§2.4, configuration `W4`) |
| --- | --- |
| Operator | The desktop service's operations, `bench`, `checks` and the load generator. It runs nothing under test |
| `n1`, `n2` | `worker`, `control`, `mongo`, Consul server and `gateway` |
| `n3` | `worker`, `control`, `mongo` and Consul server |
| `n4` | `worker` and Consul client |

- **Identity.** Each computer's desktop service creates `machine.json` once, with a random `machine_id` and `machine_key`, and keeps it. The key authenticates its own requests to its group.
- **The group's registry.** The computer that creates the group keeps its registry, `group.json`: `group_id`, `name`, `revision`, `created_by`, `design`, `local` when the group is created and changed only by `deployment.deploy` (§14.7), and its `members`, each with `machine_id`, `hostname`, `address`, `joined_at`, `seat` (`null` while pending), `seat_state` and `roles`. Every change is one compare-and-set on `revision` under the registry's lock, written to `group.json.<uuid>.tmp` and renamed with `ATOMIC_MOVE`. The other members keep a copy, refreshed every 2 s, and their own `membership.json`, so a restarted computer recognises its group and its seat even while the registry's computer is down; it then cannot change seats until that computer is back.
- **Discovery.** Each desktop service with a group sends, every 2 s, one UDP datagram to the broadcast address of its LAN, port `TARANTINO_DISCOVERY_PORT`, with `{"group_id", "name", "registry", "members", "seats"}`, and listens on that port. A group not heard for 10 s disappears from the list. Where broadcast is blocked, a computer joins with the code the group's page shows, `<registry address>:<peer port>/<group_id>`, or with the registry's address alone.
- **Step 1, choosing a group.** No role and no seat yet. Without groups: `No hay grupos disponibles` and `Crear un grupo`, which creates `A`, or `B` if `A` is on the LAN, and shows at once its card: its name, `1 de 5 equipos`, the computer that created it and `Puesto pendiente`. Creating a group does not make its creator the operator. With groups: each one with its name, its occupation, `<n> de 5 equipos`, its members with their seats and active roles, `Unirme` while it has room, and `Crear otro grupo` while `A` or `B` is free. A computer belongs to one group at a time.
- **Step 2, choosing a seat.** The five seats, each `libre`, `pendiente` (taken, its processes not running yet) or `ocupado`, with the processes it brings and what the group still lacks. A seat is claimed with one compare-and-set: of two computers that claim it at once, one gets it and the other gets `409` (`SEAT_TAKEN`) with the current registry, and chooses again. A computer keeps its seat across restarts; it gives it back with `Dejar el puesto`, once its processes are stopped.
- **Bringing up a seat.** Once a seat is claimed, its desktop service prepares it: the images of the package's commit (§14.4), the corpus mirror checked against `workload/corpus.sha256` (§2.4), and `TARANTINO_HOME/node.env` with the environment `deploy.sh` derives (§2.4) from the members' addresses. A seat that needs `n1`, `n2` and `n3` to have addresses, which is every node seat because of `TARANTINO_MONGO_URI`, waits with `Puesto guardado · esperando a <seats> para completar el quórum`, and starts when the last of them joins. The desktop service of `n1` runs `cluster/mongo/init-replica-set.js` with `TARANTINO_ACCEPT_ELECTED_PRIMARY=true` once the three `mongo` answer. The group's first computer can create it before any MongoDB or Consul exists.
- **What is shown is what runs.** The leader is `leader` of `GET /control/status` and the primary is the one `mongo` reports, never assumed from the seats.
- **Step 3, application roles.** For a seat with a worker, one card per role, from `GET /control/workers` and `GET /control/status`: `Crawler · Explorador` (`Descarga libros y guarda sus copias. Sin un crawler activo, dejan de entrar libros nuevos`), `Indexer · Archivista` (`Convierte libros descargados en un índice consultable. Sin un indexer activo, los libros nuevos quedan pendientes de aparecer en las búsquedas`) and `Query · Bibliotecario` (`Atiende búsquedas sobre el índice publicado. El gateway necesita al menos una instancia preparada para servirlas`). A card is marked needed when no alive worker of the group has that role active. A worker may take several; a change is `PUT /control/workers/{worker_id}/roles` (§6.5), and the card shows `roles_assigned` and `roles_active` until the heartbeat confirms it (§13). The operator seat shows its operations instead. An experiment applies and records the roles its configuration needs, as its script does (§9).

### 14.4 Ports, nodes and Docker

| Port | Bound to | What |
| --- | --- | --- |
| `TARANTINO_DESKTOP_PORT`, 7070 | `127.0.0.1` | The web interface and the admin API |
| `TARANTINO_PEER_PORT`, 7071 | The LAN address | The peer API: the group's registry, the jobs a group's operator runs for the other computers of its group, and the node operations of §14.7 |
| `TARANTINO_DISCOVERY_PORT`, 7072 UDP | Every address | Discovery |

- The peer API answers only the members of the group, by `machine_id` and `machine_key`, except `GET /peer/group`, its offer to join, `POST /peer/group/members`, the join itself, and the routes of an operator machine's benchmarks and runs, which any computer of the lab may call: one page starts and follows both groups' benchmarks (§14.5). The lab network is trusted (§1): the key keeps one computer from moving another's seat, not an attacker out.

| Route of the peer API | Body | Answer |
| --- | --- | --- |
| `GET /peer/group` | | The registry: `group.json` without the keys, or `404` when this computer keeps none |
| `POST /peer/group/members` | `group_id`, `machine_id`, `machine_key`, `hostname`, `address` | The registry with the computer in it; a computer that joins again keeps its seat and gives its new address. `409` `SEAT_TAKEN` when the group has its five computers |
| `PUT /peer/group/members/{machine_id}/seat` | `group_id`, `seat`: `OPERATOR`, `N1` to `N4`, or `null` to give it back | The registry; `409` `SEAT_TAKEN` when another member holds it or this one holds another, and the computer then reads `GET /peer/group` |
| `PUT /peer/group/members/{machine_id}/state` | `group_id`, `seat_state`, `roles`, `address` | The registry. `seat_state` is `PENDING`, `PREPARING`, `WAITING_QUORUM`, `RUNNING` or `FAILED` |
| `PUT /peer/group/design` | `group_id`, `machine_id`, `design`: `local` or `grid` | Only from the member that holds `OPERATOR`, by its key, for `deployment.deploy`: the registry with that `design`. Another member is `403` `NOT_A_MEMBER` |
| `POST /peer/operations/{operation}` | `group_id`, `arguments` | Only from the group's operator machine to a node: starts one operation of §14.7 on this computer as a job, `202` with the job (§14.2). A node keeps no member's key, so the caller is the operator machine when its address is the address of the `OPERATOR` seat in the registry, read again from `GET /peer/group` when it differs from the node's copy. Another operation is `400` `INVALID_PARAMETER`, and another caller `403` `NOT_A_MEMBER` |
| `GET /peer/jobs/{job_id}`, `GET /peer/jobs/{job_id}/log?from=<byte>` | | A job of this computer and its log from that byte, for a member of its group; a benchmark job, for any computer. `404` for another job |
| `DELETE /peer/jobs/{job_id}` | | Only from the group's operator machine, for a node operation's job: stops it, killing the processes it started, and `202` with the job, which ends `FAILED` with `exit_code` 130. `404` for another job or one that already ended |
| `POST /peer/benchmarks` | `group_id`, `pack`, `arguments`, `dry_run` | Only on the group's operator machine: with `dry_run` false, starts the pack's operation (§14.5) as a job, `202` with the job, or `409` `GROUP_BUSY` with the job that holds the lock. With `dry_run` true, `200` with `{"group_id", "operator", "pack", "designs", "nodes", "steps"}` from the operation's `--dry-run`, and nothing starts. A pack that is not in §14.5, or arguments it refuses, are `400` `INVALID_PARAMETER` |
| `GET /peer/benchmarks` | | The operator machine's benchmark jobs, latest first |
| `GET /peer/runs/{run_id}/files`, `GET /peer/runs/{run_id}/files/{path}` | | The paths and sizes of the files of a run under `benchmarks/runs/<run_id>/` on the operator machine, and one of them, read only. `404` for a run or a path that is not there, and a path that leaves the run's directory |

  A member's requests carry its key in `X-Tarantino-Machine-Key`; a wrong one is `403` `NOT_A_MEMBER`, and a `group_id` this computer does not keep is `400` `INVALID_PARAMETER`.
- A broadcast leaves by the interface of `TARANTINO_LAN_ADDRESS` or the detected address, never by a virtual adapter, and does not come back to the computer that sent it: its own group is in its list directly. Windows asks, the first time, whether Java may use private networks: the peer API and discovery need that answer to be yes.
- A node on Linux runs `cluster/compose.node.yml` as §2.4 says, with host networking. A node on Docker Desktop, Windows or macOS, adds `cluster/compose.node.desktop.yml`, which replaces host networking with the ports of §2.4 published on the node's LAN address and points `TARANTINO_CONSUL` at the `consul` service. Every run records `docker_mode`, `engine` or `desktop`, for each node, and the lab's official runs use `engine`.
- The images are built for `linux/amd64` and `linux/arm64` (§2.4), so a node or an operator on either architecture runs them without emulation.
- A node pulls the images of the package's commit that it lacks when it brings up its seat, and keeps them for the rest of the session. That is at most six images on each of the eight nodes of two groups, 48 pulls from the lab's address, under Docker Hub's anonymous limit of 100 every six hours, so nothing streams them from the operator machine as `cluster/images.sh` did.
- The mirror of a node is the directory `TARANTINO_HOME/mirror`, copied out of `tarantino-corpus` with `docker cp` and mounted read-only at `/data/mirror`, so the desktop service checks it in Java against `workload/corpus.sha256` as `cluster/corpus/check-mirror.sh` does. `cluster/compose.node.yml` mounts `TARANTINO_MIRROR_DIR` when it is set and the lab's `mirror` volume otherwise, and reads its `env_file` from `TARANTINO_NODE_ENV` when it is set and from `../../node.env` otherwise; the desktop service writes both into `TARANTINO_HOME/node.env` with forward slashes, which Compose reads on every system.
- Where a host figure cannot be read on the host, the resource recorder reads it inside Docker's VM and every sample of it says `source=docker-vm`; on Linux it is `source=host` (§9).

### 14.5 The web interface

`services/front-end` serves it, in Spanish, with four sections: `Configuración`, `Clúster y roles`, `Benchmark` and `Biblioteca`. Every state it shows is read back from the desktop service, so a reload loses nothing: the installation and its checks, the group and the seat, every job. It calls only the admin API of its own computer; the public search API of the gateways stays as §6.1 says, and nothing administrative is added to it.

**Benchmark.** Two independent actions, `Arrancar benchmark clúster A` and `Arrancar benchmark clúster B`, each with its own pack selector: the person chooses what each group runs, the same pack or different ones, and starting one never starts the other. Each action sends the job to its group's operator machine, which runs it (§14.2): the desktop service finds the group's registry by discovery (§14.4), reads the address of its `OPERATOR` seat from `GET /peer/group` and calls `POST /peer/benchmarks` there. Before it starts, the page shows the group, its operator machine, the pack, the designs, the nodes and the steps it will run, from the operation's `--dry-run`. Each group has its own progress: the job's status, its log, its errors, its `run_id`s and links to their files, read from that group's operator machine. The page only reads the job and the files of its runs, so it adds no search traffic to a measured window.

| Pack | What it measures | Operation | Designs | Needs | Results |
| --- | --- | --- | --- | --- | --- |
| `design-comparison` | Ingestion, indexing, search, resource use and the copies, `W1` to `W4` (§9) | `integration-test.design-comparison` | Both | The group's five computers | `<…>-design-comparison-<commit>` |
| `comparison` | Block `comparison`: `design-comparison` and `grid-backups` | `integration-test.campaign --only comparison` | Both | The same | One run per script and repetition |
| `behaviour` | Block `behaviour`: `index-freshness`, `routing-trace`, `role-rotation` and `course-client` | `integration-test.campaign --only behaviour` | One or both | The course load client's jar on the operator machine, with the SHA-256 of §9, unless `--script` leaves out `course-client` | One run per script and design |
| `faults` | Block `faults`: the scenarios of §8.3 the campaign keeps and `bench fault-summary` | `integration-test.campaign --only faults` | One or both | The group's five computers | One run per scenario, design and run |
| `e2e` | The end to end of §2.4 | `integration-test.e2e <design>` | One | The group's five computers | `<…>-e2e-<design>-<commit>` |
| `six` | Block `six` | `integration-test.campaign --only six` | One or both | Six nodes and the operator machine: not available to a group of five | — |

A pack that takes a design or scripts applies the same refusals as `integration-test.campaign --design` and `--script` (§9). `local-comparison` is a third action, apart from both groups, `Comparar en este ordenador`, which runs on the computer whose page starts it (§9), and only from a clone, since it builds the development stack from source.

The page reaches the operator machines through its own desktop service:

| Request | Response |
| --- | --- |
| `GET /api/benchmarks` | `{"groups": [{"group_id", "name", "operator", "packs", "job", "run_ids"}]}`: each group discovery sees, with the address of its operator machine or `null`, the packs it can run, and its latest benchmark job from `GET /peer/benchmarks` |
| `POST /api/benchmarks/{group_id}` | `{"pack", "arguments", "dry_run"}`, forwarded to `POST /peer/benchmarks` on that group's operator machine; its answer comes back as it is, and `503` (`DEPENDENCY_UNAVAILABLE`) when the group has no operator machine or it does not answer |
| `GET /api/benchmarks/{group_id}/jobs/{job_id}/log?from=<byte>` | The job's log from that operator machine |
| `GET /api/benchmarks/{group_id}/runs/{run_id}/files[/{path}]` | The run's files from that operator machine |

**Biblioteca.** §14.6.

### 14.6 The library

The library shows the books of a group that are downloaded, and reads them from the documents on its nodes. It runs in the desktop service, which reaches MongoDB and the workers of its group; the browser only calls the admin API.

| Request | Response |
| --- | --- |
| `GET /api/library/books?offset=<n>&limit=<n>&status=<state>` | `{"total", "offset", "limit", "books": [{"book_id", "status", "readable", "published", "title", "author", "language"}]}`: the books of `book_states` in `DOWNLOADED`, `INDEXING` or `PUBLISHED`, ascending, `limit` from 1 to 100. `readable` is true for each of them; `published` is whether the book is `PUBLISHED`; the metadata comes from `GET /books/{book_id}` through a gateway when it is published, and from its header once it has been read, or is `null` |
| `GET /api/library/books/{book_id}` | `200` with `{"book_id", "status", "published", "title", "author", "language", "header", "body", "sha256", "node"}`, from the first copy whose digest is `book_states.sha256`, read as a worker reads a book (§4.6): the nodes of `locations` in their order, through `GET /internal/documents/{book_id}` of an alive worker of each, skipping a node that does not answer within `TARANTINO_PEER_TIMEOUT_SECONDS` or a copy with another digest. `node` is the node it came from. `404` (`BOOK_NOT_FOUND`) if the book is not downloaded; `503` (`DEPENDENCY_UNAVAILABLE`) when no copy can be read, its `detail` naming each node tried and why: no alive worker, no answer, `404` or another digest. When every node answered without a right copy, the book is what §4.6 calls `NOT_IN_DATALAKE`, and `detail` says so |

- A downloaded book can be read before it is published: the catalog says `Descargado` or `Publicado en el índice`, and `Leer` opens it either way.
- The reader shows the title and the author, or `Sin título` and `Autor desconocido`, the body as text, never as HTML, with its paragraphs, blank lines and the line breaks of verse and preformatted passages kept, an adjustable font size, a light and a dark theme, a column of about 70 characters and `Volver al catálogo`. When no copy is readable it says why and offers `Reintentar`. Nothing is downloaded from Gutenberg again.
- The internal routes stay inside: the browser never sees a worker address or an `/internal/` path.

### 14.7 Node operations

The operator machine acts on the nodes of its group through their desktop services, never over SSH. A node's desktop service runs these only for its group's operator machine:

| Operation | Replaces | What |
| --- | --- | --- |
| `deployment.seat-up [<design> <configuration> [<variant>=<value>…]]` | — | Brings up this computer's seat (§14.3) in that design, configuration and variants, or in the registry's design and `W4` without them. A variant is one of the variables `deploy.sh` took from its environment: `TARANTINO_CANDIDATES`, `TARANTINO_INDEX_BATCH`, `TARANTINO_GRID_BACKUPS`, `TARANTINO_DOCUMENT_REPLICAS`, `TARANTINO_ROUTING` and `TARANTINO_GATEWAY_RETRY`; it goes into every node's `node.env`. Then `node.env` from `PlanDeployment`, the images, the mirror, then `mongo`, the replica set from `n1`, `consul`, and once Consul has a leader and MongoDB a primary, `control`, the workers and the gateway, in the order of `cluster/deploy.sh`. It reports `PREPARING`, `WAITING_QUORUM`, `RUNNING` or `FAILED` to the registry; the desktop service starts it when a node seat is claimed, retried with `Reintentar` or completes its quorum |
| `deployment.deploy <design> <configuration> [<variant>=<value>…]`, `deployment.teardown` | `cluster/deploy.sh`, `cluster/teardown.sh` | On the operator machine. `deploy` writes the design to the registry with `PUT /peer/group/design`, runs `deployment.node-teardown` on every node seat and then `deployment.seat-up` with the same arguments on all of them at once, and ends when every job succeeded and every worker of the configuration is alive in `GET /control/workers`, as `deploy.sh` did. `teardown` runs `deployment.node-teardown` on every node seat. Each waits for the node's jobs with `GET /peer/jobs/{job_id}` and copies their logs into its own |
| `deployment.seat-down` | — | `Dejar el puesto` of a node seat: `docker compose down --volumes`, then the seat is given back. The mirror stays |
| `deployment.node-facts` | `cluster/node-facts.sh` | One JSON line: CPU model, cores, RAM and the disk of `TARANTINO_HOME` from the JVM, the OS, `docker info`, `docker inspect` of every container, the interface of the LAN address and, on Linux, its speed. `bench manifest` and `integration-test.session-start` read it through the desktop service |
| `integration-test.network-server <port>`, `integration-test.network-client <host> <port>` | The `ssh … docker run` of `bench network` | The two ends of a link measure of `lab-network` (§9), in the desktop service's JVM |
| `deployment.node-up <profiles> <environment>` | The `ssh` of `cluster/deploy.sh` | Writes `TARANTINO_HOME/node.env` and runs `docker compose … --profile <profile>… up -d` |
| `deployment.node-teardown` | The `ssh` of `cluster/teardown.sh` | `down -v` and empties the datalake, MongoDB and Consul volumes |
| `deployment.node-stop`, `node-restore`, `node-pause`, `node-resume` | `scripts/chaos/kill-node.sh`, `restore-node.sh`, `pause-node.sh`, `resume-node.sh` | Every process of the node killed, started from `node.env`, paused or resumed |
| `deployment.process-kill <process>`, `process-start <process>` | `scripts/chaos/kill-process.sh`, `start-process.sh` | One process |
| `monitor.node-logs <process>` | The `ssh` of `cluster/collect.sh` | `docker compose logs --no-color --timestamps` |
| `monitor.node-get <process> <url>` | The `ssh … docker compose exec … curl` of `checks` | `curl -isS <url>` inside that process, only a GET of an `http` URL, for the checks of §6.1 that only answer inside a node |
| `monitor.node-processes`, `monitor.replica-set`, `monitor.consul-members`, `monitor.control-workers` | The `ssh` of `cluster/status.sh` | `docker compose ps` of every profile, and `rs.status()`, `consul members` and `GET /control/workers` run inside the node's `mongo`, `consul` and `control` |
| `monitor.node-samples <containers\|host>` | The `ssh` streams of `bench record` | `containers` prints the lines of `docker stats --format '{{json .}}'`; `host` prints `source host` or `source docker-vm`, then the lines of the host loop of `bench record` (§9): the number of processors once, then every second the `cpu` line of `/proc/stat`, `MemTotal` and `MemAvailable` of `/proc/meminfo`, the line of the node's interface in `/proc/net/dev` and `end-of-reading`. On Docker Engine the desktop service reads those files in Java, the interface being the one of its LAN address; on Docker Desktop the loop runs inside Docker's VM, in a container of the node's worker image with host networking, on `eth0`. Both run until the operator machine stops the job with `DELETE /peer/jobs/{job_id}` |

### 14.8 From the scripts to Java

Each script below is replaced by the operation of its row and then removed, with every section of this file that cites it. A row is `pending` while its operation does not exist, `implemented` once it does and its equivalence is still to be checked as the row says, and `retired` once it was checked and the script removed. Until its row says `retired`, the script is still the contract of those sections. The scripts that run inside an image, not on a host, stay in it.

| Script | Called by | Operation | Equivalence checked by | State |
| --- | --- | --- | --- | --- |
| `cluster/session.sh` | The operator | `integration-test.session-start`, `integration-test.session-end <name> <email>` (§2.4) | A session on the development stack's simulated group and one on the lab | implemented |
| `cluster/lib.sh`, `scripts/chaos/lib.sh`, `scripts/chaos/node.sh` | The other scripts | The modules of `devops/` | Their callers' rows | pending |
| `cluster/images.sh` | `session.sh` | `deployment.seat-up`, which pulls the images of the commit that a node lacks (§14.4) | The images of the commit on every node | implemented |
| `cluster/sync-mirror.sh`, `cluster/corpus/check-mirror.sh` | `session.sh` | `deployment.seat-up`, which copies the mirror and checks it in Java (§14.4) | The mirror checked against `workload/corpus.sha256` | implemented |
| `cluster/node-facts.sh` | `session.sh`, `bench manifest` | `deployment.node-facts`, which `bench manifest` reads when the desktop service runs it | The manifest of a run | implemented |
| `cluster/deploy.sh`, `cluster/teardown.sh` | Experiments, scenarios, the operator | `deployment.deploy <design> <configuration>`, `deployment.teardown` | `integration-test.e2e` | implemented |
| `cluster/status.sh` | The operator | `monitor.status`, which reads every node through the node operations of §14.7 | The same picture as §2.4 | implemented |
| `cluster/collect.sh` | Experiments and scenarios | `monitor.collect <run dir> [<trial>]` | The files of §9 | implemented |
| `cluster/bench.sh`, `cluster/checks.sh` | Experiments and the operator | `integration-test.bench <tool> [<argument>…]`, `integration-test.checks [<argument>…]` | The same tools, in process | implemented |
| `cluster/e2e.sh` | The operator | `integration-test.e2e <design>` | The steps of §2.4 | implemented |
| `cluster/consul/start-consul.sh` | The `consul` service | None: it runs inside the `consul` container, with that image's own shell, and nothing on the host | `GatewayConsulDockerTest` | stays in the image |
| `cluster/gateway/entrypoint.sh`, `cluster/gateway/reload.sh` | The gateway image | None: they run inside the image | — | stays in the image |
| `scripts/fill_cache.sh` | The CI mirror and the operator | `builds.fill-cache`, which `.github/actions/mirror` runs | `workload/corpus.sha256`, `FillCacheTest` | implemented |
| `scripts/recovery/<nn>-<row>.sh`, `scripts/recovery/lib.sh` | `recovery.yml`, `queue-take` | `integration-test.recovery <row>` | The 13 rows of §8.2 in CI | retired |
| `scripts/chaos/<scenario>.sh` and the node scripts | `all.sh`, the operator | `integration-test.fault <scenario> <design> [--dry-run \| --run <n>]`, which fails and restores the stopped nodes at once through the node operations of §14.7 and records them through `monitor.node-samples` | `--dry-run` printing the same steps; a scenario on the lab | implemented |
| `scripts/bench/design-comparison.sh`, `grid-backups.sh`, `doc-replicas.sh`, `index-batch.sh`, `comparison-block.sh` | `all.sh`, the operator | `integration-test.<experiment> [--dry-run] [--repetition <n>]`, each trial recorded through `monitor.node-samples` | `--dry-run` printing the same plan; a trial on the lab against one of the script | implemented |
| `scripts/bench/index-freshness.sh`, `role-rotation.sh`, `course-client.sh` | `all.sh`, the operator | `integration-test.<experiment> <design> [<path to load-test.jar>] [--dry-run]`, one deployment and one run each | `--dry-run` printing the same plan; a run on the lab against one of the script | implemented |
| `scripts/bench/routing-trace.sh` | `all.sh`, the operator | `integration-test.routing-trace <design> [--dry-run]`, with the process faults of §14.7 and `bench trace` once the run is closed | `--dry-run` printing the same plan; a run on the lab against one of the script | implemented |
| `scripts/bench/all.sh` | The operator | `integration-test.campaign [--dry-run] [--only <block>] [--design <design>] [--script <script>]… [--course-client <jar>]` | `--dry-run` printing the same steps, as operations | implemented |
| `scripts/bench/queue-take.sh`, `recovery-delay.sh` | D | `integration-test.queue-take`, `integration-test.recovery-delay` | `--dry-run` printing the same plan; rows 05 and 06 through `integration-test.recovery` | retired |
| `scripts/bench/local-comparison.sh` | Its owner | `integration-test.local-comparison [--repetition <n>] [--dry-run]`, from a clone | `--dry-run` printing the same plan; a run on one computer against one of the script | implemented |

Run by the desktop service, `bench` reaches the nodes of a session through `deployment.node-facts`, `integration-test.network-server` and `network-client`, and `checks` through `monitor.node-get`, never over SSH; run from a clone through `cluster/bench.sh` and `cluster/checks.sh`, they still use SSH until those rows are retired. A run launched from a package names the package's `commit` and is clean only when every file `distribution.json` lists still has its SHA-256 (§9); a run launched from a clone keeps reading git.
