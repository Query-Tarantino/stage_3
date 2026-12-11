package org.ulpgc.tarantino.devops.integrationtest.adapters.operations;

import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.Operation;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.integrationtest.commands.Campaign;
import org.ulpgc.tarantino.devops.integrationtest.model.campaign.CampaignSelection;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * {@code integration-test.campaign [--dry-run] [--only <block>] [--design <design>] [--script <script>]…
 * [--course-client <path to load-test.jar>]}, which replaces {@code scripts/bench/all.sh} (SPEC §9, §14.8).
 */
public final class CampaignOperation implements Operation {

    private static final int WRONG_USAGE = 2;

    private final Campaign campaign;

    public CampaignOperation(Campaign campaign) {
        this.campaign = campaign;
    }

    @Override
    public OperationName name() {
        return OperationName.parse(Campaign.OPERATION);
    }

    @Override
    public String usage() {
        return Campaign.OPERATION + " [--dry-run] [--only " + String.join("|", CampaignSelection.BLOCKS) + "] [--design "
                + String.join("|", CampaignSelection.DESIGNS) + "] [--script <script>]... [--course-client <path to load-test.jar>]: the campaign of SPEC 9";
    }

    @Override
    public boolean changesDeployment() {
        return true;
    }

    @Override
    public int run(List<String> arguments, OperationOutput output) throws InterruptedException {
        Optional<CampaignSelection> selection = CampaignSelection.parse(arguments);
        if (selection.isEmpty()) {
            output.line("Usage: " + usage());
            return WRONG_USAGE;
        }
        List<String> command = new ArrayList<>(List.of(Campaign.OPERATION));
        command.addAll(arguments);
        return campaign.run(selection.get(), command, output);
    }
}
