# Desktop distribution validation

## Automated coverage

The Maven reactor is verified with Java 25 using:

```text
mvn clean verify
```

The desktop workflow builds a separate `jpackage` app image for Windows x64/arm64, Linux x64/arm64 and macOS x64/arm64. Each runner launches the packaged application outside its install directory and checks that it can resolve the bundled distribution root. The release job archives each app image and publishes SHA-256 checksums.

The gateway integration test runs nginx, Consul and a backend in Docker. It creates containers and copies configuration into them with `docker cp`, so it does not depend on host bind-mount paths being shared with Docker Desktop or Colima.

The source checkout still contains shell helper libraries used by its legacy experiment scripts. Their Java operations are implemented for the desktop service; removing those helpers is a separate retirement step after each remaining source-checkout caller has matching dry-run evidence and lab equivalence. The downloaded application does not source these shell files.

## Validation completed on the development machine

The full Maven reactor passed on macOS Apple Silicon with Java 25, Docker/Colima and MongoDB 7. The local Mongo instance used `TARANTINO_MONGO_URI=mongodb://127.0.0.1:37017`; this avoids an intermittent Colima/Testcontainers issue where a dynamically published Mongo port accepts TCP but the Mongo driver receives an end-of-stream during handshake. The Mongo container used for this run was stopped afterward.

The full 2,800-book corpus was downloaded and compared on this machine. The current Gutenberg HTTP mirror differed from the pinned manifest for 18 texts; `builds.fill-cache` restored those exact files from the checksum-addressed release `corpus-97b2148ec32f`, then `cluster/corpus/check-mirror.sh` reported that all 2,800 mirror books matched `workload/corpus.sha256`.

The `GatewayConsulDockerTest` integration test passed against the local Docker engine. The macOS arm64 app image was also smoke-launched from a working directory outside the package root. Other architecture packages are built and smoke-tested by their matching GitHub Actions runners, not by this machine.

## Checks still requiring external machines

The local verification does not prove behavior across two physical five-PC clusters or across a real LAN. Before treating the lab flow as fully validated, run and record these checks on the target hardware:

- Create two independent groups of five PCs on one LAN, join each node, and confirm each group can have its own `n1` without cross-joining.
- Race two PCs for one seat, restart a node, and confirm identity, seat and roles recover without duplicate enrollment.
- Run independently selected benchmark packs on clusters A and B at the same time and confirm separate `run_id`s and output histories.
- Exercise a node loss and restoration, check data integrity and query equivalence, and retain the generated recovery and fault-run artifacts.
- Open the downloaded package on Windows x64/arm64, Linux x64/arm64 and macOS x64/arm64. Record the OS version, architecture, Docker version and whether OS security prompts or permissions interrupted setup.

The six GitHub Actions jobs verify packaging and launch on their hosted runners; they do not substitute for the physical LAN, five-PC, simultaneous-cluster or node-failure checks above. The Windows and Linux user-interface journeys and all physical-cluster checks remain pending until run on those systems.
