# Install the desktop application

The GitHub release contains a `jpackage` application image for Windows x64, Linux x64 and arm64, and macOS x64 and arm64. It also contains native `.msi` (Windows x64), `.deb` (Linux) and `.pkg` (macOS) installers. Every artifact includes the Java 25 runtime, web service, cluster files and workload files; launching it needs no Maven, Java, Git, Bash or WSL, and on Windows and Linux no terminal either.

## Download and open

1. Open the repository's [Releases](https://github.com/Query-Tarantino/stage_3/releases) and choose the `desktop-<commit>` prerelease for the build you want.
2. Download `SHA256SUMS` and the installer matching this computer when available. Choose the `.pkg`, `.deb` or `.msi` installer for your operating system, or the matching `.zip` / `.tar.gz` application image. Verify the downloaded file against its checksum.
3. Open the installer and follow the operating system's prompts. For an application image, extract it to a folder that can remain in place.
4. On Windows and Linux, open **Query Tarantino** from the installed applications or the extracted folder (`bin/query-tarantino` on Linux). On macOS, launch it from Terminal, as the next section shows. It opens the local web page in the default browser. If the browser does not open, use `http://127.0.0.1:7070/`.

The first launch may show the operating system's warning for an unsigned application or installer. Windows SmartScreen may ask whether to run the installer. `SHA256SUMS` covers the native installer and the portable archive.

## Launch on macOS

An application opened from Finder or the Dock gets only `/usr/bin:/bin:/usr/sbin:/sbin` as its `PATH`, so it does not find `docker`, which Docker Desktop installs in `/usr/local/bin` or `~/.docker/bin` and Homebrew in `/opt/homebrew/bin`, and the three Docker checks fail. Launched from Terminal, it inherits the shell's `PATH` and Docker settings:

```bash
"/Applications/Query Tarantino.app/Contents/MacOS/Query Tarantino"
```

for the `.pkg`, or `"<folder>/Query Tarantino.app/Contents/MacOS/Query Tarantino"` for the extracted `.zip`. Ctrl-C in that Terminal stops it. If macOS refuses the unsigned application the first time, open it once with Finder's **Open** action from the context menu, quit it, and launch it from Terminal from then on.

The application keeps its identity, group, seat and jobs in `~/Library/Application Support/QueryTarantino`. To try the first enrollment again from nothing, quit it and start it with an empty folder of its own:

```bash
TARANTINO_HOME="$HOME/tarantino-trial" "/Applications/Query Tarantino.app/Contents/MacOS/Query Tarantino"
```

## Configure the first computer

The **Configuración** page checks Docker, Compose, disk, memory, LAN address and the required ports. It shows the specific action to take when a check fails and lets you retry after fixing it. Installing Docker or changing a system firewall can require administrator permission, so the application explains those actions and resumes when the prerequisite is ready.

Choose **Crear un grupo** on the first computer. Creating the group leaves its first seat pending. Choose **Operador** on the computer that will run the web administration, checks and benchmarks. Choose `n1`, `n2`, `n3` or `n4` on the remaining four physical computers. The operator assigns roles after the group seat is saved; services wait for the other required members when a quorum is not ready yet.

On a computer joining an existing group, choose that group's **Unirme** action, select an available physical seat, then assign the application roles offered for that seat. If LAN discovery is unavailable, join using the group's code or address.

Each group is independent. A second five-computer cluster can be created on the same LAN and can run alongside the first one.

## Benchmarks and books

The **Benchmark** page lets you choose a pack separately for cluster A and cluster B, preview its plan, and start either cluster independently. **Comparar en este ordenador** is a separate single-computer experiment. Runs, logs and outputs remain available in the page and in the distribution's `benchmarks/runs/` folder.

The **Biblioteca** page lists downloaded books. A complete downloaded copy can be read before it is published to the search index. Open **Leer** to read the full text, adjust the font size and choose a light or dark theme.

The desktop application keeps its machine identity, group membership, assignments, jobs and local state when it is opened again.
