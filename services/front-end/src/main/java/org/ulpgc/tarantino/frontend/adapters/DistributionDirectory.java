package org.ulpgc.tarantino.frontend.adapters;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * A package's launcher starts the JVM wherever the person opened it, but {@code bench} and {@code checks} read
 * {@code workload/}, {@code cluster/} and {@code benchmarks/} from the working directory. When
 * {@code tarantino.distribution} names another folder, the service starts again there, with the same JVM options and
 * arguments, and this JVM ends with its exit code (SPEC §14.1). On Windows it uses {@code javaw}, so a launcher without
 * a console opens none.
 */
public final class DistributionDirectory {

    static final String PROPERTY = "tarantino.distribution";

    private DistributionDirectory() {
    }

    /** The exit code of the service started in the distribution root, or empty when this JVM already runs there. */
    public static Optional<Integer> relaunchedInside(Class<?> mainClass, String[] arguments) throws IOException, InterruptedException {
        Optional<Path> root = Optional.ofNullable(System.getProperty(PROPERTY)).map(Path::of).map(path -> path.toAbsolutePath().normalize())
                .filter(path -> !path.equals(Path.of("").toAbsolutePath().normalize()));
        if (root.isEmpty()) {
            return Optional.empty();
        }
        List<String> command = command(Path.of(System.getProperty("java.home")), ManagementFactory.getRuntimeMXBean().getInputArguments(),
                System.getProperty("java.class.path"), mainClass.getName(), List.of(arguments), windows());
        return Optional.of(new ProcessBuilder(command).directory(root.get().toFile()).inheritIO().start().waitFor());
    }

    static List<String> command(Path javaHome, List<String> options, String classPath, String mainClass, List<String> arguments, boolean windows) {
        Path bin = javaHome.resolve("bin");
        Path quiet = bin.resolve("javaw.exe");
        List<String> command = new ArrayList<>();
        command.add((windows && Files.isRegularFile(quiet) ? quiet : bin.resolve(windows ? "java.exe" : "java")).toString());
        command.addAll(options);
        command.addAll(List.of("-cp", classPath, mainClass));
        command.addAll(arguments);
        return command;
    }

    private static boolean windows() {
        return System.getProperty("os.name").toLowerCase(Locale.ROOT).startsWith("windows");
    }
}
