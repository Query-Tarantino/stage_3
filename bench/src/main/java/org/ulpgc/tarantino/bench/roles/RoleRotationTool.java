package org.ulpgc.tarantino.bench.roles;

import org.ulpgc.tarantino.common.config.ToolEnvironment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.bench.load.SearchLoadGenerator;
import org.ulpgc.tarantino.bench.recovery.HttpStack;
import org.ulpgc.tarantino.bench.recovery.Pause;
import org.ulpgc.tarantino.bench.recovery.WaitCommand;
import org.ulpgc.tarantino.common.model.BookStatus;
import org.ulpgc.tarantino.common.roles.RoleNames;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * {@code bench role-rotation clear} gives every alive worker an empty list of roles, and
 * {@code bench role-rotation <round>} runs round 0 to 3 of SPEC §13.4: it assigns the roles of the round, waits until
 * every worker reports them in {@code roles_active}, ingests the round's 100 books, waits until they are
 * {@code PUBLISHED} and until the gateway answers an untraced search from the round's {@code query} worker on the
 * published index version, and then sends the 100 traced searches, so each one counts for that worker. Each wait gives up after
 * {@code TARANTINO_PHASE_TIMEOUT_SECONDS}.
 */
public final class RoleRotationTool {

    static final int DONE = 0;
    static final int FAILED = 1;
    static final int WRONG_USAGE = 2;
    static final String CLEAR = "clear";

    private static final Logger LOGGER = LoggerFactory.getLogger(RoleRotationTool.class);
    private static final String PHASE_TIMEOUT_SECONDS = "TARANTINO_PHASE_TIMEOUT_SECONDS";
    private static final String DEFAULT_PHASE_TIMEOUT_SECONDS = "1800";
    private static final String WORKLOAD = "TARANTINO_WORKLOAD";
    private static final String DEFAULT_WORKLOAD = "workload";
    private static final String TRANCHE1 = "tranche1_ids.txt";
    private static final String QUERIES = "queries.txt";
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration POLL = Duration.ofSeconds(1);
    private static final int OK = 200;

    private RoleRotationTool() {
    }

    public static int run(List<String> args) {
        return run(args, ToolEnvironment.current(), Clock.systemUTC(), Pause.ofThread());
    }

    static int run(List<String> args, Map<String, String> environment, Clock clock, Pause pause) {
        if (args.size() != 1 || !(args.getFirst().equals(CLEAR) || args.getFirst().matches("[0-" + (RoleRotation.ROUNDS - 1) + "]"))) {
            LOGGER.error("Usage: bench role-rotation <clear|0..{}>", RoleRotation.ROUNDS - 1);
            return WRONG_USAGE;
        }
        HttpStack stack = HttpStack.of(environment);
        Duration phaseTimeout = Duration.ofSeconds(Long.parseLong(environment.getOrDefault(PHASE_TIMEOUT_SECONDS, DEFAULT_PHASE_TIMEOUT_SECONDS)));
        try (HttpClient client = HttpClient.newBuilder().connectTimeout(REQUEST_TIMEOUT).build()) {
            ClusterRoles roles = new ClusterRoles(URI.create(HttpStack.operationalUrl(environment)), URI.create(HttpStack.publicUrl(environment)),
                    client, REQUEST_TIMEOUT);
            Rotation rotation = new Rotation(roles, stack, Path.of(environment.getOrDefault(WORKLOAD, DEFAULT_WORKLOAD)), clock, pause, phaseTimeout);
            return args.getFirst().equals(CLEAR) ? rotation.clear() : rotation.round(Integer.parseInt(args.getFirst()));
        } catch (RuntimeException e) {
            LOGGER.error("role-rotation {} failed: {}", args.getFirst(), e.getMessage());
            return FAILED;
        }
    }

    private record Rotation(ClusterRoles roles, HttpStack stack, Path workload, Clock clock, Pause pause, Duration phaseTimeout) {

        int clear() {
            Map<String, List<String>> assignment = roles.aliveWorkers().stream()
                    .collect(Collectors.toMap(ClusterRoles.ListedWorker::workerId, worker -> List.of()));
            return assignAndWait(assignment) ? DONE : FAILED;
        }

