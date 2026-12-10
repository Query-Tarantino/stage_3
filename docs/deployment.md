# Deploying on the lab

The lab keeps nothing between sessions, so every session starts from nothing and ends by pushing its runs (`SPEC.md` §2.4). Every command runs on the operator machine, a lab computer that is not a node, from the root of the clone `session.sh` makes.

## The computers

A session gives its computers, in the order `n1`, `n2`, …, to `session.sh start`, which writes `cluster/inventory.env` for that session only. Four nodes and the operator machine make a measured session; `F3-three-nodes` needs six nodes.

| Computer | Runs |
| --- | --- |
| `n1` | worker, `control` (the leader), `mongod` (the primary), Consul server, gateway |
| `n2` | worker, `control`, `mongod`, Consul server, gateway |
| `n3` | worker, `control`, `mongod`, Consul server |
| `n4` | worker, Consul client |
| `n5`, `n6` | worker and Consul client, only in `W6`, for `F3-three-nodes` |
| Operator machine | `cluster/` scripts, and `bench` and `checks` from `tarantino-bench`; never a node under test |

The lab's computer model, filled in F0, in session S6 on 9 December, from the manifest of its `lab-network` run. `session.sh start` refuses a computer of any other model:

| CPU and cores | Architecture | RAM | Disk free for Docker | OS | Docker, and whether rootless | Compose | Public port |
| --- | --- | --- | --- | --- | --- | --- | --- |
| Intel Core i7-9700 at 3.00 GHz, 8 cores | x86_64 | 15.5 GiB | About 80 GiB of 102 GiB | Fedora Linux 44 Workstation, kernel 7.1.5 | Docker 29.6.2, not rootless | The nodes' own, so `session.sh start` installed none; its version was not recorded | 8080 |

Every node has a 1 Gb/s link. That run measured 112 MiB/s between every pair of the five computers, with a median round trip of 51 to 61 µs.

The lab's computers run firewalld in its zone `FedoraWorkstation`, which opens ports 1025 to 65535, TCP and UDP, to the other computers, besides a few services such as SSH; port 80 is not among them. Every port the system uses is in that range except port 80, so the public port is 8080: 8080 and 8081 on `n1` and `n2`; 7000 and 5701 on every node with a worker, and 7010 and 5702 in `W2P4`; 7004 and 27017 on `n1` to `n3`; 8300 to 8302 and 8500 between the nodes. The gateway runs on the node's own network, so the firewall decides what reaches it: with port 80, every request from another computer fails with `No route to host`.

```bash
# cluster/resources.env, versioned, written once in F0
TARANTINO_WORKER_HEAP=<a quarter of the model's RAM, in whole GiB and at least 2, as 4g>
TARANTINO_PUBLIC_PORT=8080   # 80 only where the firewall opens it and a container can publish it
```

If the clone has no `cluster/resources.env`, `session.sh start` writes it with that rule and port 80, or 8080 if rootless Docker cannot publish port 80 on the nodes, and `session.sh end` commits it with the session's runs. It does not see the firewall: in S6 it wrote port 80, which was changed to 8080 by hand before the first deployment.

## What each computer needs

| Computer | Needs |
| --- | --- |
| Operator machine | Bash, `curl`, `ssh`, `ssh-copy-id`, `ssh-keygen`, `gzip`, `tar`, `sha256sum`, `getent`, `ip`, `awk`, `sed`, `tr`, GNU `date`, whose `%3N` gives the milliseconds of every step's instant, and `pkill`, from `procps`, which stops the fault load; Docker that answers its user without `sudo`; GitHub and Docker Hub. No Java: `bench` and `checks` run from the `tarantino-bench` image |
| Every node | An SSH server; Docker that answers the user without `sudo`, through the `docker` group or rootless, in the same mode on every node; `gunzip`, `tar`, `ip`, `awk`, `grep`, `cut`, `uname`, `nproc` and `df`, which BusyBox also provides, since `bench manifest` reads it with `df -Pk`. Docker Compose v2.33.0, which `session.sh start` installs in `~/.docker/cli-plugins/` where it is missing |

