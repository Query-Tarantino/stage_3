package org.ulpgc.tarantino.frontend;

import org.ulpgc.tarantino.devops.deployment.model.group.SeatState;
import org.ulpgc.tarantino.devops.core.adapters.Distribution;
import org.ulpgc.tarantino.devops.core.adapters.DistributionRoot;
import org.ulpgc.tarantino.devops.core.adapters.EnvFiles;
import org.ulpgc.tarantino.devops.core.adapters.FileJobStore;
import org.ulpgc.tarantino.devops.core.adapters.SystemProcessRunner;
import org.ulpgc.tarantino.devops.core.commands.JobRunner;
import org.ulpgc.tarantino.devops.builds.FillCacheOperation;
import org.ulpgc.tarantino.devops.delivery.ManifestOperation;
import org.ulpgc.tarantino.devops.delivery.adapters.operations.StageOperation;
import org.ulpgc.tarantino.devops.core.commands.OperationCatalog;
import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.Operation;
import org.ulpgc.tarantino.devops.integrationtest.adapters.BenchRunRecords;
import org.ulpgc.tarantino.devops.integrationtest.adapters.ControlWorkerRoles;
import org.ulpgc.tarantino.devops.integrationtest.adapters.DevStackRowRecovery;
import org.ulpgc.tarantino.devops.integrationtest.adapters.DistributionCheckout;
import org.ulpgc.tarantino.devops.integrationtest.adapters.DockerLocalStack;
import org.ulpgc.tarantino.devops.integrationtest.adapters.DockerCourseClient;
import org.ulpgc.tarantino.devops.integrationtest.adapters.EnrolledGroupDeployment;
import org.ulpgc.tarantino.devops.integrationtest.adapters.GitSessionRuns;
import org.ulpgc.tarantino.devops.integrationtest.adapters.GroupLabNodes;
import org.ulpgc.tarantino.devops.integrationtest.adapters.HttpIngestion;
import org.ulpgc.tarantino.devops.integrationtest.adapters.InProcessBackgroundTools;
import org.ulpgc.tarantino.devops.integrationtest.adapters.InProcessBench;
import org.ulpgc.tarantino.devops.integrationtest.adapters.SessionFile;
import org.ulpgc.tarantino.devops.integrationtest.adapters.operations.CampaignOperation;
import org.ulpgc.tarantino.devops.integrationtest.adapters.operations.ComparisonOperation;
import org.ulpgc.tarantino.devops.integrationtest.adapters.operations.EndToEndOperation;
import org.ulpgc.tarantino.devops.integrationtest.adapters.operations.FaultOperation;
import org.ulpgc.tarantino.devops.integrationtest.adapters.operations.GroupExperimentOperation;
import org.ulpgc.tarantino.devops.integrationtest.adapters.operations.LocalComparisonOperation;
import org.ulpgc.tarantino.devops.integrationtest.adapters.operations.NetworkEndOperation;
import org.ulpgc.tarantino.devops.integrationtest.adapters.operations.QueueTakeOperation;
import org.ulpgc.tarantino.devops.integrationtest.adapters.operations.RecoveryDelayOperation;
import org.ulpgc.tarantino.devops.integrationtest.adapters.operations.RecoveryOperation;
import org.ulpgc.tarantino.devops.integrationtest.adapters.operations.SessionOperation;
import org.ulpgc.tarantino.devops.integrationtest.adapters.operations.ToolOperation;
import org.ulpgc.tarantino.devops.integrationtest.commands.Campaign;
import org.ulpgc.tarantino.devops.integrationtest.commands.ComparisonBlock;
import org.ulpgc.tarantino.devops.integrationtest.commands.CourseClientLoad;
import org.ulpgc.tarantino.devops.integrationtest.commands.EndToEnd;
import org.ulpgc.tarantino.devops.integrationtest.commands.FaultRun;
import org.ulpgc.tarantino.devops.integrationtest.commands.IndexFreshness;
import org.ulpgc.tarantino.devops.integrationtest.commands.LabSessions;
import org.ulpgc.tarantino.devops.integrationtest.commands.LocalComparison;
import org.ulpgc.tarantino.devops.monitor.adapters.operations.CollectOperation;
import org.ulpgc.tarantino.devops.monitor.adapters.operations.NodeGetOperation;
import org.ulpgc.tarantino.devops.monitor.adapters.operations.NodeSamplesOperation;
import org.ulpgc.tarantino.devops.monitor.adapters.operations.StatusOperation;
import org.ulpgc.tarantino.devops.monitor.adapters.samples.DockerSampleStreams;
import org.ulpgc.tarantino.devops.monitor.adapters.samples.ProcHostLoop;
import org.ulpgc.tarantino.devops.monitor.commands.ClusterStatus;
import org.ulpgc.tarantino.devops.monitor.commands.CollectLogs;
import org.ulpgc.tarantino.devops.integrationtest.commands.RoleRotation;
import org.ulpgc.tarantino.devops.integrationtest.commands.RoutingTrace;
import org.ulpgc.tarantino.devops.integrationtest.commands.SingleDeployment;
import org.ulpgc.tarantino.devops.deployment.adapters.operations.DeployOperation;
import org.ulpgc.tarantino.devops.deployment.adapters.operations.NodeComposeOperation;
import org.ulpgc.tarantino.devops.deployment.adapters.operations.NodeFactsOperation;
import org.ulpgc.tarantino.devops.deployment.adapters.operations.TeardownOperation;
import org.ulpgc.tarantino.devops.deployment.adapters.peer.HttpNodeFleet;
import org.ulpgc.tarantino.devops.deployment.commands.DeployGroup;
import org.ulpgc.tarantino.devops.deployment.model.node.NodeAction;
import org.ulpgc.tarantino.devops.monitor.NodeLogs;
import org.ulpgc.tarantino.devops.monitor.NodeStatus;
import org.ulpgc.tarantino.devops.core.ports.JobStore;
import org.ulpgc.tarantino.devops.core.ports.ProcessRunner;
import org.ulpgc.tarantino.devops.deployment.adapters.ClusterFilesSource;
import org.ulpgc.tarantino.devops.deployment.adapters.DirectoryCorpusMirror;
import org.ulpgc.tarantino.devops.deployment.adapters.DockerNodeEngine;
import org.ulpgc.tarantino.devops.deployment.adapters.DockerProcessCli;
import org.ulpgc.tarantino.devops.deployment.adapters.NetworkQuorumProbe;
import org.ulpgc.tarantino.devops.deployment.adapters.operations.SeatDownOperation;
import org.ulpgc.tarantino.devops.deployment.adapters.operations.SeatUpOperation;
import org.ulpgc.tarantino.devops.deployment.adapters.FileDeploymentRecord;
import org.ulpgc.tarantino.devops.deployment.adapters.FileMachineStore;
import org.ulpgc.tarantino.devops.deployment.adapters.FileRegistryStore;
import org.ulpgc.tarantino.devops.deployment.adapters.HttpControlClient;
import org.ulpgc.tarantino.devops.deployment.adapters.JavaHostFacts;
import org.ulpgc.tarantino.devops.deployment.adapters.LocalNodeFacts;
import org.ulpgc.tarantino.devops.deployment.adapters.UdpDiscovery;
import org.ulpgc.tarantino.devops.deployment.adapters.peer.HttpRegistryClient;
import org.ulpgc.tarantino.devops.deployment.adapters.operations.PrerequisitesOperation;
import org.ulpgc.tarantino.devops.deployment.commands.BringUpSeat;
import org.ulpgc.tarantino.devops.deployment.commands.CheckPrerequisites;
import org.ulpgc.tarantino.devops.deployment.commands.Enrollment;
import org.ulpgc.tarantino.devops.deployment.commands.GroupDirectory;
import org.ulpgc.tarantino.devops.deployment.commands.GroupRoles;
import org.ulpgc.tarantino.devops.deployment.commands.HostedGroupRegistry;
import org.ulpgc.tarantino.devops.deployment.commands.PlanDeployment;
import org.ulpgc.tarantino.devops.deployment.model.group.Announcement;
import org.ulpgc.tarantino.devops.deployment.model.group.LocalMachine;
import org.ulpgc.tarantino.devops.deployment.model.Requirements;
import org.ulpgc.tarantino.frontend.adapters.PeerPortProbe;
import org.ulpgc.tarantino.devops.monitor.adapters.library.HttpDocumentPeers;
import org.ulpgc.tarantino.devops.monitor.adapters.library.HttpPublishedBooks;
import org.ulpgc.tarantino.devops.monitor.adapters.library.MongoBookCatalog;
import org.ulpgc.tarantino.devops.monitor.commands.BookFactsCache;
import org.ulpgc.tarantino.devops.monitor.commands.BrowseCatalog;
import org.ulpgc.tarantino.devops.monitor.commands.ReadBook;
import org.ulpgc.tarantino.frontend.model.DesktopSettings;

