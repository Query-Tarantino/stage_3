package org.ulpgc.tarantino.devops.integrationtest.model.campaign;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The flags of {@code integration-test.campaign}, as {@code all.sh} read them: {@code --dry-run}, {@code --only <block>},
 * {@code --design <design>}, {@code --script <script>}, which may repeat, and {@code --course-client <path to jar>}.
 */
public record CampaignSelection(boolean dryRun, Optional<String> block, Optional<String> design, List<String> scripts, Optional<String> courseClient) {

    public static final List<String> BLOCKS = List.of("comparison", "behaviour", "faults", "six");
    public static final List<String> DESIGNS = List.of("local", "grid");
    private static final String SCRIPT_NAME = "[A-Za-z0-9-]+";

    public CampaignSelection {
        scripts = List.copyOf(scripts);
    }

    /** The flags, or empty when one is unknown or its value is not one {@code all.sh} took. */
    public static Optional<CampaignSelection> parse(List<String> arguments) {
        boolean dryRun = false;
        Optional<String> block = Optional.empty();
        Optional<String> design = Optional.empty();
        Optional<String> courseClient = Optional.empty();
        List<String> scripts = new ArrayList<>();
        for (int index = 0; index < arguments.size(); index++) {
            String flag = arguments.get(index);
            if (flag.equals("--dry-run")) {
                dryRun = true;
                continue;
            }
            if (index + 1 >= arguments.size()) {
                return Optional.empty();
            }
            String value = arguments.get(++index);
            switch (flag) {
                case "--only" -> block = Optional.of(value).filter(BLOCKS::contains);
                case "--design" -> design = Optional.of(value).filter(DESIGNS::contains);
                case "--course-client" -> courseClient = Optional.of(value);
                case "--script" -> {
                    if (!value.matches(SCRIPT_NAME)) {
                        return Optional.empty();
                    }
                    scripts.add(value);
                }
                default -> {
                    return Optional.empty();
                }
            }
            if (flag.equals("--only") && block.isEmpty() || flag.equals("--design") && design.isEmpty()) {
                return Optional.empty();
            }
        }
        return Optional.of(new CampaignSelection(dryRun, block, design, scripts, courseClient));
    }

    public List<String> blocks() {
        return block.map(List::of).orElse(BLOCKS);
    }
}
