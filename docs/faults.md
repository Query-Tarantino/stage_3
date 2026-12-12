# Fault scenarios

Fault experiments run through the Java desktop service. Select the `faults` pack on the Benchmark page, inspect its preview and start the chosen group. The operation establishes a healthy baseline, records the fault and recovery, checks data integrity and equivalence, and stores each run under `benchmarks/runs/<run_id>/`.

For a source checkout, build the front-end jar and print the plan without inducing a fault:

```text
mvn -B -ntp -pl services/front-end -am package -DskipTests
java -jar services/front-end/target/front-end-1.0-SNAPSHOT.jar integration-test fault F1-one-node local --dry-run
java -jar services/front-end/target/front-end-1.0-SNAPSHOT.jar integration-test fault F1-one-node grid --dry-run
```

| Scenario | Configuration | Fault | Expected limit |
| --- | --- | --- | --- |
| `F1-one-node` | W4 | Stop n3, including worker, MongoDB secondary, Consul server and control follower | Within the supported one-node limit in both designs |
| `F1p-one-node-paused` | W4 | Pause all processes on n3 | Within the supported limit; paused connections differ from refused connections |
| `F2-two-nodes` | W4 | Stop n3 and n4 together | Limit test in both designs |
| `F3-three-nodes` | W6 | Stop n4, n5 and n6 together | Limit test; requires six nodes plus the operator |
| `L1-majority-loss` | W4 | Stop n2 and n3, removing two MongoDB members and Consul servers | Limit test in both designs |
| `P1-worker-process` | W4 | Stop only the worker process on n3 | Within the supported limit in both designs |
| `C1-cold-restart` | W4 | Stop the whole group, including the n1 gateway | Limit test in both designs |

The operator can also stop or restore one node or process through the Java operations `deployment.node-stop`, `deployment.node-restore`, `deployment.node-pause`, `deployment.node-resume`, `deployment.process-kill` and `deployment.process-start`. The desktop service sends these requests to the selected node; no host SSH helper is used.

No physical fault run was performed as part of this migration. Validate the scenarios on the five-PC lab before using their results as cluster evidence. The six-node case needs additional hardware and is not supported by a normal five-PC group.