import java.net.InetAddress;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.BooleanSupplier;

/** Wires the desktop service by its constructors (SPEC §3 and §14.2). */
public final class DesktopFactory {

    private static final String WORKER_HEAP = "TARANTINO_WORKER_HEAP";
    private static final String LOOPBACK = "127.0.0.1";
    private static final Duration DEPLOY_WAIT = Duration.ofSeconds(300);
    private static final Duration DEPLOY_POLL = Duration.ofSeconds(2);
    private static final Duration NODE_JOB_POLL = Duration.ofSeconds(1);
    private static final Duration INGEST_RETRY = Duration.ofSeconds(1);
    private static final String PEER_TIMEOUT = "TARANTINO_PEER_TIMEOUT_SECONDS";
    private static final String PUBLIC_PORT = "TARANTINO_PUBLIC_PORT";
    private static final String DEFAULT_PUBLIC_PORT = "80";
    private static final String PROC = "/proc";

    private final DesktopSettings settings;
    private final Path distribution = DistributionRoot.current();
    private final ProcessRunner processes = new SystemProcessRunner();
    private final JobStore jobStore;
    private final CheckPrerequisites prerequisites;
    private final OperationCatalog catalog;
    private final Set<OperationName> nodeOperationNames;
    private final BooleanSupplier peerPort;
    private final Clock clock = Clock.systemUTC();
    private final HostedGroupRegistry registry;
    private final Enrollment enrollment;
    private final GroupDirectory directory = new GroupDirectory(clock);
    private final DockerNodeEngine engine;
    private final JobRunner jobs;
    private final GroupRoles roles;
    private final BrowseCatalog catalogOfBooks;
    private final ReadBook reader;

