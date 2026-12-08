# Recording the video

The video shows the cluster as it runs on the lab: both index designs deployed, a node killed under load in each one, and how the cluster takes over its work and comes back. It is recorded on the official runs, so every scene has a `run_id`. The deployment it shows is in [deployment.md](deployment.md).

- **Title on YouTube, unlisted:** `[Stage 3] Search Engine Project – Query Tarantino (ULPGC)`.
- **Length:** six to seven minutes, ten at most.
- **When:** Thursday 10 in session S7, during block `faults`, and Friday 11 in S8 for anything missing.
- **Who:** A records, narrates and edits; D operates the cluster; B and C check that what is shown matches their parts.

## Rules

1. **Nothing touches an official run while it measures.** During a run of `F1-one-node`, the video only watches: the Consul UI, the gateway log, `cluster/status.sh` and `GET /control/status`.
   - No `curl` to port 80 of `n1`: `bench fault-load` sends its load there and counts what the gateway does.
   - No `GET /internal/placement`, which `SPEC.md` §6.8 forbids inside a measured window.
   - No `PUT` of roles.

   Whatever changes the cluster is recorded before or after a run, never during one.
2. **Every caption names the `run_id` on screen.** D notes it as soon as the script prints it.
3. **What is said must be seen.** If something does not do what `SPEC.md` §8.3 expects, it is told as a result and not cut. A service that came back after an outage is said to have had an outage.
4. **Record more and cut later.** A fault run lasts much longer than its scene. It is recorded whole, then sped up or cut, with the cut marked on screen.

## Before recording

On the operator machine, from `~/tarantino/stage_3`, with the session started:

```bash
source cluster/inventory.env
N1=$TARANTINO_ADDRESS_n1; N2=$TARANTINO_ADDRESS_n2; N3=$TARANTINO_ADDRESS_n3
PORT=$(sed -n 's/^TARANTINO_PUBLIC_PORT=//p' cluster/resources.env)
SSH_N1=${TARANTINO_SSH_USER:+$TARANTINO_SSH_USER@}$N1
```

One screen with four panes, in a terminal font of 16 pt or more so that it reads at 1080p:

| Pane | Shows | Command |
| --- | --- | --- |
| A, top left | The run's script, which prints each step with its instant | `scripts/chaos/F1-one-node.sh <design>`, started by D |
| B, top right | The Consul UI, services of datacenter `tarantino` | A browser at `http://$N1:8500/ui/tarantino/services` |
| C, bottom left | What the gateway of `n1` routes to, one line per change | `ssh "$SSH_N1" docker logs -f --since 1m tarantino-gateway-1 2>&1 \| grep 'routing upstream=query_ready'` |
| D, bottom right | The state of `control`: leader, books per state, queues and `under_replicated` | `watch -n 1 curl -s http://$N1:8081/control/status` |

Check before starting:
- [ ] Screen recorder at 1080p, with the microphone tested.
- [ ] `cluster/status.sh` without errors and the four workers alive.
- [ ] The Consul UI open in the browser, zoomed to 125 %.
- [ ] System notifications off.

## Scenes

### 0:00 – 0:20 · Introduction
**Screen:** the title, the four names and the repository link.
**Narration:** "This is Query Tarantino's search engine on a cluster of four lab computers. We show both index designs deployed, a node killed under load in each one, and how the cluster takes over its work and comes back."

### 0:20 – 1:10 · Design `local` deployed
**When:** once step 1 of the first run of `F1-one-node.sh local` is done, when pane A prints `Step 2 at …`. The load is already running, so the scene only watches.
**Screen:** `cluster/status.sh` full screen, then the Consul UI.
**Show:**
- on each node, its containers: worker, `control`, `mongod`, Consul and gateway;
- the replica set's primary on `n1` and the leader `control-n1`;
- in the worker registry, the four workers with their roles `crawler`, `indexer` and `query`;
- in Consul, the services `tarantino-query`, `tarantino-worker` and `tarantino-control`, every instance passing.

**Narration:** "One worker process runs on every node and can download, index and search. MongoDB, Consul and control run on three nodes, and the gateways on n1 and n2. Consul only routes searches to the workers whose readiness check passes."
**Caption:** the `run_id` of that run of `F1-one-node` in `local`.

### 1:10 – 1:50 · A workload, and who answers
**When:** two takes. The course client's own output during the official `course-client` run of block `behaviour`, which already sends it to port 80, with nothing else sent. The `curl` loop between two runs, with the cluster still deployed, because during `course-client` its searches would count in that run.
**Screen:** the course client printing its line per minute; then, between runs:

```bash
for i in 1 2 3 4 5 6; do
  curl -s -o /dev/null -D - "http://$N2:$PORT/documents/pride+prejudice" | grep -i '^x-tarantino-node'
done
```

**Show:** `X-Tarantino-Node` changes from one request to the next, so the gateway spreads the searches.
**Narration:** "The course load client sends its searches to port 80. Each answer says which node computed it, and the gateway spreads them over every ready worker."
**Caption:** the `run_id` of the `course-client` run over the client's output, and "between runs, not measured" over the `curl` loop.

