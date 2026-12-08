package org.ulpgc.tarantino.bench.availability;

import com.fasterxml.jackson.databind.JsonNode;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.zip.GZIPInputStream;

/**
 * {@code gateway/<node>.log.gz} of a run (SPEC §4.8 and §9): the requests the gateway sent to a second instance, whose
 * {@code upstream_addr} lists more than one, and each render of {@code query_ready} with its members, on the gateway
 * node's clock. A render with no member lists them as {@code -}.
 */
final class GatewayLog {

    private static final Path DIRECTORY = Path.of("gateway");
    private static final String LOG_SUFFIX = ".log.gz";
    private static final Pattern ROUTING = Pattern.compile("routing upstream=query_ready members=(\\S*) at=(\\S+)");
    private static final String JSON_START = "{";
    private static final String REQUEST_ID_FIELD = "request_id";
    private static final String UPSTREAM_ADDR_FIELD = "upstream_addr";
    private static final String UPSTREAM_SEPARATOR = ",";
    private static final String MEMBER_SEPARATOR = ",";
    private static final String NO_MEMBERS = "-";
    private static final String PORT_SEPARATOR = ":";

    private final Set<String> retriedRequestIds;
    private final List<RoutingRender> renders;

    private GatewayLog(Set<String> retriedRequestIds, List<RoutingRender> renders) {
        this.retriedRequestIds = retriedRequestIds;
        this.renders = renders;
    }

    static Optional<GatewayLog> read(Path runDirectory, String node) {
        Path file = runDirectory.resolve(DIRECTORY).resolve(node + LOG_SUFFIX);
        if (!Files.isRegularFile(file)) {
            return Optional.empty();
        }
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(new GZIPInputStream(Files.newInputStream(file)), StandardCharsets.UTF_8))) {
            List<String> lines = reader.lines().toList();
            return Optional.of(new GatewayLog(
                    lines.stream().filter(line -> line.contains(JSON_START)).map(GatewayLog::retriedRequestId)
                            .flatMap(Optional::stream).collect(Collectors.toSet()),
                    lines.stream().map(ROUTING::matcher).filter(Matcher::find).map(GatewayLog::render).toList()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    boolean retried(String requestId) {
        return retriedRequestIds.contains(requestId);
    }

    List<RoutingRender> renders() {
        return renders;
    }

    private static Optional<String> retriedRequestId(String line) {
        try {
            JsonNode request = TarantinoJson.mapper().readTree(line.substring(line.indexOf(JSON_START)));
            return request.path(UPSTREAM_ADDR_FIELD).asText().contains(UPSTREAM_SEPARATOR)
                    ? Optional.of(request.path(REQUEST_ID_FIELD).asText())
                    : Optional.empty();
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    private static RoutingRender render(Matcher routing) {
        String listed = routing.group(1);
        List<String> members = listed.isEmpty() || listed.equals(NO_MEMBERS) ? List.of() : Arrays.asList(listed.split(MEMBER_SEPARATOR));
        return new RoutingRender(Instant.parse(routing.group(2)), members);
    }

    /** One render of {@code query_ready}: when, on the gateway's clock, and its members as {@code address:port}. */
    record RoutingRender(Instant at, List<String> members) {

        boolean withoutAnyOf(Set<String> addresses) {
            return members.stream().map(member -> member.substring(0, member.lastIndexOf(PORT_SEPARATOR))).noneMatch(addresses::contains);
        }
    }
}