    public DesktopFactory(DesktopSettings settings) {
        this.settings = settings;
        this.peerPort = new PeerPortProbe(settings.peerPort());
        this.jobStore = new FileJobStore(settings.home());
        JavaHostFacts host = new JavaHostFacts(settings.home(), settings.lanAddress());
        this.prerequisites = new CheckPrerequisites(new DockerProcessCli(processes, settings.home()), host, requirements());
        FileMachineStore machines = new FileMachineStore(settings.home());
        LocalMachine machine = new LocalMachine(machines.identity(), hostname(), host.lanAddress().orElse(LOOPBACK));
        this.registry = new HostedGroupRegistry(new FileRegistryStore(settings.home()));
        this.enrollment = new Enrollment(machine, settings.peerPort(), machines, registry, new HttpRegistryClient(), clock);
        Distribution packaged = new Distribution(distribution, processes);
        ClusterFilesSource source = new ClusterFilesSource(packaged);
        this.engine = new DockerNodeEngine(processes, settings.home(), packaged.cluster());
        DirectoryCorpusMirror mirror = new DirectoryCorpusMirror(settings.home().resolve(DockerNodeEngine.MIRROR),
                distribution.resolve("workload").resolve("corpus.sha256"), source.corpusImage(), engine, processes);
        BringUpSeat bringUp = new BringUpSeat(new PlanDeployment(), source, engine, mirror, new NetworkQuorumProbe());
        this.roles = new GroupRoles(enrollment, new HttpControlClient());
        DockerSampleStreams samples = new DockerSampleStreams(processes, settings.home(), engine,
                new ProcHostLoop(Path.of(PROC), Runtime.getRuntime().availableProcessors()), host::lanAddress);
        List<Operation> nodeOperations = Stream.<Stream<? extends Operation>>of(Stream.of(new SeatUpOperation(enrollment, bringUp), new SeatDownOperation(enrollment, engine),
                        new NodeSamplesOperation(samples, roles::node), new NodeFactsOperation(new LocalNodeFacts(processes, settings.home(), host::lanAddress)),
                        new NodeGetOperation(engine, roles::node)),
                NetworkEndOperation.both().stream(),
                Stream.of(NodeAction.DEPLOYMENT, List.of(NodeLogs.ACTION), NodeStatus.ACTIONS).flatMap(List::stream)
                        .map(action -> new NodeComposeOperation(action, engine, roles::node, clock,
                                () -> enrollment.report(SeatState.STOPPED, List.of()))))
                .<Operation>flatMap(operations -> operations).toList();
        this.nodeOperationNames = nodeOperations.stream().map(Operation::name).collect(Collectors.toUnmodifiableSet());
        HttpNodeFleet fleet = new HttpNodeFleet(settings.peerPort(), NODE_JOB_POLL);
        FileDeploymentRecord lastDeployment = new FileDeploymentRecord(settings.home());
        DeployGroup deploy = new DeployGroup(enrollment, fleet, source, lastDeployment, roles::workers, DEPLOY_WAIT, DEPLOY_POLL);
        DevStackRowRecovery rows = new DevStackRowRecovery(processes, distribution);
        CollectLogs logs = new CollectLogs(fleet);
        EnrolledGroupDeployment group = new EnrolledGroupDeployment(enrollment, deploy, lastDeployment, logs, fleet, clock,
                packaged.cluster(), System.getenv());
        GroupLabNodes labNodes = new GroupLabNodes(group);
        InProcessBench tools = new InProcessBench(labNodes);
        BenchRunRecords runs = new BenchRunRecords(labNodes);
        List<Operation> operatorOperations = List.of(new PrerequisitesOperation(prerequisites, peerPort),
                new FillCacheOperation(distribution, settings.home().resolve("builds/benchmarks"), System.getenv()),
                new StageOperation(packaged, DesktopFactory::desktopJar, clock),
                new DeployOperation(deploy), new TeardownOperation(deploy), new RecoveryOperation(rows, System.getenv()),
                new QueueTakeOperation(rows), new RecoveryDelayOperation(distribution),
                new CollectOperation(enrollment, logs, distribution), new StatusOperation(enrollment, new ClusterStatus(fleet)),
                new EndToEndOperation(new EndToEnd(group, tools, runs, distribution, clock)),
                ToolOperation.bench(tools, group), ToolOperation.checks(tools, group));
        SingleDeployment oneDeployment = new SingleDeployment(group, runs, distribution);
        InProcessBackgroundTools background = new InProcessBackgroundTools();
        DockerCourseClient courseClient = new DockerCourseClient(processes, packaged::commit, settings.home());
        List<Operation> experiments = Stream.concat(ComparisonOperation.all(new ComparisonBlock(group, tools, runs, distribution, clock), System.getenv()).stream(),
                Stream.of(new GroupExperimentOperation(IndexFreshness.NAME, List.of(), ignored -> new IndexFreshness(tools, distribution), oneDeployment),
                        new GroupExperimentOperation(RoleRotation.NAME, List.of(), ignored -> new RoleRotation(tools, clock), oneDeployment),
                        new GroupExperimentOperation(CourseClientLoad.NAME, List.of("path to load-test.jar"),
                                jar -> new CourseClientLoad(Path.of(jar.getFirst()), courseClient, group, tools, distribution), oneDeployment),
                        new GroupExperimentOperation(RoutingTrace.NAME, List.of(),
                                ignored -> new RoutingTrace(group, tools, background, new ControlWorkerRoles(roles), distribution, clock), oneDeployment),
                        new FaultOperation(new FaultRun(group, tools, background, new HttpIngestion(INGEST_RETRY), runs, distribution, clock)),
                        new LocalComparisonOperation(new LocalComparison(new DockerLocalStack(processes, distribution),
                                new DirectoryCorpusMirror(distribution.resolve("benchmarks").resolve("mirror"), distribution.resolve("workload").resolve("corpus.sha256"),
                                        source.corpusImage(), engine, processes), tools, background, runs, distribution), System.getenv()))).toList();
        SessionFile sessionFile = new SessionFile(settings.home(), packaged.cluster());
        LabSessions sessions = new LabSessions(group, labNodes, tools, runs, sessionFile, new GitSessionRuns(packaged, processes, settings.home()),
                requirements(), distribution, clock);
        Campaign campaign = new Campaign(name -> experiments.stream().filter(operation -> operation.name().toString().equals(name)).findFirst(),
                tools, runs, new DistributionCheckout(packaged, processes), sessionFile, group, courseClient, distribution, System.getenv());
        this.catalog = new OperationCatalog(Stream.of(operatorOperations, experiments, List.<Operation>of(new CampaignOperation(campaign), new ManifestOperation()), SessionOperation.both(sessions), nodeOperations)
                .flatMap(List::stream).toList());
        this.jobs = new JobRunner(catalog, jobStore, clock);
        BookFactsCache facts = new BookFactsCache();
        MongoBookCatalog books = new MongoBookCatalog(roles::mongoUri);
        Duration peerTimeout = Duration.ofSeconds(Long.parseLong(EnvFiles.read(packaged.cluster().resolve("timing.env")).get(PEER_TIMEOUT)));
        int publicPort = Integer.parseInt(EnvFiles.read(packaged.cluster().resolve("resources.env")).getOrDefault(PUBLIC_PORT, DEFAULT_PUBLIC_PORT));
        this.catalogOfBooks = new BrowseCatalog(books, new HttpPublishedBooks(roles::gateways, publicPort), facts);
        this.reader = new ReadBook(books, new HttpDocumentPeers(roles::workers, peerTimeout), facts);
    }

