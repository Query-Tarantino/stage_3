package org.ulpgc.tarantino.devops.integrationtest.adapters;

import org.ulpgc.tarantino.bench.Bench;
import org.ulpgc.tarantino.devops.integrationtest.ports.BenchTools;

import java.util.List;

/** {@code bench <tool>} from the bench jar on this JVM's class path. */
public final class InProcessBench implements BenchTools {

    @Override
    public int run(List<String> arguments) {
        return Bench.run(arguments);
    }
}
