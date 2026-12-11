package org.ulpgc.tarantino.bench;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.bench.charts.ChartsTool;
import org.ulpgc.tarantino.bench.comparison.ComparisonTool;
import org.ulpgc.tarantino.bench.containers.StatsTool;
import org.ulpgc.tarantino.bench.copies.CopiesTool;
import org.ulpgc.tarantino.bench.coordination.CoordinationTool;
import org.ulpgc.tarantino.bench.corpus.CorpusTool;
import org.ulpgc.tarantino.bench.availability.AvailabilityTool;
import org.ulpgc.tarantino.bench.availability.FaultSummaryTool;
import org.ulpgc.tarantino.bench.explain.ExplainPlanExporter;
import org.ulpgc.tarantino.bench.fault.FaultTool;
import org.ulpgc.tarantino.bench.fault.PlacementTool;
import org.ulpgc.tarantino.bench.faultload.FaultLoadTool;
import org.ulpgc.tarantino.bench.figures.FiguresTool;
import org.ulpgc.tarantino.bench.freshness.FreshnessTool;
import org.ulpgc.tarantino.bench.health.HealthTool;
import org.ulpgc.tarantino.bench.held.HeldTool;
import org.ulpgc.tarantino.bench.index.IndexTool;
import org.ulpgc.tarantino.bench.index.IndexingTool;
import org.ulpgc.tarantino.bench.integrity.IntegrityTool;
import org.ulpgc.tarantino.bench.ingest.IngestTool;
import org.ulpgc.tarantino.bench.ingest.WorkersTool;
import org.ulpgc.tarantino.bench.jmh.JmhCsvConverter;
import org.ulpgc.tarantino.bench.load.SearchLatencyTool;
import org.ulpgc.tarantino.bench.load.SearchLoadGenerator;
import org.ulpgc.tarantino.bench.manifest.ManifestTool;
import org.ulpgc.tarantino.bench.matrix.MatrixTool;
import org.ulpgc.tarantino.bench.network.NetworkTool;
import org.ulpgc.tarantino.bench.oracle.OracleTool;
import org.ulpgc.tarantino.bench.recovery.RecoveryDelayTool;
import org.ulpgc.tarantino.bench.recovery.RecoveryTool;
import org.ulpgc.tarantino.bench.record.RecordTool;
import org.ulpgc.tarantino.bench.resources.ResourceTool;
import org.ulpgc.tarantino.bench.roles.RoleRotationTool;
import org.ulpgc.tarantino.bench.stats.SummaryStats;
import org.ulpgc.tarantino.bench.trace.TraceTool;
import org.ulpgc.tarantino.bench.trial.ReadyTool;
import org.ulpgc.tarantino.bench.usage.UsageTool;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.function.ToIntFunction;

/**
 * The single entry point of the {@code bench} jar: {@code bench <command> <arguments>}, as the scripts run it with
 * {@code docker compose run --rm bench <command>} (SPEC §2.4 and §8) or with {@code java -jar} on the host.
 */
public final class Bench {

    static final int WRONG_USAGE = 2;

    private static final Logger LOGGER = LoggerFactory.getLogger(Bench.class);
    private static final Map<String, ToIntFunction<List<String>>> COMMANDS = new TreeMap<>(Map.ofEntries(
            Map.entry("load", SearchLoadGenerator::run),
            Map.entry("search-latency", SearchLatencyTool::run),
            Map.entry("jmh-csv", ofMain(JmhCsvConverter::main)),
            Map.entry("summary", ofMain(SummaryStats::main)),
            Map.entry("availability", AvailabilityTool::run),
            Map.entry("fault-summary", FaultSummaryTool::run),
            Map.entry("explain", ofMain(ExplainPlanExporter::main)),
            Map.entry("fault", FaultTool::run),
            Map.entry("health", HealthTool::run),
            Map.entry("fault-load", FaultLoadTool::run),
            Map.entry("placement", PlacementTool::run),
            Map.entry("corpus", CorpusTool::run),
            Map.entry("oracle", OracleTool::run),
            Map.entry("manifest", ManifestTool::run),
            Map.entry("stats", StatsTool::run),
            Map.entry("coordination", CoordinationTool::run),
            Map.entry("resources", ResourceTool::run),
            Map.entry("ingest-throughput", IngestTool::run),
            Map.entry("ingest-workers", WorkersTool::run),
            Map.entry("index-throughput", IndexTool::run),
            Map.entry("indexing", IndexingTool::run),
            Map.entry("charts", ChartsTool::run),
            Map.entry("figures", FiguresTool::run),
            Map.entry("comparison", ComparisonTool::run),
            Map.entry("copies", CopiesTool::run),
            Map.entry("usage", UsageTool::run),
            Map.entry("freshness", FreshnessTool::run),
            Map.entry("instant", RecoveryTool::printInstant),
            Map.entry("wait", RecoveryTool::waitFor),
            Map.entry("recovery", RecoveryTool::recovery),
            Map.entry("recovery-compare", RecoveryTool::compare),
            Map.entry("recovery-chart", ChartsTool::recovery),
            Map.entry("recovery-delay", RecoveryDelayTool::run),
            Map.entry("record", RecordTool::run),
            Map.entry("ready", ReadyTool::run),
            Map.entry("held", HeldTool::run),
            Map.entry("integrity", IntegrityTool::run),
            Map.entry("matrix", MatrixTool::run),
            Map.entry("role-rotation", RoleRotationTool::run),
            Map.entry("trace", TraceTool::run),
            Map.entry("network", NetworkTool::survey),
            Map.entry("network-server", NetworkTool::serve),
            Map.entry("network-client", NetworkTool::measure)));

    private Bench() {
    }

    public static void main(String[] args) {
        System.exit(run(List.of(args)));
    }

    public static int run(List<String> args) {
        if (args.isEmpty() || !COMMANDS.containsKey(args.getFirst())) {
            LOGGER.error("Usage: bench <command> <arguments>, where the command is one of {}", COMMANDS.keySet());
            return WRONG_USAGE;
        }
        return COMMANDS.get(args.getFirst()).applyAsInt(args.subList(1, args.size()));
    }

    private static ToIntFunction<List<String>> ofMain(Consumer<String[]> main) {
        return args -> {
            main.accept(args.toArray(String[]::new));
            return 0;
        };
    }
}
