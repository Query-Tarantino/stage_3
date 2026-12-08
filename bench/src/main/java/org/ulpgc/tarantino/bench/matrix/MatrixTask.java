package org.ulpgc.tarantino.bench.matrix;

import org.ulpgc.tarantino.common.model.BatchStatus;
import org.ulpgc.tarantino.common.model.BookStatus;
import org.ulpgc.tarantino.common.operations.TaskLog;
import org.ulpgc.tarantino.common.roles.RoleNames;

import java.util.Set;
import java.util.function.Predicate;

/**
 * The three tasks of the node-by-task matrix (SPEC §13.4), the role that performs each and the line that proves one
 * operation: a book's {@code DOWNLOADING}→{@code DOWNLOADED}, a batch's {@code WRITING}→{@code PUBLISHED}, or the
 * {@code task} line the answering worker writes for a traced search, {@code local-postings} in design {@code local}
 * and {@code term-postings-rpc} in design {@code grid}.
 */
enum MatrixTask {

    INGESTION("ingestion", RoleNames.CRAWLER, "id",
            line -> transition(line, "book", BookStatus.DOWNLOADING.name(), BookStatus.DOWNLOADED.name())),
    INDEXING("indexing", RoleNames.INDEXER, "id",
            line -> transition(line, "batch", BatchStatus.WRITING.name(), BatchStatus.PUBLISHED.name())),
    SEARCH("search", RoleNames.QUERY, "request_id",
            line -> line.kind().equals(LogLine.TASK) && Set.of(TaskLog.LOCAL_POSTINGS, TaskLog.TERM_POSTINGS_RPC).contains(line.field("name")));

    private final String value;
    private final String role;
    private final String evidenceKey;
    private final Predicate<LogLine> proves;

    MatrixTask(String value, String role, String evidenceKey, Predicate<LogLine> proves) {
        this.value = value;
        this.role = role;
        this.evidenceKey = evidenceKey;
        this.proves = proves;
    }

    String value() {
        return value;
    }

    String role() {
        return role;
    }

    String evidenceId(LogLine line) {
        return line.field(evidenceKey);
    }

    boolean proves(LogLine line) {
        return proves.test(line);
    }

    private static boolean transition(LogLine line, String entity, String from, String to) {
        return line.is(LogLine.TRANSITION, "entity", entity) && line.field("from").equals(from) && line.field("to").equals(to);
    }
}
