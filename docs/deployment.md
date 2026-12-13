# Configuring and operating a group

Use the desktop service for every host operation. Install the package on the operator computer and on each of the four node computers, open it, then follow [the installation guide](installation.md): create or join a group, reserve a physical seat and assign the application roles. No host Bash, SSH client, GNU utilities or Java installation is needed for the downloaded application.

The official runs of 11 December 2026 were deployed on the lab with `cluster/deploy.sh` of commit [`4be05470`](https://github.com/Query-Tarantino/stage_3/tree/4be05470bcb333b8830855457ccd71f4f69206fd), not with this service; [Reproducing the lab runs](../README.md#reproducing-the-lab-runs) gives the commands.

## First start

The first computer creates a group and remains at **Puesto pendiente** until a physical seat is selected. Choose **Operador** on the computer that will administer the group and run benchmarks; choose `n1` through `n4` on the four node computers. The operator is outside the measured nodes. The group page reports each seat's preparation state and waits for the required members before starting services that need a quorum.

For the ordinary `W4` topology, `n1` and `n2` run worker, control, MongoDB, Consul server and gateway; `n3` runs worker, control, MongoDB and Consul server; `n4` runs worker and Consul client. The elected control leader and MongoDB primary are read from their services, not inferred from seat names. A second group can use the same LAN and can independently select its own `n1`.

The service checks Docker, Compose, disk, memory, LAN address and required ports before configuration. If a prerequisite needs an OS-level change, it displays the action and lets the user retry after completing it. The application does not install Docker or change firewall rules on the user's behalf.

## Operations

Use the **Clúster y roles** page to see members, seats, readiness and active roles. Use **Benchmark** to choose a pack separately for group A and B, preview its plan and start the selected group. Run histories and logs remain in the interface and in `benchmarks/runs/<run_id>/`.

For a source checkout, build the executable Java service with Maven and invoke the same operation catalog directly:

```text
mvn -B -ntp -pl services/front-end -am package -DskipTests
java -jar services/front-end/target/front-end-1.0-SNAPSHOT.jar deployment prerequisites
java -jar services/front-end/target/front-end-1.0-SNAPSHOT.jar monitor status
java -jar services/front-end/target/front-end-1.0-SNAPSHOT.jar integration-test campaign --dry-run
```

The CLI operation name is split into its area and operation arguments. For example, `deployment.deploy` is invoked as `deployment deploy`; the desktop interface starts these same Java operations through its administration API. A source checkout must have the group state and `TARANTINO_HOME` configured by the service before running group operations.

## Network and storage

The local administration page binds to `127.0.0.1:7070`; peer coordination uses the LAN peer port `7071` and UDP discovery port `7072`. Worker, control, MongoDB, Consul and gateway ports and their purposes are listed in [SPEC.md §14.4](../SPEC.md#144-ports-nodes-and-docker). If LAN broadcast is blocked, join by group code or registry address.

Each node keeps its identity, group membership, seat, role assignments and data under the desktop service's home directory. Restarting the service recovers that state. Removing a seat or group is an explicit action in the interface.

## Verification boundary

The Java operations, their local tests and the packaged macOS launch have been checked. The five-PC and two-group LAN journeys, node-failure scenarios and native Windows/Linux packages still require validation on those systems. See [desktop validation](desktop-validation.md) for the outstanding checks.