    /** The operations of SPEC §14.7 a node runs for its group's operator machine. */
    public Set<OperationName> nodeOperations() {
        return nodeOperationNames;
    }

    /** The package or the clone this service runs from, whose {@code benchmarks/runs} holds its runs. */
    public Path distribution() {
        return distribution;
    }

    public DesktopSettings settings() {
        return settings;
    }

    public ProcessRunner processes() {
        return processes;
    }

    public OperationCatalog catalog() {
        return catalog;
    }

    public JobStore jobStore() {
        return jobStore;
    }

    public JobRunner jobRunner() {
        return jobs;
    }

    public CheckPrerequisites prerequisites() {
        return prerequisites;
    }

    public Clock clock() {
        return clock;
    }

    public HostedGroupRegistry registry() {
        return registry;
    }

    public String localGroup() {
        return enrollment.membership().map(membership -> membership.copy().name()).orElse(null);
    }

    public Enrollment enrollment() {
        return enrollment;
    }

    public GroupRoles roles() {
        return roles;
    }

    public BrowseCatalog booksCatalog() {
        return catalogOfBooks;
    }

    public ReadBook reader() {
        return reader;
    }

    public GroupDirectory directory() {
        return directory;
    }

    /** Discovery, which also refreshes this computer's copy of its group's registry every 2 s (SPEC §14.3). */
    public UdpDiscovery discovery() {
        return new UdpDiscovery(settings.discoveryPort(), enrollment.machine().address(), this::announcement, directory::heard);
    }