The images are `querytarantino/tarantino-worker`, `tarantino-control`, `tarantino-gateway` and `tarantino-bench` at the full commit of the session, which `.github/workflows/images.yml` pushes on every push to `dev`; `querytarantino/tarantino-corpus`, tagged after `workload/corpus.sha256` by `corpus.yml`; and `mongo:7.0.48`, `hashicorp/consul:1.22.5` and `alpine/git:v2.56.1`, never `latest`.

Every SSH connection goes as `TARANTINO_SSH_USER` if it is set, else as the one in `cluster/inventory.env`, else as the current user. Set it before `session.sh start` if the nodes' account is not the operator's:

```bash
export TARANTINO_SSH_USER=<the account on the nodes>
```

`ssh-copy-id` needs the account's password, and SSH refuses an empty one. Where the lab account has none, as in S6, put the operator machine's key on every node by hand before `session.sh start`. On the operator machine, which serves only the public key:

```bash
mkdir -p ~/key && cat ~/.ssh/id_*.pub > ~/key/key.pub   # ssh-keygen -t ed25519 first if there is none
cd ~/key && python3 -m http.server 8000                 # Ctrl+C once every node has it
```

On every node, at its keyboard:

```bash
mkdir -p ~/.ssh && chmod 700 ~/.ssh
curl -fsS http://<address of the operator machine>:8000/key.pub >> ~/.ssh/authorized_keys
chmod 600 ~/.ssh/authorized_keys
```

Then `ssh <address of the node> true` on the operator machine answers without a password, and `session.sh start` installs no key.

## Starting a session

On the operator machine, with a commit of `dev` whose images CI has pushed to Docker Hub:

```bash
curl -fsSLO https://raw.githubusercontent.com/Query-Tarantino/stage_3/<commit>/cluster/session.sh
bash session.sh start <commit> <host of n1> <host of n2> <host of n3> <host of n4>
cd ~/tarantino/stage_3
```

It checks the operator machine and clones the repository at that commit, with `git` or the `alpine/git` image. It installs an SSH key on each node where key access fails, which asks the member's password once per node. Then it checks every node and lists every problem before it stops (the table at the end says what to do with each): a home shared with another computer, Docker that does not answer the user or runs rootless on some nodes only, a missing tool, a CPU, core count or RAM other than `n1`'s, RAM below four times `TARANTINO_WORKER_HEAP`, less than 20 GiB free for Docker, no route to the operator machine, or a public port that rootless Docker cannot publish.

Once every node passes, it installs Compose where it is missing; writes `cluster/inventory.env`; copies `cluster/` and `workload/` to `~/tarantino/stage_3` on every node, which need neither `git` nor GitHub; pulls every image once and loads it on every node; fills and checks the corpus mirror of every node; writes `~/tarantino/session.env`; and opens, measures and finishes the session's first run, `lab-network`, with its manifest. The nodes never pull from Docker Hub. If Docker Hub refuses a pull because of its limit for the lab's address:

```bash
docker login -u querytarantino      # the team's read-only token, from the shared folder
bash session.sh start <commit> <host of n1> <host of n2> <host of n3> <host of n4>
```

## Deploying a design

```bash
cluster/teardown.sh                 # always first: a design never starts over another's data
cluster/deploy.sh local W4          # or grid; and W1, W2, W3, W4, W2P4 or W6
cluster/status.sh
```

