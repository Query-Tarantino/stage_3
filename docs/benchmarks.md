# Benchmarks

Run experiments from the desktop service's **Benchmark** page. Select a pack independently for cluster A and B, preview the destination and effective plan, then start only the group you chose. The interface observes the run without adding search traffic during a measured window. Every operation writes its original output under `benchmarks/runs/<run_id>/`.

The official runs of 11 December 2026 were made on the lab with `scripts/bench/` of commit [`4be05470`](https://github.com/Query-Tarantino/stage_3/tree/4be05470bcb333b8830855457ccd71f4f69206fd), not with this service; [Reproducing the lab runs](../README.md#reproducing-the-lab-runs) gives their commands.

The same Java operations are available in a source checkout after building `services/front-end`:

```text
mvn -B -ntp -pl services/front-end -am package -DskipTests
java -jar services/front-end/target/front-end-1.0-SNAPSHOT.jar integration-test campaign --dry-run
java -jar services/front-end/target/front-end-1.0-SNAPSHOT.jar integration-test campaign --only comparison --dry-run
java -jar services/front-end/target/front-end-1.0-SNAPSHOT.jar integration-test campaign --only behaviour --dry-run
java -jar services/front-end/target/front-end-1.0-SNAPSHOT.jar integration-test campaign --only faults --dry-run
```

## Available experiments

| Experiment | Java operation | What it measures |
| --- | --- | --- |
| `design-comparison` | `integration-test.design-comparison` | `local` and `grid` across W1–W4: ingestion, indexing, search and resources |
| `grid-backups` | `integration-test.grid-backups` | Grid at W4 with backups disabled, compared with the W4 baseline |
| `index-batch` | `integration-test.index-batch` | Index batches of 100 versus 250 books |
| `doc-replicas` | `integration-test.doc-replicas` | Local design with one versus two document copies |
| `index-freshness` | `integration-test.index-freshness` | Time from an acknowledged update to correct search answers |
| `routing-trace` | `integration-test.routing-trace` | Routing through join, leave and recovery transitions |
| `role-rotation` | `integration-test.role-rotation` | The worker-by-task role matrix |
| `course-client` | `integration-test.course-client` | The official course load client; requires its JAR |
| `queue-take` | `integration-test.queue-take` | Recovery of a claimed message on the single-host development stack |
| `local-comparison` | `integration-test.local-comparison` | Local versus grid processes on one computer, separate from cluster results |

The `comparison` pack includes design comparison and grid backups. The `behaviour` pack includes freshness, routing and role rotation. The `faults` pack includes the fault scenarios described in [faults.md](faults.md). The `six` pack requires six nodes plus the operator and is incompatible with a regular five-computer group. Campaign planning validates design and script selections and applies the repetition, client and timing defaults in [SPEC.md §9](../SPEC.md#9-experiments).

## Corpus and expected answers

`builds.fill-cache` prepares the 2,800 books listed in `workload/corpus.sha256`, verifies every text and retrieves checksum-pinned canonical copies when Gutenberg's current mirror has changed a book. CI calls the same Java implementation. A packaged service keeps its cache under `TARANTINO_HOME/builds/benchmarks`; repository CI sets `TARANTINO_BENCHMARKS=benchmarks`.

The first 2,000 ids are `workload/tranche1_ids.txt`; the other 800 are `workload/tranche2_ids.txt`. Expected answers are committed under `workload/expected/` and are generated from the corpus, not a running system.

For figures and summaries, use the existing Java `bench` tools and `benchmarks/figures.csv`. The raw run directories remain the source of evidence; do not cite the excluded `gateway/` or `load/` request logs in figures.
