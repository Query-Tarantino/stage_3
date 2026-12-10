package org.ulpgc.tarantino.devops.core.adapters;

import org.ulpgc.tarantino.devops.core.model.Job;
import org.ulpgc.tarantino.devops.core.ports.JobStore;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/** The jobs in {@code TARANTINO_HOME/jobs/<job_id>/}: {@code job.json} and {@code log.txt} (SPEC §14.2). */
public final class FileJobStore implements JobStore {

    private static final String JOB = "job.json";
    private static final String LOG = "log.txt";
    private static final String READ_ONLY = "r";
    private static final String JOB_ID = "[0-9a-f-]{36}";

    private final Path jobs;

    public FileJobStore(Path home) {
        this.jobs = home.resolve("jobs");
    }

    @Override
    public void save(Job job) {
        AtomicFiles.writeJson(jobs.resolve(job.jobId()).resolve(JOB), job);
    }

    @Override
    public Optional<Job> find(String jobId) {
        return AtomicFiles.readJson(jobs.resolve(safe(jobId)).resolve(JOB), Job.class);
    }

    @Override
    public List<Job> all() {
        if (!Files.isDirectory(jobs)) {
            return List.of();
        }
        try (Stream<Path> directories = Files.list(jobs)) {
            return directories.map(directory -> AtomicFiles.readJson(directory.resolve(JOB), Job.class))
                    .flatMap(Optional::stream)
                    .sorted(Comparator.comparing(Job::startedAt).reversed())
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public synchronized void append(String jobId, String line) {
        Path log = jobs.resolve(jobId).resolve(LOG);
        try {
            Files.createDirectories(log.getParent());
            Files.writeString(log, line + System.lineSeparator(), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public String log(String jobId, long from) {
        Path log = jobs.resolve(safe(jobId)).resolve(LOG);
        if (!Files.exists(log)) {
            return "";
        }
        try (RandomAccessFile file = new RandomAccessFile(log.toFile(), READ_ONLY)) {
            long start = Math.min(Math.max(from, 0), file.length());
            byte[] bytes = new byte[Math.toIntExact(file.length() - start)];
            file.seek(start);
            file.readFully(bytes);
            return new String(bytes, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String safe(String jobId) {
        if (jobId == null || !jobId.matches(JOB_ID)) {
            throw new IllegalArgumentException("A job id is a UUID: " + jobId);
        }
        return jobId;
    }
}