`deploy.sh` takes the design from `cluster/designs/<design>.env`, the nodes that run a worker from `cluster/configurations/<configuration>.env`, the timing from `cluster/timing.env` and the heap and public port from `cluster/resources.env`. It writes each node's environment and profiles to `~/tarantino/node.env` on that node, then starts, waiting for each step: MongoDB on `n1` to `n3` and the replica set, with `n1` as the primary; Consul, until it has a leader; `control` on `n1`, then the workers of the configuration, and `control` on `n2` and `n3` once `control-n1` holds the leadership; the gateways. It exits 0 when every worker of the configuration is alive in `GET /control/workers`, and 1 if one still is not after 300 s. So `control-n1` leads every run that does not stop `n1`.

`status.sh` prints, for every node, its containers, and then the Hazelcast members, the replica set, the Consul members and the worker registry with each worker's node and roles.

The leader seeds `workload/sample_ids.txt` unless `TARANTINO_CANDIDATES` says otherwise: `mirror` for the whole corpus, a file of `workload/`, or `none`.

```bash
TARANTINO_CANDIDATES=mirror cluster/deploy.sh grid W4
```

Before each run that measures, check every node's corpus against `workload/corpus.sha256`. It exits 1 naming the node and the books that differ; filling the mirror again repairs them:

```bash
cluster/sync-mirror.sh --check      # only checks
cluster/sync-mirror.sh              # fills and checks
```

`cluster/bench.sh` and `cluster/checks.sh` run the `bench` and `checks` jars from `tarantino-bench`. They pass on every `TARANTINO_*` variable of their environment and fill in `TARANTINO_PUBLIC_URL`, `TARANTINO_OPERATIONAL_URL`, `TARANTINO_CONSUL` and `TARANTINO_MONGO_URI` from the inventory when they are unset, so the scripts of `scripts/` need no addresses.

## Checking it end to end

Once a session is started, one command per design checks that the whole system works on the nodes. It deploys the design at `W4` with tranche 1, waits for its 2,000 books to be published and every instance to be ready, then saves what each worker holds, runs `checks equivalence` on every instance and the gateway, `bench integrity` and the functional checks, and prints one `PASS` or `FAIL` per step. It leaves a run `e2e-<design>`, whose manifest records the `W4` deployment, and exits 1 if a step failed.

```bash
cluster/e2e.sh local
cluster/e2e.sh grid
```

## Trying it

With the public port at 80; add `:8080` to the public addresses if `cluster/resources.env` moved it.

```bash
curl -i 'http://<address of n1>/documents/pride+prejudice'      # the public route, as the course load client calls it
curl -i 'http://<address of n1>/search?q=pride%20prejudice&language=en'
curl 'http://<address of n1>:8081/control/status'
curl 'http://<address of n1>:8081/control/workers'
curl 'http://<address of n3>:7000/ready/query'                   # a worker's own readiness, never through the gateway
curl 'http://<address of n3>:7000/internal/placement?term=love'  # in design grid, where a term lives
cluster/checks.sh                                                # the functional checks, from tarantino-bench
```

Every search answer names who served it, in `X-Tarantino-Worker`, `X-Tarantino-Node` and `X-Tarantino-Index-Version`, and every answer of the gateway carries its `X-Request-Id`.

Moving a role, without restarting anything:

```bash
curl -X PUT -H 'Content-Type: application/json' -d '{"roles": ["crawler"]}' 'http://<address of n1>:8081/control/workers/n2-w1/roles'
```

## Stopping and starting by hand

```bash
scripts/chaos/kill-node.sh n3                 # SIGKILL to every container of n3 at once
scripts/chaos/restore-node.sh n3              # start them again from n3's node.env
scripts/chaos/pause-node.sh n3                # docker pause of every container of n3 at once
scripts/chaos/resume-node.sh n3               # docker unpause of all of them
scripts/chaos/kill-process.sh n3 worker       # one process: worker, worker2, control, mongo, consul or gateway
scripts/chaos/start-process.sh n4 worker      # start one process, as a worker that joins later
```

None of them needs root. The scenarios that measure a failure are in [scripts/chaos/README.md](../scripts/chaos/README.md).