    private Optional<Announcement> announcement() {
        return enrollment.membership().map(membership -> Announcement.of(membership.registry(), membership.copy()));
    }

    public BooleanSupplier peerPort() {
        return peerPort;
    }

    private Requirements requirements() {
        String heap = EnvFiles.read(distribution.resolve("cluster").resolve("resources.env")).get(WORKER_HEAP);
        return Requirements.forWorkerHeap(gibibytes(heap) * Requirements.GIB, settings.peerPort());
    }

    private static String hostname() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (UnknownHostException unnamed) {
            return LOOPBACK;
        }
    }

    /** The packaged desktop jar, or empty when the service runs from classes in a development environment. */
    private static Optional<Path> desktopJar() {
        try {
            Path location = Path.of(DesktopFactory.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            return Optional.of(location).filter(path -> path.getFileName().toString().endsWith(".jar"));
        } catch (URISyntaxException | NullPointerException unavailable) {
            return Optional.empty();
        }
    }

    private static long gibibytes(String heap) {
        String value = heap.toLowerCase(Locale.ROOT);
        if (!value.matches("[0-9]+g")) {
            throw new IllegalArgumentException(WORKER_HEAP + " must be whole GiB, as 3g: " + heap);
        }
        return Long.parseLong(value.substring(0, value.length() - 1));
    }
}
