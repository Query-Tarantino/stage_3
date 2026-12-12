package org.ulpgc.tarantino.bench.record;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** {@link LineStreams} over local processes, here {@code ssh}, every one of them destroyed by {@link #stopAll()}. */
final class ProcessLineStreams implements LineStreams {

    private final List<Process> started = new CopyOnWriteArrayList<>();

    @Override
    public BufferedReader open(List<String> command) {
        try {
            Process process = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.INHERIT).start();
            started.add(process);
            return new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    void stopAll() {
        started.forEach(Process::destroy);
    }
}
