package org.ulpgc.tarantino.frontend.adapters.cli;

import org.ulpgc.tarantino.devops.core.commands.OperationCatalog;
import org.ulpgc.tarantino.devops.core.model.Job;
import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.Operation;
import org.ulpgc.tarantino.frontend.ports.JobService;

import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * {@code query-tarantino <area> <operation> <argument>…}: starts the operation as a job and prints its log as it grows,
 * ending with the job's exit code (SPEC §14.2).
 */
public final class CommandLine {

    public static final int WRONG_USAGE = 2;
    private static final int NAME_PARTS = 2;

    private final OperationCatalog catalog;
    private final JobService jobs;
    private final PrintStream out;
    private final Duration poll;

    public CommandLine(OperationCatalog catalog, JobService jobs, PrintStream out, Duration poll) {
        this.catalog = catalog;
        this.jobs = jobs;
        this.out = out;
        this.poll = poll;
    }

    public int run(List<String> arguments) throws InterruptedException {
        Optional<Operation> operation = arguments.size() < NAME_PARTS ? Optional.empty() : find(arguments.get(0), arguments.get(1));
        if (operation.isEmpty()) {
            out.println("Usage: query-tarantino <area> <operation> <argument>...");
            catalog.all().forEach(known -> out.println("  " + known.usage()));
            return WRONG_USAGE;
        }
        Job started = jobs.start(operation.get().name(), arguments.subList(NAME_PARTS, arguments.size()));
        return follow(started.jobId());
    }

    private int follow(String jobId) throws InterruptedException {
        long printed = 0;
        while (true) {
            Job job = jobs.job(jobId);
            String log = jobs.log(jobId, printed);
            out.print(log);
            out.flush();
            printed += log.getBytes(StandardCharsets.UTF_8).length;
            if (!job.running()) {
                out.print(jobs.log(jobId, printed));
                job.runIds().forEach(runId -> out.println("Run " + runId));
                return job.exitCode();
            }
            Thread.sleep(poll);
        }
    }

    private Optional<Operation> find(String area, String operation) {
        try {
            return catalog.find(new OperationName(area, operation));
        } catch (IllegalArgumentException invalid) {
            return Optional.empty();
        }
    }
}
