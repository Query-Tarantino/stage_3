package org.ulpgc.tarantino.devops.builds;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Java implementation of the benchmark corpus cache used by the desktop service and CI (SPEC §14.2). */
public final class CacheFill {

    public static final String DEFAULT_MIRROR_URL_TEMPLATE = "https://mirror.cs.odu.edu/gutenberg-epub/%d/pg%d.txt";
    public static final String DEFAULT_PINNED_CORPUS_URL_TEMPLATE =
            "https://github.com/Query-Tarantino/stage_3/releases/download/%s/%s.txt";
    private static final Pattern START = Pattern.compile("\\*\\*\\* ?START OF (THE|THIS) PROJECT GUTENBERG EBOOK", Pattern.CASE_INSENSITIVE);
    private static final Pattern END = Pattern.compile("\\*\\*\\* ?END OF (THE|THIS) PROJECT GUTENBERG EBOOK", Pattern.CASE_INSENSITIVE);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(60);

    private CacheFill() { }

    public static void main(String[] args) throws Exception {
        if (args.length != 0) {
            System.err.println("Usage: CacheFill (configured by TARANTINO_WORKLOAD, TARANTINO_BENCHMARKS, TARANTINO_CACHE_BOOKS and TARANTINO_CACHE_PARALLEL)");
            System.exit(2);
        }
        var env = System.getenv();
        Path workload = Path.of(env.getOrDefault("TARANTINO_WORKLOAD", "workload"));
        Path benchmarks = Path.of(env.getOrDefault("TARANTINO_BENCHMARKS", "benchmarks"));
        Path candidates = Path.of(env.getOrDefault("TARANTINO_CACHE_CANDIDATES", workload.resolve("book_ids.txt").toString()));
        Path checksums = workload.resolve("corpus.sha256");
        int books = integer(env, "TARANTINO_CACHE_BOOKS", 2800);
        int parallel = integer(env, "TARANTINO_CACHE_PARALLEL", 16);
        try {
            fill(candidates, benchmarks, books, parallel, env.getOrDefault("TARANTINO_CACHE_SOURCE", "rsync"),
                    env.getOrDefault("TARANTINO_CACHE_URL_TEMPLATE", DEFAULT_MIRROR_URL_TEMPLATE),
                    Files.isRegularFile(checksums) ? checksums : null,
                    env.getOrDefault("TARANTINO_CORPUS_PINNED_URL_TEMPLATE", DEFAULT_PINNED_CORPUS_URL_TEMPLATE), System.out::println);
        } catch (Exception failure) {
            System.err.println(failure.getMessage());
            System.exit(1);
        }
    }

    public static void fill(Path candidates, Path benchmarks, int targetBooks, int parallel, String source, Consumer<String> output)
            throws IOException, InterruptedException {
        fill(candidates, benchmarks, targetBooks, parallel, source, DEFAULT_MIRROR_URL_TEMPLATE, output);
    }

    public static void fill(Path candidates, Path benchmarks, int targetBooks, int parallel, String source,
                            String mirrorUrlTemplate, Consumer<String> output) throws IOException, InterruptedException {
        fill(candidates, benchmarks, targetBooks, parallel, source, mirrorUrlTemplate, null, output);
    }

    public static void fill(Path candidates, Path benchmarks, int targetBooks, int parallel, String source,
                            String mirrorUrlTemplate, Path checksumsFile, Consumer<String> output) throws IOException, InterruptedException {
        fill(candidates, benchmarks, targetBooks, parallel, source, mirrorUrlTemplate, checksumsFile, null, output);
    }

