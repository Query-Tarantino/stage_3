package org.ulpgc.tarantino.desktop;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;

public final class BenchmarkJobs {
    public record Job(UUID id,UUID group,String label,Campaign.Selection selection,String status,Instant started,
                      String message,List<String> runs) {}
    private final Path history;
    private final Path checkout;

    public BenchmarkJobs(Path home,Path checkout) throws IOException {
        this.history = home.resolve("jobs");
        this.checkout = checkout;
        Files.createDirectories(history);
        for (Job job : list()) if (job.status().equals("running"))
            save(update(job,"interrupted","Operator restarted. Inspect the saved run before retrying.",job.runs()));
    }

    public synchronized List<Job> list() throws IOException {
        try (var files = Files.list(history)) {
            var jobs = new ArrayList<Job>();
            for (Path file : files.filter(p -> p.toString().endsWith(".json")).toList()) jobs.add(StateFiles.read(file,Job.class));
            return jobs.stream().sorted(Comparator.comparing(Job::started).reversed()).toList();
        }
    }

    public synchronized Job start(GroupRegistry.Group group, UUID operator, Campaign.Selection selection, Path jar) throws IOException {
        if (group.seat("operator").filter(m -> m.id().equals(operator)).isEmpty()) throw new IllegalStateException("Start from this group's operator");
        if (selection.pack().equals("six")) throw new IllegalStateException("Six worker nodes and an operator required");
        if (list().stream().anyMatch(j -> j.group().equals(group.id()) && j.status().equals("running"))) throw new IllegalStateException("Group already running a pack");
        List<String> args = new ArrayList<>(selection.arguments());
        if (!Files.isRegularFile(checkout.resolve(args.getFirst()))) throw new IOException("Set TARANTINO_LAB_CHECKOUT to the prepared session checkout");
        if (!selection.pack().equals("local-comparison")) Campaign.verifyTarget(checkout,group);
        if (selection.courseClient()) {
            if (jar == null || !Files.isRegularFile(jar) || !Mirror.digest(jar).equals(Campaign.COURSE_HASH)) throw new IOException("The approved course JAR is required");
            args.addAll(List.of("--course-client",jar.toAbsolutePath().toString()));
        }
        var job = new Job(UUID.randomUUID(),group.id(),group.label(),selection,"running",Instant.now(),"Starting",List.of());
        save(job);
        Thread.ofVirtual().start(() -> execute(job,args));
        return job;
    }

    private void execute(Job initial,List<String> args) {
        Job current = initial;
        var runs = new LinkedHashSet<String>();
        try {
            var command = new ArrayList<String>();
            command.add(checkout.resolve(args.getFirst()).toString());
            command.addAll(args.subList(1,args.size()));
            var process = new ProcessBuilder(command).directory(checkout.toFile()).redirectErrorStream(true).start();
            process.getOutputStream().close();
            try (var reader = process.inputReader(StandardCharsets.UTF_8); var log = Files.newBufferedWriter(history.resolve(initial.id()+".log"))) {
                String line;
                var runId = java.util.regex.Pattern.compile("\\b[0-9]{8}-[0-9]{6}-[a-zA-Z0-9-]+-[0-9a-f]{7,40}\\b");
                long last = 0;
                while ((line = reader.readLine()) != null) {
                    log.write(line); log.newLine();
                    runId.matcher(line).results().forEach(m -> runs.add(m.group()));
                    if (System.nanoTime()-last > 1_000_000_000L) {
                        log.flush();
                        current = update(initial,"running",line,List.copyOf(runs));
                        save(current);
                        last = System.nanoTime();
                    }
                }
            } finally {
                if (Thread.currentThread().isInterrupted()) process.destroy();
            }
            int exit = process.waitFor();
            save(update(current,exit == 0 ? "finished" : "failed","Exit " + exit,List.copyOf(runs)));
        } catch (Exception e) {
            try { save(update(current,"failed",Objects.toString(e.getMessage(),"Error"),List.copyOf(runs))); }
            catch (IOException failure) { System.err.println(failure.getMessage()); }
        }
    }

    public synchronized String tail(UUID id) throws IOException {
        Path file = history.resolve(id+".log");
        if (!Files.isRegularFile(file)) return "";
        try (var reader = new RandomAccessFile(file.toFile(),"r")) {
            reader.seek(Math.max(0,reader.length()-32768));
            byte[] data = new byte[(int)(reader.length()-reader.getFilePointer())];
            reader.readFully(data);
            return new String(data,StandardCharsets.UTF_8);
        }
    }

    private static Job update(Job job,String status,String message,List<String> runs) {
        return new Job(job.id(),job.group(),job.label(),job.selection(),status,job.started(),message,runs);
    }

    private synchronized void save(Job job) throws IOException { StateFiles.save(history.resolve(job.id()+".json"),job); }
}