## Collecting, and ending the session

```bash
cluster/collect.sh benchmarks/runs/<run_id>     # logs of every process and gateway of every node, into a run
cluster/session.sh end                          # teardown, then commit and push the session's runs on runs/<session_id>
```

`session.sh end` leaves out the `gateway/` and `load/` folders of every run, which `.gitignore` lists: they hold one line per request, 2.40 GiB of the 2.44 GiB of the interrupted `design-comparison` run of S6, while the rest of it, which the report and `bench figures` read, was about 40 MB. Before it, put the whole of `benchmarks/runs` in a `tar` named after the session, copy it to a USB drive, and upload it to the team's Drive folder the same day:

```bash
tar cf ~/runs-$(sed -n 's/^SESSION_ID=//p' ~/tarantino/session.env).tar benchmarks/runs
```

`session.sh end` asks for the operator's name, email and a GitHub token with write access to `stage_3` only, and nothing stores the token. Then open the pull request of `runs/<session_id>` to `dev`. A run that is not pushed before leaving is lost: the lab erases it. Keep the last 30 minutes of every session for this.

The resource samples are not collected afterwards: `bench record` streams them from every node while a run measures.

## When something does not come up

| Symptom | Look at |
| --- | --- |
| `session.sh start` asks for a password on every command | The key was not installed: run it again and type the password when `ssh-copy-id` asks |
| `ssh-copy-id` says `Permission denied` to an account without a password | SSH refuses an empty password: put the key on the nodes by hand, as above |
| A pull fails with `toomanyrequests` | Docker Hub's limit for the lab's address: `docker login` with the team's read-only token, then start again |
| `session.sh start` refuses a computer | Its model, RAM or free disk differ from `n1`'s: use another free computer |
| `session.sh start` says a node shares its home with another computer | The lab mounts the same home on several computers (NFS?): each node needs its own `~/tarantino`, so use computers that do not share it |
| `session.sh start` says Docker does not answer the user | The account is neither in the `docker` group nor running rootless Docker on that node; every node needs the same mode |
| `session.sh start` says a node has no route to this operator machine | The node cannot reach the operator machine over the lab network: use another free computer |
| A worker stays out of `GET /control/workers` | `docker compose logs worker` on its node: it waits for MongoDB or Hazelcast, or it exited because the deployment has the other design |
| The workers do not form one Hazelcast cluster | Port 5701 between the nodes, and `TARANTINO_ADVERTISE_HOST` and `TARANTINO_HAZELCAST` in the node's `~/tarantino/node.env` |
| The replica set has no primary | `mongosh --eval 'rs.status()'` on `n1`; port 27017 between `n1`, `n2` and `n3` |
| `deploy.sh` exits 1 waiting for the leader or the workers | `cluster/status.sh`, then `docker compose logs control` on `n1`, which waits for the replica set, or `docker compose logs worker` on the node of a missing worker |
| `cluster/sync-mirror.sh --check` exits 1 | A book of that node's mirror differs from `workload/corpus.sha256`: run `cluster/sync-mirror.sh` again |
| `scripts/bench/all.sh` says `git status shows changes outside benchmarks/runs` | Usually `cluster/resources.env`, which `session.sh start` writes when the session's commit has none: start the sessions from a commit where it is versioned |
| The gateway does not start | Whether a container can publish the public port: `TARANTINO_PUBLIC_PORT=8080` in `cluster/resources.env`, in a PR |
| A request to the public port says `No route to host` | The firewall closes it: `firewall-cmd --get-default-zone` and `firewall-cmd --list-ports` on the node, and a port from 1025 up in `cluster/resources.env`, in a PR |
| The gateway answers `503` to every search | `curl <address>:7000/ready/query` on each worker: `reasons` says why none is ready |
| A worker is alive and gets no searches | Its `tarantino-query` check in the Consul UI, `http://<address of n1>:8500` |
