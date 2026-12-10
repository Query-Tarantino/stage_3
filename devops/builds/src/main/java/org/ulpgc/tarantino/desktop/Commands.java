package org.ulpgc.tarantino.desktop;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;

public final class Commands {
    private Commands() {}

    public static String javaExecutable() {
        return Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString();
    }

    public static ProcessBuilder builder(Path directory,List<String> args) {
        var command = new ArrayList<>(args);
        var builder = new ProcessBuilder().directory(directory.toFile());
        var environment = builder.environment();
        if (System.getProperty("os.name").startsWith("Mac")) {
            String path = environment.getOrDefault("PATH","") + ":/opt/homebrew/bin:/usr/local/bin:/Applications/Docker.app/Contents/Resources/bin";
            environment.put("PATH",path);
            if (command.getFirst().equals("docker")) {
                Arrays.stream(path.split(":")).map(p -> Path.of(p,"docker")).filter(Files::isExecutable)
                    .findFirst().ifPresent(bin -> command.set(0,bin.toString()));
            }
        }
        return builder.command(command);
    }

    public static String run(Path directory, Duration timeout, List<String> arguments) throws IOException, InterruptedException {
        Process process = builder(directory,arguments).redirectErrorStream(true).start();
        process.getOutputStream().close();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        Thread reader = Thread.ofVirtual().start(() -> {
            try (var stream = process.getInputStream()) {
                byte[] buffer = new byte[8192];
                int size;
                while ((size = stream.read(buffer)) != -1) {
                    if (output.size() + size > 65536) output.reset();
                    output.write(buffer, 0, size);
                }
            } catch (IOException ignored) {}
        });
        try {
            if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) throw new IOException("Timeout: " + arguments.getFirst());
            reader.join();
            String result = output.toString(StandardCharsets.UTF_8).trim();
            if (process.exitValue() != 0) throw new IOException(result.isBlank() ? "Exit " + process.exitValue() : result);
            return result;
        } finally {
            if (process.isAlive()) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
            }
        }
    }
}
