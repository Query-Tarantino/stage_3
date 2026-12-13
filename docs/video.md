# The video

The video shows the cluster as it ran on the lab: both index designs deployed, `n3` killed under load in each one, how the cluster takes over its work and comes back, and the design the decision rule chose. It was recorded on cluster B of the lab session of Friday 11 December 2026, at commit [`4be05470`](https://github.com/Query-Tarantino/stage_3/tree/4be05470bcb333b8830855457ccd71f4f69206fd), so every scene names a `run_id` in [`benchmarks/runs/`](../benchmarks/runs/) of session `20261211-113805`, or says that it was recorded between runs.

That session was driven by the scripts of that commit, as [Reproducing the lab runs](../README.md#reproducing-the-lab-runs) says. The desktop service that replaces them on `dev` did not run on the lab, so it is not in the video.

- **Title on YouTube, unlisted:** `[Stage 3] Search Engine Project – Query Tarantino (ULPGC)`.
- **Length:** 5:47.
- **Who:** C operated cluster B and recorded; A wrote the narration and edited; B and D checked that what is shown matches their parts.

## Rules kept

1. **Nothing touched an official run while it measured.** During a run, the recording only watched the Consul UI, the gateway log, `cluster/status.sh` and `GET /control/status`. The `curl` to the public port, `GET /internal/placement` (`SPEC.md` §6.8) and the `PUT` of roles were recorded between runs.
2. **Every caption names the `run_id` on screen,** or "between runs, not measured".
3. **What is said is seen.** Whatever did not do what the scripts expected is told as a result, not cut.
4. **Speed-ups and skipped time are marked on screen,** as "× 4" or "4 min later". Two still shots, the last `routing` line at 3:59 and Consul's error at 4:09, are held a few seconds longer so that the narration fits.

## Scenes

The recordings are in the team's shared Drive folder. Times in the third column are the lab clock, in UTC, as in each run's `log.txt`.

| Minute | Scene | Recorded | `run_id` |
| --- | --- | --- | --- |
| 0:00 | Title, the four names and the repository | | |
| 0:24 | Design `local` deployed: `cluster/status.sh`, Consul and `GET /control/status` | 12:55 | `20261211-125131-F1-one-node-local-r1-4be0547` |
| 1:05 | The course client's line per minute | 14:35 – 14:39 | `20261211-143321-course-client-grid-4be0547` |
| 1:24 | Six searches through the gateway of `n2`, each with its `X-Tarantino-Node` | 12:34 – 12:45 | between runs, not measured |
| 1:41 | `n3` killed under load in `local`: Consul marks it failed, `under_replicated` rises and goes back to 0 | 12:56 – 12:58 | `20261211-125131-F1-one-node-local-r1-4be0547` |
| 2:28 | `n3` restored, integrity and equivalence | 12:58 – 12:59 | `20261211-125131-F1-one-node-local-r1-4be0547` |
| 2:56 | Design `grid` deployed: the Hazelcast members in `cluster/status.sh` | 13:05 | `20261211-125904-F1-one-node-grid-r1-4be0547`, after the run |
| 3:15 | The owner of `love` in `GET /internal/placement`, and a traced search for it | 12:34 – 12:45 | between runs, not measured |
| 3:32 | `n3` killed under load in `grid`: the `migration` lines of Hazelcast's master, the gateway routing only to `n1`, Consul's errors, the repair, `n3` back, integrity and equivalence | 13:02 – 13:05, and the `migration` lines at 13:09 | `20261211-125904-F1-one-node-grid-r1-4be0547` |
| 4:38 | The rounds of `role-rotation` and the gateway following the query role | 15:26 – 15:32 | `20261211-152744-role-rotation-local-4be0547` |
| 4:58 | One `PUT` turns `n4-w1` from `query` into `indexer`, with no restart | 15:38 | between runs, not measured |
| 5:11 | Both designs from `W1` to `W4`, and the step of the decision rule that chose `local` | | `20261211-120717`, `-125431` and `-134133` of `design-comparison` |

## What differs from what the scripts expected

These are told in the video as results:

- **`F1-one-node` in `grid`, at 3:52.** From 13:02:35 to 13:04:10, while `n3` was down, the gateway of `n1` routed every search to `n1`. `n2-w1` and `n4-w1` answered `503` on `/ready/query`, because the refresh thread of each was blocked for two minutes in a Hazelcast safe-state check addressed to `n3`, so their index fell behind `TARANTINO_READY_MAX_LAG_SECONDS`. No search failed or timed out: `summary.csv` counts 6,077 answered and 0 failed during the fault. This is in the report's fault results, and the check has been bounded by `TARANTINO_PEER_TIMEOUT_SECONDS` since `0e9ff4de`. Separately, Consul on `n1` answered HTTP 500 to health queries from 13:02:10 to 13:02:16, as `health.csv` records, because `n3` was its Raft leader.
- **`F1-one-node` in `local`, at 2:45.** The fault load stopped two seconds after the restore, before `n3` answered a search, so the run records no rejoin time.

## Publishing

- Uploaded as **unlisted**, not private, so that the professors can watch it with the link, with its English subtitles as a separate track.
- The link goes in `\videourl` of `report/QueryTarantino_Stage3_Report.tex` and in `README.md`.
