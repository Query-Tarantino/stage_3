package org.ulpgc.tarantino.desktop;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.*;
import java.security.*;
import java.util.*;

public final class Mirror {
    private Mirror() {}

    public static String digest(Path path) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream input = Files.newInputStream(path);
                 var hashed = new DigestInputStream(input, digest)) {
                hashed.transferTo(java.io.OutputStream.nullOutputStream());
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static int verify(Path root, Path manifest) throws IOException {
        Set<String> ids = new HashSet<>();
        List<String> errors = new ArrayList<>();
        for (String line : Files.readAllLines(manifest)) {
            String[] fields = line.strip().split("\\s+");
            if (fields.length != 2 || !fields[0].matches("[1-9][0-9]*") || !fields[1].matches("[a-f0-9]{64}") || !ids.add(fields[0]))
                throw new IOException("Invalid corpus manifest line: " + line);
            String id = fields[0];
            Path text = root.resolve(id).resolve("pg" + id + ".txt");
            if (!Files.isRegularFile(text) || !fields[1].equals(digest(text))) errors.add(id);
        }
        try (var entries = Files.list(root)) {
            entries.filter(Files::isDirectory).map(p -> p.getFileName().toString())
                .filter(name -> name.matches("[1-9][0-9]*") && !ids.contains(name)).forEach(errors::add);
        }
        if (!errors.isEmpty() || ids.isEmpty()) throw new IOException("Corpus mismatch: " + errors.stream().limit(20).toList());
        return ids.size();
    }

    public static void main(String[] args) throws IOException {
        if (args.length != 2) throw new IllegalArgumentException("Expected mirror directory and corpus manifest");
        System.out.println(verify(Path.of(args[0]), Path.of(args[1])) + " books verified");
    }
}