### 1:50 – 3:00 · `kill-node.sh n3` under load, in `local`
**When:** the same run as the scene at 0:20, from `Step 3` to `Step 5`.
**Screen:** the four panes.
**Show, in this order:**
1. Pane A: `Step 3 … failed_at`, and `kill-node.sh` printing the containers of `n3` it kills.
2. Pane B: in Consul, the instances on `n3` turn critical.
3. Pane C: a line `routing upstream=query_ready members=…` without the address of `n3`.
4. Pane D: `PUBLISHED` keeps growing with `n3` down. `under_replicated`, which counts copies on alive nodes (§6.5), rises a few seconds after the kill, once `n3`'s workers miss their heartbeats. The repair starts once `n3` counts as gone, 30 s after its last heartbeat, and brings it back to 0 over the next passes, at most 200 books every 5 s, within the 120 s the node stays down.

**Narration:** "We kill every process on n3 at once. Consul marks it critical and the gateway stops routing to it. The books n3 was downloading are taken over once their leases expire, the books of the batch it was writing are indexed again by the other workers, and the documents n3 held still have a copy on another node, which control copies again."
**Caption:** the `run_id`, and "n3 killed at <failed_at>".

### 3:00 – 3:40 · `restore-node.sh n3`
**When:** the same run, from `Step 5` to `Step 7`.
**Show:**
- Pane A: `Step 5 … restored_at`.
- Pane B: `n3` passes again, first in `tarantino-worker` and then in `tarantino-query`, once it is ready.
- Pane C: a `routing` line with `n3` back in it.
- Pane A: `Step 7`, where the fault load stops first, then `bench integrity` and `checks equivalence` pass.

**Narration:** "After the restore, n3 joins again, loads the index, and only then does Consul route searches to it. The integrity check finds every document and every published batch, and every instance gives the expected answers."
**Caption:** the `run_id`, and `recovered_at`.

### 3:40 – 4:30 · Design `grid` deployed
**When:** `status.sh` once step 1 of the first run of `F1-one-node.sh grid` is done. The `curl` to `/internal/placement` goes between runs of `grid`, because §6.8 does not allow it in a measured window. It needs `?term=` in the route (§6.8); if the route does not answer it yet, the scene shows only the traced search.
**Screen:**

```bash
cluster/status.sh
curl -s "http://$N1:7000/internal/placement?term=love"
curl -s -D - -o /dev/null -H 'X-Tarantino-Trace: 1' "http://$N2:$PORT/documents/love" | grep -i '^x-tarantino-'
```

**Show:**
- the Hazelcast members in `status.sh`;
- in the placement answer, `"term": {"term": "love", "partition": …, "owner": "n?-w1"}`;
- in the traced search, `X-Tarantino-Node`, the worker that received it, against `X-Tarantino-Computed-By`, the members that hold its terms.

**Narration:** "In design grid the index is partitioned across the four workers, with one backup of each partition on another node. The term love lives on one member, and a search for it is computed there, not where it arrived."
**Caption:** the `run_id` of the `grid` run, and "placement between runs, not measured".

### 4:30 – 5:30 · The same failure in `grid`
**When:** the `grid` run, from `Step 3` to `Step 7`, with the four panes.
**Show:**
- the same order as in `local`;
- besides, the `migration` line in the log of Hazelcast's master, when it finishes moving partitions. After `n3` dies the master is the oldest member, normally `n1-w1`, so `ssh` to `n1` and `docker logs tarantino-worker-1 | grep migration`;
- any failed or timed-out search before the backups are promoted, which §8.3 expects in `grid`. If it happens, it is said.

**Narration:** "Here n3 also owned a quarter of the index. Until Hazelcast removes its member and promotes the backups, searches with a term on n3 can fail; then the partitions migrate while searches go on, and nothing is lost."
**Caption:** the `run_id`, `failed_at`, `restored_at` and `recovered_at`.

### 5:30 – 6:00 · A role moved with one `PUT`
**When:** during the official `role-rotation` run, which sends this `PUT` itself in every round, so the scene only watches its output and `status.sh`, and the cluster is never left in a state no run declared. Only if it is recorded after the last run of `F1-one-node` instead does D send the `PUT` below, and set the three roles back right after.

```bash
curl -s -X PUT -H 'Content-Type: application/json' -d '{"roles": ["indexer"]}' \
  "http://$N1:8081/control/workers/n4-w1/roles"
cluster/status.sh
```

**Show:** in the registry, `n4-w1` reports `["indexer"]` in `roles_active` and nothing restarts.
**Narration:** "A worker takes another role with one request, with the same image and no restart: every node can perform every task."
**Caption:** the `run_id` of `role-rotation` if it was recorded there.

### 6:00 – 6:40 · Both designs, and the choice
**Screen:** the report's figure that compares the two designs, and the step of the decision rule that decides.
**Narration:** the choice and its main reason, in two sentences, written by B once the results exist.
**Caption:** the `run_id`s of the figure.

## When something goes wrong

- **The run stops at step 1**, without a healthy baseline: it does not count and the script starts the next one. Record that one.
- **Consul or the gateway take longer than expected:** record it anyway. It is a result, and the scene is sped up when editing.
- **Something on screen fails**, such as the browser hanging or an `ssh` asking for a password: keep recording the rest. The run counts even if the video does not, and the scene is recorded again on the next run.

## Editing and publishing

- Cuts and speed-ups marked on screen, as "× 4" or "1 min later".
- English subtitles.
- Uploaded as **unlisted**, not private, so that the professors can watch it with the link.
- The link goes in `\videourl` of `report/QueryTarantino_Stage3_Report.tex` and in `README.md`, in one PR before Saturday 12.
- The report gives the minute of each scene next to the fault figure it shows, so every claim about a failure has its run and its video timestamp.