    public static void fill(Path candidates, Path benchmarks, int targetBooks, int parallel, String source,
                            String mirrorUrlTemplate, Path checksumsFile, String pinnedUrlTemplate, Consumer<String> output)
            throws IOException, InterruptedException {
        if (targetBooks < 1 || parallel < 1) throw new IllegalArgumentException("Book count and parallel downloads must be positive");
        if (!"http".equalsIgnoreCase(source) && !"rsync".equalsIgnoreCase(source)) {
            throw new IllegalArgumentException("Unknown TARANTINO_CACHE_SOURCE: " + source + " (expected rsync or http)");
        }
        if ("rsync".equalsIgnoreCase(source)) output.accept("The Java desktop service uses the HTTPS mirror; no host rsync executable is needed");
        Path cache = benchmarks.resolve("cache");
        Path mirror = benchmarks.resolve("mirror");
        Path skipped = cache.resolve("skipped.txt");
        Files.createDirectories(cache);
        Files.createDirectories(mirror);
        if (!Files.exists(skipped)) Files.createFile(skipped);
        List<String> all = Files.readAllLines(candidates).stream().map(String::strip).filter(line -> line.matches("[0-9]+"))
                .distinct().toList();
        int cachedAtStart = cached(cache).size();
        if (cachedAtStart < targetBooks && all.size() < targetBooks) {
            throw new IllegalStateException(candidates + " has fewer than " + targetBooks + " candidate books");
        }
        Set<String> known = new HashSet<>(readSkipped(skipped));
        known.addAll(cached(cache));

        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).followRedirects(HttpClient.Redirect.NORMAL).build();
        try (ExecutorService pool = Executors.newFixedThreadPool(parallel)) {
            while (cached(cache).size() < targetBooks) {
                int needed = targetBooks - cached(cache).size();
                List<String> batch = all.stream().filter(id -> !known.contains(id)).limit(Math.max(needed, Math.min(needed * 2, parallel * 4))).toList();
                if (batch.isEmpty()) throw new IllegalStateException(candidates + " has fewer than " + targetBooks + " downloadable books");
                List<Future<Download>> futures = new ArrayList<>();
                for (String id : batch) futures.add(pool.submit(() -> download(client, id, cache, mirrorUrlTemplate)));
                int before = known.size();
                int remaining = needed;
                for (Future<Download> future : futures) {
                    Download result;
                    try {
                        result = future.get();
                    } catch (java.util.concurrent.ExecutionException failure) {
                        throw new IOException("A book download failed", failure.getCause());
                    }
                    if (result.skipped()) {
                        Files.writeString(skipped, result.id() + System.lineSeparator(), StandardOpenOption.APPEND);
                        known.add(result.id());
                    } else if (result.cached()) {
                        if (remaining > 0) {
                            known.add(result.id());
                            remaining--;
                        } else {
                            Files.deleteIfExists(cache.resolve(result.id() + ".txt"));
                        }
                    } else if (result.error() != null) {
                        output.accept(result.error());
                    }
                }
                if (known.size() == before) throw new IOException("No corpus cache progress; check the network and retry");
                output.accept("Cached " + cached(cache).size() + "/" + targetBooks + " books (" + readSkipped(skipped).size() + " skipped)");
            }
        }
        if (checksumsFile != null) verifyChecksums(cache, checksumsFile, pinnedUrlTemplate, client, output);
        mirrorCache(cache, mirror, output);
        output.accept("Corpus ready: " + cached(cache).size() + " books in " + cache + " and " + mirror + " (" + readSkipped(skipped).size() + " skipped)");
    }

    private static void verifyChecksums(Path cache, Path checksumsFile, String pinnedUrlTemplate, HttpClient client,
                                        Consumer<String> output) throws IOException, InterruptedException {
        Map<String, String> expected = new java.util.HashMap<>();
        List<String> lines = Files.readAllLines(checksumsFile);
        for (int index = 0; index < lines.size(); index++) {
            String line = lines.get(index).strip();
            if (line.isEmpty()) continue;
            String[] fields = line.split("\\s+");
            if (fields.length != 2 || !fields[0].matches("[0-9]+") || !fields[1].matches("[0-9a-fA-F]{64}")) {
                throw new IOException("Invalid corpus checksum at " + checksumsFile + ":" + (index + 1));
            }
            if (expected.putIfAbsent(fields[0], fields[1].toLowerCase(java.util.Locale.ROOT)) != null) {
                throw new IOException("Duplicate book " + fields[0] + " in corpus checksum " + checksumsFile);
            }
        }
        if (expected.isEmpty()) throw new IOException("No corpus checksums found in " + checksumsFile);
        List<String> differences = new ArrayList<>();
        for (String id : cached(cache)) {
            String expectedHash = expected.get(id);
            if (expectedHash == null || !expectedHash.equals(sha256(cache.resolve(id + ".txt")))) differences.add(id);
        }
        if (!differences.isEmpty() && pinnedUrlTemplate != null) {
            String release = "corpus-" + sha256(checksumsFile).substring(0, 12);
            List<String> repaired = new ArrayList<>();
            for (String id : differences) {
                String expectedHash = expected.get(id);
                if (expectedHash != null) {
                    repairFromPinnedRelease(cache, id, expectedHash, release, pinnedUrlTemplate, client);
                    repaired.add(id);
                }
            }
            if (!repaired.isEmpty()) output.accept("Restored " + repaired.size() + " canonical books from GitHub release " + release);
            differences.removeIf(id -> expected.containsKey(id) && expected.get(id).equals(sha256Unchecked(cache.resolve(id + ".txt"))));
        }
        if (!differences.isEmpty()) {
            throw new IOException("Cached books differ from " + checksumsFile + ": " + differences.stream().sorted().limit(20).toList());
        }
    }

    private static void repairFromPinnedRelease(Path cache, String id, String expectedHash, String release,
                                                String urlTemplate, HttpClient client) throws IOException, InterruptedException {
        URI uri = URI.create(urlTemplate.formatted(release, id));
        HttpRequest request = HttpRequest.newBuilder(uri).timeout(REQUEST_TIMEOUT).GET().build();
        HttpResponse<byte[]> response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() != 200) {
            throw new IOException("Book " + id + " differs from the corpus checksum and its pinned release returned HTTP " + response.statusCode());
        }
        byte[] content = response.body();
        String text = new String(content, java.nio.charset.StandardCharsets.UTF_8);
        if (!expectedHash.equals(sha256(content)) || !START.matcher(text).find() || !END.matcher(text).find()) {
            throw new IOException("Book " + id + " from " + uri + " does not match its pinned corpus checksum");
        }
        Files.write(cache.resolve(id + ".txt"), content);
    }

    private static String sha256(Path file) throws IOException {
        try (var input = Files.newInputStream(file)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) >= 0) digest.update(buffer, 0, read);
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is required by the Java runtime", impossible);
        }
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is required by the Java runtime", impossible);
        }
    }

    private static String sha256Unchecked(Path file) {
        try {
            return sha256(file);
        } catch (IOException failure) {
            throw new java.io.UncheckedIOException(failure);
        }
    }

    private static Download download(HttpClient client, String id, Path cache, String mirrorUrlTemplate) throws IOException, InterruptedException {
        Path temporary = cache.resolve(id + ".txt.tmp");
        URI uri = URI.create(mirrorUrlTemplate.formatted(Long.parseLong(id), Long.parseLong(id)));
        for (int attempt = 0; attempt < 3; attempt++) {
            HttpRequest request = HttpRequest.newBuilder(uri).timeout(REQUEST_TIMEOUT).GET().build();
            HttpResponse<Path> response;
            try {
                response = client.send(request, HttpResponse.BodyHandlers.ofFile(temporary));
            } catch (IOException connectionFailure) {
                Files.deleteIfExists(temporary);
                if (attempt < 2) {
                    Thread.sleep(2000L);
                } else {
                    return new Download(id, false, false, "Book " + id + " failed after three HTTP attempts: " + connectionFailure.getMessage());
                }
                continue;
            }
            if (response.statusCode() == 404) {
                Files.deleteIfExists(temporary);
                return new Download(id, false, true, null);
            }
            if (response.statusCode() == 200) {
                String text = Files.readString(temporary);
                if (START.matcher(text).find() && END.matcher(text).find()) {
                    Files.move(temporary, cache.resolve(id + ".txt"), StandardCopyOption.REPLACE_EXISTING);
                    return new Download(id, true, false, null);
                }
                Files.deleteIfExists(temporary);
                return new Download(id, false, true, null);
            }
            Files.deleteIfExists(temporary);
            if (attempt < 2) Thread.sleep(2000L);
        }
        return new Download(id, false, false, "Book " + id + " failed after three HTTP attempts; it will be retried if another candidate makes progress");
    }

    private static void mirrorCache(Path cache, Path mirror, Consumer<String> output) throws IOException {
        Set<String> present = cached(cache);
        for (String id : present) {
            Path directory = mirror.resolve(id);
            Files.createDirectories(directory);
            Files.copy(cache.resolve(id + ".txt"), directory.resolve("pg" + id + ".txt"), StandardCopyOption.REPLACE_EXISTING);
        }
        try (Stream<Path> entries = Files.list(mirror)) {
            for (Path entry : entries.filter(Files::isDirectory).toList()) {
                if (!present.contains(entry.getFileName().toString())) {
                    try (Stream<Path> children = Files.walk(entry)) {
                        for (Path child : children.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(child);
                    }
                }
            }
        }
    }

    private static Set<String> cached(Path cache) throws IOException {
        try (Stream<Path> files = Files.list(cache)) {
            return files.map(path -> path.getFileName().toString()).filter(name -> name.matches("[0-9]+\\.txt"))
                    .map(name -> name.substring(0, name.length() - 4)).collect(java.util.stream.Collectors.toSet());
        }
    }

    private static List<String> readSkipped(Path skipped) throws IOException {
        return Files.readAllLines(skipped).stream().map(String::strip).filter(line -> line.matches("[0-9]+" )).distinct().toList();
    }

    private static int integer(java.util.Map<String, String> env, String name, int fallback) {
        String value = env.get(name);
        return value == null || value.isBlank() ? fallback : Integer.parseInt(value);
    }

    private record Download(String id, boolean cached, boolean skipped, String error) { }
}
