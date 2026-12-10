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
    private final Path bundle;

    public BenchmarkJobs(Path home,Path checkout,Path bundle) throws IOException {
        this.history = home.resolve("jobs");
        this.checkout = checkout;
        this.bundle = bundle.toAbsolutePath().normalize();
        Files.createDirectories(history);
    }

    public synchronized List<Job> list() throws IOException {
        try (var files = Files.list(history)) {
            var jobs = new ArrayList<Job>();
            for (Path file : files.filter(p -> p.toString().endsWith(".json")).toList()) {
                Job job = StateFiles.read(file,Job.class);
                if (job.status().equals("running") && !alive(job) && job.started().plusSeconds(20).isBefore(Instant.now())) {
                    job = update(job,"interrupted","Operator process stopped. The run files are retained.",job.runs());
                    save(job);
                }
                jobs.add(job);
            }
            return jobs.stream().sorted(Comparator.comparing(Job::started).reversed()).toList();
        }
    }

    public synchronized Job start(GroupRegistry.Group group, UUID operator, Campaign.Selection selection, Path jar) throws IOException {
        if (group.seat("operator").filter(m -> m.id().equals(operator)).isEmpty()) throw new IllegalStateException("Start from this group's operator");
        if (selection.pack().equals("six")) throw new IllegalStateException("Six worker nodes and an operator required");
        if (list().stream().anyMatch(j -> j.group().equals(group.id()) && j.status().equals("running"))) throw new IllegalStateException("Group already running a pack");
        boolean local=selection.pack().equals("local-comparison");
        List<String> args = new ArrayList<>();
        Path runner;
        try { runner=Path.of(BenchmarkJobs.class.getProtectionDomain().getCodeSource().getLocation().toURI()); }
        catch (java.net.URISyntaxException e) { throw new IOException("Cannot locate desktop runtime",e); }
        if (local) {
            if (!Files.isRegularFile(bundle.resolve("image-tag.txt"))) throw new IOException("Open the desktop package to run local-comparison");
            args.addAll(List.of(Commands.javaExecutable(),"-cp",runner.toString(),LocalComparison.class.getName(),
                bundle.toString(),history.getParent().toString(),group.id().toString()));
        } else {
            var campaign=selection.arguments();
            if (!Files.isRegularFile(checkout.resolve(campaign.getFirst()))) throw new IOException("Set TARANTINO_LAB_CHECKOUT to the prepared session checkout");
            Campaign.verifyTarget(checkout,group);
            args.add(checkout.resolve(campaign.getFirst()).toAbsolutePath().toString());
            args.addAll(campaign.subList(1,campaign.size()));
        }
        if (selection.courseClient()) {
            if (jar == null || !Files.isRegularFile(jar) || !Mirror.digest(jar).equals(Campaign.COURSE_HASH)) throw new IOException("The approved course JAR is required");
            args.addAll(List.of("--course-client",jar.toAbsolutePath().toString()));
        }
        var job = new Job(UUID.randomUUID(),group.id(),group.label(),selection,"running",Instant.now(),"Starting",List.of());
        save(job);
        Path work=local ? history : checkout;
        Path plan=history.resolve(job.id()+".plan");
        StateFiles.save(plan,new Launch(work.toString(),args));
        try {
            var monitor=Commands.builder(history,List.of(Commands.javaExecutable(),"-cp",runner.toString(),
                BenchmarkJobs.class.getName(),history.toString(),job.id().toString())).redirectErrorStream(true)
                .redirectOutput(history.resolve(job.id()+".supervisor.log").toFile()).start();
            monitor.getOutputStream().close();
            StateFiles.save(history.resolve(job.id()+".pid"),new Owner(monitor.pid(),monitor.info().startInstant().orElseThrow()));
        } catch (Exception e) {
            save(update(job,"failed",Objects.toString(e.getMessage(),"Launch failed"),List.of()));
            throw new IOException(e);
        }
        return job;
    }

    public record Launch(String directory,List<String> arguments) {}
    public record Owner(long pid,Instant start) {}

    private boolean alive(Job job) throws IOException {
        Path file=history.resolve(job.id()+".pid");
        if (!Files.isRegularFile(file)) return false;
        Owner owner=StateFiles.read(file,Owner.class);
        return ProcessHandle.of(owner.pid()).filter(ProcessHandle::isAlive)
            .flatMap(p->p.info().startInstant()).filter(owner.start()::equals).isPresent();
    }

    public static void main(String[] args) throws IOException {
        Path history=Path.of(args[0]);
        UUID id=UUID.fromString(args[1]);
        var jobs=new BenchmarkJobs(history.getParent(),history,history);
        jobs.execute(StateFiles.read(history.resolve(id+".json"),Job.class),StateFiles.read(history.resolve(id+".plan"),Launch.class));
    }

    private void execute(Job initial,Launch launch) {
        Job current = initial;
        var runs = new LinkedHashSet<String>();
        try {
            var process = Commands.builder(Path.of(launch.directory()),launch.arguments()).redirectErrorStream(true).start();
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
