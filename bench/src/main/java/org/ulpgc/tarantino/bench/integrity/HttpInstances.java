package org.ulpgc.tarantino.bench.integrity;

import com.fasterxml.jackson.databind.JsonNode;
import org.ulpgc.tarantino.bench.integrity.IndexReport.BookNotServed;
import org.ulpgc.tarantino.bench.integrity.WorkerRequests.Answer;
import org.ulpgc.tarantino.common.config.IndexDesign;
import org.ulpgc.tarantino.common.model.WorkerAddress;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/** What {@code bench integrity} asks every alive worker about the index (SPEC §6.7 and §6.8). */
final class HttpInstances {

    private static final String INDEX_VERSION = "index_version";
    private static final String DESIGN = "design";

    private final WorkerRequests requests;

    HttpInstances(WorkerRequests requests) {
        this.requests = requests;
    }

    /** {@code GET /index/status} from the first alive worker that answers {@code 200}. */
    IndexStatus indexStatus(List<WorkerAddress> alive) {
        return alive.stream()
                .map(worker -> requests.get(worker, "/index/status"))
                .flatMap(Optional::stream)
                .filter(answer -> answer.status() == Answer.OK)
                .map(Answer::json)
                .map(status -> new IndexStatus(design(status.path(DESIGN).asText()), status.path(INDEX_VERSION).asText()))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No alive worker answered GET /index/status"));
    }

    InstanceIndex instance(WorkerAddress worker, IndexDesign design) {
        boolean ready = requests.get(worker, "/ready/query").map(answer -> answer.status() == Answer.OK).orElse(false);
        Optional<JsonNode> placement = requests.get(worker, "/internal/placement")
                .filter(answer -> answer.status() == Answer.OK)
                .map(Answer::json);
        return new InstanceIndex(worker.workerId(), ready,
                placement.map(body -> body.path(INDEX_VERSION)).filter(JsonNode::isTextual).map(JsonNode::asText),
                placement.flatMap(body -> totals(body, design)));
    }

    List<BookNotServed> booksNotServed(WorkerAddress worker, List<Integer> bookIds) {
        return bookIds.stream()
                .filter(bookId -> requests.get(worker, "/books/" + bookId).filter(answer -> answer.status() == Answer.OK).isEmpty())
                .map(bookId -> new BookNotServed(worker.workerId(), bookId))
                .toList();
    }

    private static Optional<PublishedTotals> totals(JsonNode placement, IndexDesign design) {
        return design == IndexDesign.LOCAL
                ? counts(placement.path("local"), "entries", "postings", "books")
                : counts(placement.path("grid"), "published_entries_owned", "published_postings_owned", "published_metadata_owned");
    }

    private static Optional<PublishedTotals> counts(JsonNode part, String entries, String postings, String books) {
        if (!part.path(entries).isNumber()) {
            return Optional.empty();
        }
        return Optional.of(new PublishedTotals(part.path(entries).asLong(), part.path(postings).asLong(), part.path(books).asLong()));
    }

    private static IndexDesign design(String value) {
        return Arrays.stream(IndexDesign.values())
                .filter(design -> design.variableValue().equals(value))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("GET /index/status reported design " + value));
    }

    /** The design and {@code index_version} of the published index state. */
    record IndexStatus(IndexDesign design, String indexVersion) {
    }
}
