package org.ulpgc.tarantino.devops.builds.commands;

import org.ulpgc.tarantino.devops.builds.model.GutenbergText;
import org.ulpgc.tarantino.devops.builds.ports.BookSource;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * {@code builds.fill-cache}: the first downloadable books of a candidate list in {@code benchmarks/cache/<id>.txt},
 * and the same books in {@code benchmarks/mirror/<id>/pg<id>.txt}, the layout of the corpus image (SPEC §9, §14.8).
 * A book without both Gutenberg markers, or that the collection lacks, goes to {@code cache/skipped.txt} and is never
 * asked for again; one that fails now is left for the next run, and the run ends with an error.
 */
public final class FillCache {

    private static final String TEXT = ".txt";
    private static final String SKIPPED = "skipped.txt";

    private final BookSource source;
    private final Path cache;
    private final Path mirror;

    public FillCache(BookSource source, Path benchmarks) {
        this.source = source;
        this.cache = benchmarks.resolve("cache");
        this.mirror = benchmarks.resolve("mirror");
    }

    private enum Outcome { STORED, SKIPPED, FAILED }

    /** Fills the cache up to {@code books} books, or every candidate when empty; 0 when the corpus is ready. */
    public int fill(Path candidates, Optional<Integer> books, int parallel, Consumer<String> lines) throws IOException, InterruptedException {
        Files.createDirectories(cache);
        Files.createDirectories(mirror);
        List<Integer> ids = Files.readAllLines(candidates).stream().map(String::strip).filter(line -> line.matches("[0-9]+")).map(Integer::parseInt).toList();
        int target = books.orElse(ids.size());
        Set<Integer> failed = new HashSet<>();
        try (ExecutorService downloads = Executors.newFixedThreadPool(parallel)) {
            while (cached().size() < target) {
                List<Integer> batch = pending(ids, failed, target - cached().size());
                if (batch.isEmpty()) {
                    lines.accept(failed.isEmpty() ? candidates.getFileName() + " has fewer than " + target + " downloadable books"
                            : failed.size() + " books could not be read now; run again to ask for them again");
                    return 1;
                }
                List<Outcome> outcomes = download(batch, downloads, lines);
                for (int index = 0; index < batch.size(); index++) {
                    if (outcomes.get(index) == Outcome.FAILED) {
                        failed.add(batch.get(index));
                    }
                }
                lines.accept("Cached " + cached().size() + "/" + target + " books (" + skipped().size() + " skipped)");
            }
        }
        mirrorTheCache();
        lines.accept("Corpus ready: " + cached().size() + " books in " + cache + " and in " + mirror + " (" + skipped().size() + " skipped)");
        return 0;
    }

    private List<Outcome> download(List<Integer> batch, ExecutorService downloads, Consumer<String> lines) throws IOException, InterruptedException {
        List<Future<Outcome>> started = batch.stream().map(bookId -> downloads.submit(() -> fetch(bookId, lines))).toList();
        List<Outcome> outcomes = new ArrayList<>();
        List<String> skippedNow = new ArrayList<>();
        for (int index = 0; index < started.size(); index++) {
            Outcome outcome = outcomeOf(started.get(index));
            outcomes.add(outcome);
            if (outcome == Outcome.SKIPPED) {
                skippedNow.add(batch.get(index) + System.lineSeparator());
            }
        }
        Files.writeString(cache.resolve(SKIPPED), String.join("", skippedNow), StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        return outcomes;
    }

    private Outcome fetch(int bookId, Consumer<String> lines) throws IOException, InterruptedException {
        Optional<byte[]> text;
        try {
            text = source.text(bookId);
        } catch (IOException failed) {
            lines.accept("Book " + bookId + " failed: " + failed.getMessage() + "; it will be retried on the next run");
            return Outcome.FAILED;
        }
        if (text.isEmpty() || !GutenbergText.complete(text.get())) {
            return Outcome.SKIPPED;
        }
        Path written = cache.resolve(bookId + "." + UUID.randomUUID() + ".tmp");
        Files.write(written, text.get());
        Files.move(written, cache.resolve(bookId + TEXT), StandardCopyOption.ATOMIC_MOVE);
        return Outcome.STORED;
    }

    private static Outcome outcomeOf(Future<Outcome> download) throws IOException, InterruptedException {
        try {
            return download.get();
        } catch (ExecutionException failed) {
            throw failed.getCause() instanceof IOException io ? io : new IOException(failed.getCause());
        }
    }

    private List<Integer> pending(List<Integer> ids, Set<Integer> failed, int needed) throws IOException {
        Set<Integer> known = new HashSet<>(cached());
        known.addAll(skipped());
        known.addAll(failed);
        return ids.stream().filter(bookId -> !known.contains(bookId)).limit(needed).toList();
    }

    private Set<Integer> cached() throws IOException {
        try (Stream<Path> files = Files.list(cache)) {
            return files.map(file -> file.getFileName().toString()).filter(name -> name.matches("[0-9]+\\.txt"))
                    .map(name -> Integer.parseInt(name.substring(0, name.length() - TEXT.length()))).collect(Collectors.toSet());
        }
    }

    private Set<Integer> skipped() throws IOException {
        Path list = cache.resolve(SKIPPED);
        if (!Files.exists(list)) {
            return Set.of();
        }
        return Files.readAllLines(list).stream().map(String::strip).filter(line -> !line.isEmpty()).map(Integer::parseInt).collect(Collectors.toSet());
    }

    private void mirrorTheCache() throws IOException {
        Set<Integer> books = cached();
        for (int bookId : books) {
            Path copy = Files.createDirectories(mirror.resolve(String.valueOf(bookId))).resolve("pg" + bookId + TEXT);
            Files.deleteIfExists(copy);
            linkOrCopy(cache.resolve(bookId + TEXT), copy);
        }
        try (Stream<Path> entries = Files.list(mirror)) {
            for (Path entry : entries.filter(path -> !books.contains(bookIdOf(path))).toList()) {
                deleteTree(entry);
            }
        }
    }

    private static int bookIdOf(Path entry) {
        String name = entry.getFileName().toString();
        return name.matches("[0-9]+") ? Integer.parseInt(name) : -1;
    }

    private static void linkOrCopy(Path book, Path copy) throws IOException {
        try {
            Files.createLink(copy, book);
        } catch (UnsupportedOperationException | FileAlreadyExistsException | SecurityException unlinkable) {
            Files.copy(book, copy, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void deleteTree(Path entry) throws IOException {
        try (Stream<Path> walked = Files.walk(entry)) {
            for (Path path : walked.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
        }
    }
}
