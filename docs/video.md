# Recording the demonstration

Record the desktop service on a physical lab only after the external checks in [desktop-validation.md](desktop-validation.md) pass. The demonstration should show the operator configuring a group, the five physical seats and roles, and the two independent benchmark controls. If fault experiments are recorded, use the `faults` pack and keep its complete run as evidence.

## Recording rules

- Record only real runs and keep each `run_id` visible in the notes and captions.
- Do not interact with a group during a measured window. The progress panel may observe logs and job state; do not send search requests or alter roles during measurement.
- Show failures and recovery as observed. Do not edit away an outage or present an unverified expectation as a result.
- Retain the original `benchmarks/runs/<run_id>/` directory and follow the archive procedure in `docs/installation.md` before leaving the lab.

## Suggested sequence

1. Show **Configuración** and the prerequisite checks, then create a group on the first computer.
2. Show the pending operator seat, add the four node computers, and select roles after the physical seats are saved.
3. Show cluster readiness, the elected leader and the MongoDB primary as reported by the service.
4. Preview a benchmark pack, show its destination and effective plan, and start it. Use separate groups for A and B if showing concurrent runs.
5. Show the run id, independent progress, logs and resulting files. Open a downloaded book in **Biblioteca** if the book-reading flow is part of the presentation.
6. If a node-failure demonstration is included, use a separately scheduled fault run and show its recovery and integrity results without interrupting an official benchmark.

The physical cluster workflows have not been validated yet. Until that is done, record the desktop and single-computer flows only, and label simulated or CI evidence accurately.
