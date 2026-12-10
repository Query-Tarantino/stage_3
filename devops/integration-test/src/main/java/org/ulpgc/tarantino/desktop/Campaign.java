package org.ulpgc.tarantino.desktop;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

public final class Campaign {
    public static final String COURSE_HASH = "fed53e274468d61e478b21d6e3b56532ea9b7134b85b3fdabdb4f5ab0395155d";
    public static final List<String> PACKS = List.of("design-comparison","comparison","behaviour","faults","local-comparison","six");

    public record Selection(String pack,String design,List<String> scripts) {
        public Selection {
            if (!PACKS.contains(pack)) throw new IllegalArgumentException("Invalid pack");
            if (design != null && (!List.of("local","grid").contains(design) || !List.of("behaviour","faults","six").contains(pack)))
                throw new IllegalArgumentException("This pack compares both designs");
            scripts = scripts == null ? List.of() : List.copyOf(scripts);
            List<String> allowed = switch (pack) {
                case "comparison" -> List.of("design-comparison","grid-backups");
                case "behaviour" -> List.of("course-client","routing-trace","index-freshness","role-rotation");
                default -> List.of();
            };
            if (!allowed.containsAll(scripts)) throw new IllegalArgumentException("Unknown script for this pack");
        }
        public boolean courseClient() {
            return pack.equals("behaviour") && (scripts.isEmpty() || scripts.contains("course-client"));
        }
        public List<String> arguments() {
            if (pack.equals("local-comparison")) return List.of("scripts/bench/local-comparison.sh");
            List<String> args = new ArrayList<>(List.of("scripts/bench/all.sh","--only",pack.equals("design-comparison") ? "comparison" : pack));
            if (pack.equals("design-comparison")) args.addAll(List.of("--script","design-comparison"));
            if (design != null) args.addAll(List.of("--design",design));
            scripts.forEach(s -> args.addAll(List.of("--script",s)));
            return List.copyOf(args);
        }
    }

    public static void verifyTarget(Path checkout, GroupRegistry.Group group) throws IOException {
        Properties inventory = new Properties();
        try (var reader = Files.newBufferedReader(checkout.resolve("cluster/inventory.env"))) { inventory.load(reader); }
        String nodes = inventory.getProperty("TARANTINO_NODES","").replace("\"","").strip();
        if (!nodes.equals("n1 n2 n3 n4")) throw new IOException("Session inventory must contain n1 to n4");
        for (String seat : nodes.split(" ")) {
            String address = inventory.getProperty("TARANTINO_ADDRESS_"+seat);
            if (!group.seat(seat).map(GroupRegistry.Member::host).orElse("").equals(address))
                throw new IOException("Session address differs from the enrolled " + seat);
        }
    }
}