        int round(int round) {
            Map<String, List<String>> assignment = roles.aliveWorkers().stream()
                    .collect(Collectors.toMap(ClusterRoles.ListedWorker::workerId, worker -> RoleRotation.rolesOf(worker.node(), round)));
            if (assignment.size() != RoleRotation.ROUNDS) {
                LOGGER.error("Round {} needs one alive worker on each of n1 to n4, and control lists {}", round, assignment.keySet());
                return FAILED;
            }
            if (!assignAndWait(assignment)) {
                return FAILED;
            }
            List<Integer> books = RoleRotation.booksOf(ids(workload.resolve(TRANCHE1)), round);
            books.forEach(roles::ingest);
            LOGGER.info("Round {}: ingested books {} to {}", round, books.getFirst(), books.getLast());
            if (!new WaitCommand(stack, clock, pause).awaitAtLeast(BookStatus.PUBLISHED.name(), RoleRotation.publishedAfter(round), phaseTimeout)) {
                LOGGER.error("Round {}: its books were not {} within {} s", round, BookStatus.PUBLISHED, phaseTimeout.toSeconds());
                return FAILED;
            }
            return servedByTheSearcher(round, assignment) && searched(round) ? DONE : FAILED;
        }

        /**
         * Waits until the gateway routes to the round's {@code query} worker and that worker serves the published batches:
         * a search sent earlier goes to the previous round's instance or reads an index without them, and leaves no
         * evidence for the worker the round assigned it to.
         */
        private boolean servedByTheSearcher(int round, Map<String, List<String>> assignment) {
            String searcher = assignment.entrySet().stream().filter(worker -> worker.getValue().contains(RoleNames.QUERY))
                    .map(Map.Entry::getKey).findFirst().orElseThrow();
            String published = roles.publishedIndexVersion();
            String probe = queries(workload.resolve(QUERIES)).getFirst();
            boolean served = awaitUntil(() -> roles.servedBy(probe, searcher, published));
            if (!served) {
                LOGGER.error("Round {}: the gateway did not answer from {} on index {} within {} s", round, searcher, published,
                        phaseTimeout.toSeconds());
            }
            return served;
        }

        private boolean assignAndWait(Map<String, List<String>> assignment) {
            assignment.forEach(roles::assign);
            LOGGER.info("Assigned {}", assignment);
            boolean active = awaitUntil(() -> roles.aliveWorkers().stream()
                    .allMatch(worker -> new HashSet<>(worker.rolesActive()).equals(new HashSet<>(assignment.getOrDefault(worker.workerId(), List.of())))));
            if (!active) {
                LOGGER.error("Not every worker reported {} in roles_active within {} s", assignment, phaseTimeout.toSeconds());
            }
            return active;
        }

        private boolean searched(int round) {
            List<String> queries = queries(workload.resolve(QUERIES));
            long answered = IntStream.range(0, RoleRotation.SEARCHES_PER_ROUND)
                    .map(search -> roles.search(queries.get(search % queries.size())))
                    .filter(status -> status == OK)
                    .count();
            LOGGER.info("Round {}: {} of {} traced searches answered 200", round, answered, RoleRotation.SEARCHES_PER_ROUND);
            return answered == RoleRotation.SEARCHES_PER_ROUND;
        }

        private boolean awaitUntil(BooleanSupplier condition) {
            Instant deadline = clock.instant().plus(phaseTimeout);
            while (clock.instant().isBefore(deadline)) {
                if (holds(condition)) {
                    return true;
                }
                pause.sleep(POLL);
            }
            return false;
        }

        private static boolean holds(BooleanSupplier condition) {
            try {
                return condition.getAsBoolean();
            } catch (RuntimeException e) {
                return false;
            }
        }
    }

    private static List<Integer> ids(Path file) {
        try {
            return Files.readAllLines(file).stream().map(String::strip).filter(line -> !line.isEmpty()).map(Integer::valueOf).toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static List<String> queries(Path file) {
        try {
            return SearchLoadGenerator.loadQueries(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
