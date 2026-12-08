package org.ulpgc.tarantino.bench.integrity;

import org.ulpgc.tarantino.bench.integrity.WorkerRequests.Answer;
import org.ulpgc.tarantino.common.model.WorkerAddress;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Asks the alive workers of a node, in turn, for the digest of its copy of a book (SPEC §6.8), each within
 * {@code TARANTINO_PEER_TIMEOUT_SECONDS}: the first {@code 200} or {@code 404} decides, and a node none of whose workers
 * gives either is unreachable. A worker that gives no answer at all is not asked again during the check, so one that
 * accepts connections and hangs costs one timeout, not one per book.
 */
final class HttpNodeDigests implements NodeDigests {

    private static final String SHA256 = "sha256";

    private final Map<String, List<WorkerAddress>> aliveByNode;
    private final WorkerRequests requests;
    private final Set<WorkerAddress> silentWorkers = new HashSet<>();

    HttpNodeDigests(List<WorkerAddress> aliveWorkers, WorkerRequests requests) {
        this.aliveByNode = aliveWorkers.stream().collect(Collectors.groupingBy(WorkerAddress::node));
        this.requests = requests;
    }

    @Override
    public CopyState copy(String node, int bookId, String expectedSha256) {
        for (WorkerAddress worker : aliveByNode.getOrDefault(node, List.of())) {
            if (silentWorkers.contains(worker)) {
                continue;
            }
            Optional<Answer> answer = requests.get(worker, "/internal/documents/%d/digest".formatted(bookId));
            if (answer.isEmpty()) {
                silentWorkers.add(worker);
                continue;
            }
            Optional<CopyState> state = state(answer.get(), expectedSha256);
            if (state.isPresent()) {
                return state.get();
            }
        }
        return CopyState.UNREACHABLE;
    }

    private static Optional<CopyState> state(Answer answer, String expectedSha256) {
        return switch (answer.status()) {
            case Answer.OK -> Optional.of(answer.json().path(SHA256).asText().equals(expectedSha256) ? CopyState.OK : CopyState.CORRUPT);
            case Answer.NOT_FOUND -> Optional.of(CopyState.ABSENT);
            default -> Optional.empty();
        };
    }
}
