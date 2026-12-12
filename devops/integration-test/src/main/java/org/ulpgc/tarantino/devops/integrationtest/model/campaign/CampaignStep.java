package org.ulpgc.tarantino.devops.integrationtest.model.campaign;

import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** One line of the campaign's plan and of its {@code runs.txt} (SPEC §9). */
public sealed interface CampaignStep {

    /** As the plan and {@code runs.txt} write it. */
    String text();

    /** The experiment or scenario it runs, which {@code --script} names. */
    String script();

    /** The design it runs, empty for a step that runs both. */
    Optional<String> design();

    /** An operation of SPEC §14.8 with its arguments. */
    record Operation(String name, List<String> arguments, String script, Optional<String> design) implements CampaignStep {

        public Operation {
            arguments = List.copyOf(arguments);
        }

        @Override
        public String text() {
            return Stream.concat(Stream.of(name), arguments.stream()).collect(Collectors.joining(" "));
        }
    }

    /** {@code bench fault-summary} over the fault runs of one design, of this commit or of every compatible one. */
    record FaultSummary(String designName, boolean everyCommit) implements CampaignStep {

        @Override
        public String text() {
            return "fault-summary " + designName + (everyCommit ? " every-commit" : " this-commit");
        }

        @Override
        public String script() {
            return "fault-summary";
        }

        @Override
        public Optional<String> design() {
            return Optional.of(designName);
        }
    }

    /** A block left out, with the reason. */
    record Skipped(String reason) implements CampaignStep {

        @Override
        public String text() {
            return "skipped " + reason;
        }

        @Override
        public String script() {
            return "";
        }

        @Override
        public Optional<String> design() {
            return Optional.empty();
        }
    }
}
