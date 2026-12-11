# Install the desktop application

Query Tarantino publishes a desktop package from GitHub Actions for Windows, Linux and macOS, with a separate artifact for each supported processor architecture. Each package includes its Java 25 runtime, the web service, the cluster files and the workload files; you do not need Maven, Java, Git, Bash, WSL or a terminal to launch it.

## Download and open

1. Open the repository's [Releases](https://github.com/Query-Tarantino/stage_3/releases) and choose the `desktop-<commit>` prerelease for the build you want.
2. Download `SHA256SUMS` and the `tarantino-desktop-<version>-<os>-<arch>` file matching this computer. Verify the archive against the checksum if your operating system provides a checksum utility.
3. Extract the archive to a folder that can remain in place. The application locates `cluster/` and `workload/` beside its packaged application files, so keep the extracted folders together.
4. Open **Query Tarantino** from the extracted folder. The service opens its local web page in the default browser. If the browser does not open, use `http://127.0.0.1:7070/`.

The first launch may show the operating system's warning for an unsigned application. On macOS, use Finder's **Open** action from the context menu once. Windows SmartScreen may ask whether to run the downloaded application. The release's `SHA256SUMS` file lets you verify that the archive has not changed.

## Configure the first computer

The **Configuración** page checks Docker, Compose, disk, memory, LAN address and the required ports. It shows the specific action to take when a check fails and lets you retry after fixing it. Installing Docker or changing a system firewall can require administrator permission, so the application explains those actions and resumes when the prerequisite is ready.

Choose **Crear un grupo** on the first computer. Creating the group leaves its first seat pending. Choose **Operador** on the computer that will run the web administration, checks and benchmarks. Choose `n1`, `n2`, `n3` or `n4` on the remaining four physical computers. The operator assigns roles after the group seat is saved; services wait for the other required members when a quorum is not ready yet.

On a computer joining an existing group, choose that group's **Unirme** action, select an available physical seat, then assign the application roles offered for that seat. If LAN discovery is unavailable, join using the group's code or address.

Each group is independent. A second five-computer cluster can be created on the same LAN and can run alongside the first one.

## Benchmarks and books

The **Benchmark** page lets you choose a pack separately for cluster A and cluster B, preview its plan, and start either cluster independently. **Comparar en este ordenador** is a separate single-computer experiment. Runs, logs and outputs remain available in the page and in the distribution's `benchmarks/runs/` folder.

The **Biblioteca** page lists downloaded books. A complete downloaded copy can be read before it is published to the search index. Open **Leer** to read the full text, adjust the font size and choose a light or dark theme.

The desktop application keeps its machine identity, group membership, assignments, jobs and local state when it is opened again.
