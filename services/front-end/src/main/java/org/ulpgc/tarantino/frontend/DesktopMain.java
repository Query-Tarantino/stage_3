package org.ulpgc.tarantino.frontend;

import io.javalin.Javalin;
import org.ulpgc.tarantino.devops.core.adapters.DesktopHome;
import org.ulpgc.tarantino.devops.core.commands.JobRunner;
import org.ulpgc.tarantino.frontend.adapters.BrowserOpener;
import org.ulpgc.tarantino.frontend.adapters.DistributionDirectory;
import org.ulpgc.tarantino.frontend.adapters.SeatKeeper;
import org.ulpgc.tarantino.frontend.adapters.cli.CommandLine;
import org.ulpgc.tarantino.frontend.adapters.jobs.AdminJobService;
import org.ulpgc.tarantino.frontend.adapters.jobs.LocalJobService;
import org.ulpgc.tarantino.frontend.ports.JobService;
import org.ulpgc.tarantino.frontend.adapters.http.AdminApi;
import org.ulpgc.tarantino.frontend.adapters.http.BenchmarksApi;
import org.ulpgc.tarantino.frontend.adapters.http.GroupApi;
import org.ulpgc.tarantino.frontend.adapters.http.LibraryApi;
import org.ulpgc.tarantino.frontend.adapters.http.PeerApi;
import org.ulpgc.tarantino.frontend.adapters.http.PeerBenchmarksApi;
import org.ulpgc.tarantino.frontend.adapters.http.PeerJobsApi;
import org.ulpgc.tarantino.frontend.adapters.http.PeerServer;
import org.ulpgc.tarantino.frontend.adapters.http.PrerequisitesApi;
import org.ulpgc.tarantino.frontend.adapters.http.RolesApi;
import org.ulpgc.tarantino.frontend.adapters.http.RunFiles;
import org.ulpgc.tarantino.frontend.adapters.http.WebServer;
import org.ulpgc.tarantino.frontend.model.DesktopSettings;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;

/**
 * The launcher and the CLI of the desktop service: without arguments, or with {@code --no-browser}, it starts the
 * service and opens the web interface; with an operation, it runs it in the foreground (SPEC §14.1 and §14.2).
 */
public final class DesktopMain {

    private static final String NO_BROWSER = "--no-browser";
    private static final Duration COMMAND_LINE_POLL = Duration.ofMillis(500);
    private static final int OK = 200;
    private static final String RETRY_EVERY_METHOD = "jdk.httpclient.enableAllMethodRetry";
    private static final String NO_RETRY_ON_CONNECT = "jdk.httpclient.disableRetryConnect";

    private DesktopMain() {
    }

    public static void main(String[] args) throws Exception {
        Optional<Integer> relaunched = DistributionDirectory.relaunchedInside(DesktopMain.class, args);
        if (relaunched.isPresent()) {
            System.exit(relaunched.get());
        }
        resendEveryMethodOnAClosedConnection();
        countARefusedConnectionAsTheLoadsOwnError();
        DesktopFactory factory = new DesktopFactory(DesktopSettings.read(DesktopHome.current(), System.getenv()));
        List<String> arguments = List.of(args);
        URI page = URI.create("http://127.0.0.1:" + factory.settings().desktopPort() + "/");
        if (!arguments.isEmpty() && !arguments.equals(List.of(NO_BROWSER))) {
            JobService jobs = alreadyRunning(page) ? new AdminJobService(page) : new LocalJobService(factory.jobRunner(), factory.jobStore());
            System.exit(new CommandLine(factory.catalog(), jobs, System.out, COMMAND_LINE_POLL).run(arguments));
        }
        boolean browse = !arguments.contains(NO_BROWSER);
        if (alreadyRunning(page)) {
            open(factory, page, browse);
            return;
        }
        start(factory);
        System.out.println("Query Tarantino is at " + page);
        open(factory, page, browse);
        new CountDownLatch(1).await();
    }

    /**
     * The {@code checks} this JVM runs in process need what their own {@code main} sets: the JDK resends a request of any
     * method once when it met a pooled connection the gateway's reload closed (SPEC §12.3). The JDK reads it at the JVM's
     * first request, so it is set before any.
     */
    private static void resendEveryMethodOnAClosedConnection() {
        System.setProperty(RETRY_EVERY_METHOD, Boolean.TRUE.toString());
    }

    /**
     * The {@code bench fault-load} this JVM runs in process needs what its own entry sets: a refused connection is an
     * error of the open-loop load, not retried by the JDK (SPEC §8.4). The JDK reads it once, so it is set before any
     * request; the peer and admin clients poll again on their own.
     */
    private static void countARefusedConnectionAsTheLoadsOwnError() {
        System.setProperty(NO_RETRY_ON_CONNECT, Boolean.TRUE.toString());
    }

    static Javalin start(DesktopFactory factory) {
        JobRunner jobs = factory.jobRunner();
        jobs.closeInterruptedJobs();
        PeerServer.start(factory.settings().peerPort(), List.of(new PeerApi(factory.registry(), factory.clock())::register,
                new PeerJobsApi(factory.enrollment(), factory.nodeOperations(), jobs, factory.jobStore())::register,
                new PeerBenchmarksApi(factory.enrollment(), factory.catalog(), jobs, factory.jobStore(), new RunFiles(factory.distribution()))::register));
        startDiscovery(factory);
        new SeatKeeper(factory.enrollment(), jobs, factory.roles()).start();
        return WebServer.start(factory.settings().desktopPort(), List.of(
                new AdminApi(factory.catalog(), jobs, factory.jobStore())::register,
                new PrerequisitesApi(factory.prerequisites(), factory.peerPort())::register,
                new GroupApi(factory.enrollment(), factory.directory(), jobs, factory.jobStore())::register,
                new RolesApi(factory.roles())::register,
                new LibraryApi(factory.booksCatalog(), factory.reader())::register,
                new BenchmarksApi(factory.enrollment(), factory.directory(), factory.settings().peerPort())::register));
    }

    private static void startDiscovery(DesktopFactory factory) {
        try {
            factory.discovery().start();
        } catch (UncheckedIOException discoveryOff) {
            System.out.println(discoveryOff.getMessage() + ": other computers join this one's group with its code");
        }
    }

    private static void open(DesktopFactory factory, URI page, boolean browse) {
        if (browse && !new BrowserOpener(factory.processes()).open(page)) {
            System.out.println("Open " + page + " in a browser");
        }
    }

    private static boolean alreadyRunning(URI page) {
        try (HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build()) {
            HttpRequest request = HttpRequest.newBuilder(page.resolve("/api/health")).timeout(Duration.ofSeconds(2)).GET().build();
            return client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode() == OK;
        } catch (IOException noService) {
            return false;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
