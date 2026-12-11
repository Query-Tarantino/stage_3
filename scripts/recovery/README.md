# Process-failure matrix

Every command runs from the root of the repository, on one machine, with the single-host stack. From a clone, `query-tarantino` is `java -jar services/front-end/target/front-end-1.0-SNAPSHOT-shaded.jar` after `mvn -DskipTests package`.

Each row of the matrix (`SPEC.md` §8.2) stops a process at one transition and checks that every book still ends `PUBLISHED`, searchable exactly once and in a single published batch:

```bash
query-tarantino integration-test recovery 07
query-tarantino integration-test recovery 07 grid
```

`integration-test.recovery <row> [<design> [<take>]]` brings up `docker-compose.dev.yml` with three workers and two `control` instances and the short timing of `scripts/recovery/recovery.env`, and takes the design and the take from its arguments or from `TARANTINO_INDEX_DESIGN` and `TARANTINO_QUEUE_TAKE`, `local` and `transactional` by default. Rows 01 to 09 use a crash point, `TARANTINO_CRASH_AT=<role>:<point>`, set on the first worker only: the other two start without it, so exactly one worker stops, and the operation removes it and starts a new one without the variable while the others keep working; row 10 pauses a worker for longer than its leases; row 11 kills the `control` leader; row 12 stops MongoDB; row 13 kills a worker while `bench` searches.

Rows 05 and 06 take their messages inside a transaction, the default; `TARANTINO_QUEUE_TAKE=plain` runs them with Stage 2's take. CI runs the thirteen rows in each design on every pull request to `main`, and rows 05 and 06 with both takes. These are test runs: they are kept as workflow artifacts and never committed. The failures of whole nodes, on the lab and under load, are in [scripts/chaos/README.md](../chaos/README.md).
