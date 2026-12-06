package org.ulpgc.tarantino.crawler.adapters.http;

import io.javalin.Javalin;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;
import org.ulpgc.tarantino.common.http.BookIds;
import org.ulpgc.tarantino.common.http.ProblemException;
import org.ulpgc.tarantino.common.model.ProblemCode;
import org.ulpgc.tarantino.common.model.WorkerAddress;
import org.ulpgc.tarantino.crawler.commands.ReplicateDocumentCommand;
import org.ulpgc.tarantino.crawler.model.book.BookText;
import org.ulpgc.tarantino.crawler.model.book.NodeCopy;
import org.ulpgc.tarantino.crawler.ports.AliveWorkers;
import org.ulpgc.tarantino.crawler.ports.DatalakeStorage;

import java.io.UncheckedIOException;

/**
 * The documents of this node (SPEC §4.6 and §6.8): another node sends a copy with {@code PUT}, which is checked against
 * its digest before anything is written, and reads this node's copy, or only its digest, with {@code GET}. The digest
 * served is always computed from the files as they are. {@code control} asks for another copy with {@code replicate},
 * which sends this node's copy to an alive worker of the target node.
 */
public class DocumentRoutes {

    private static final String DOCUMENT = "/internal/documents/{" + BookIds.PARAMETER + "}";
    private static final String HEADER = "header";
    private static final String BODY = "body";
    private static final String SHA256 = "sha256";
    private static final String TARGET = "target";

    private final DatalakeStorage datalake;
    private final String node;
    private final AliveWorkers workers;
    private final ReplicateDocumentCommand replicate;

    public DocumentRoutes(DatalakeStorage datalake, String node, AliveWorkers workers, ReplicateDocumentCommand replicate) {
        this.datalake = datalake;
        this.node = node;
        this.workers = workers;
        this.replicate = replicate;
    }

    public void register(Javalin app) {
        app.put(DOCUMENT, this::store);
        app.get(DOCUMENT, this::copy);
        app.get(DOCUMENT + "/digest", this::digest);
        app.post(DOCUMENT + "/replicate", this::replicate);
    }

    /**
     * Writes the copy only if its digest is the one of its content, answers {@code 201} also when the node already had it,
     * and {@code 503} when this node cannot write it.
     */
    private void store(Context context) {
        int bookId = BookIds.parse(context.pathParam(BookIds.PARAMETER));
        CopyBody copy = context.bodyAsClass(CopyBody.class);
        BookText document = new BookText(bookId, required(HEADER, copy.header()), required(BODY, copy.body()));
        if (!document.sha256().equals(required(SHA256, copy.sha256()))) {
            throw new ProblemException(ProblemCode.INVALID_PARAMETER, SHA256, "sha256 is not the digest of the header and body");
        }
        try {
            datalake.save(document);
        } catch (UncheckedIOException e) {
            throw new ProblemException(ProblemCode.DEPENDENCY_UNAVAILABLE, "Node " + node + " could not write book " + bookId);
        }
        context.status(HttpStatus.CREATED).json(digestOf(document));
    }

    private void copy(Context context) {
        BookText document = stored(context);
        context.json(new DocumentCopy(document.bookId(), document.header(), document.body(), document.sha256()));
    }

    private void digest(Context context) {
        context.json(digestOf(stored(context)));
    }

    /** {@code 400} for a node without an alive worker, and {@code 503} if the target does not acknowledge the copy. */
    private void replicate(Context context) {
        String target = required(TARGET, context.bodyAsClass(ReplicateRequest.class).target());
        BookText document = stored(context);
        WorkerAddress worker = workers.alive().stream()
                .filter(alive -> alive.node().equals(target))
                .findFirst()
                .orElseThrow(() -> new ProblemException(ProblemCode.INVALID_PARAMETER, TARGET, "Node " + target + " has no alive worker"));
        context.json(replicate.copy(worker, document).orElseThrow(() -> new ProblemException(ProblemCode.DEPENDENCY_UNAVAILABLE,
                "Node " + target + " did not acknowledge book " + document.bookId())));
    }

    private BookText stored(Context context) {
        int bookId = BookIds.parse(context.pathParam(BookIds.PARAMETER));
        return datalake.read(bookId)
                .orElseThrow(() -> new ProblemException(ProblemCode.BOOK_NOT_FOUND, "Node " + node + " does not hold book " + bookId));
    }

    private NodeCopy digestOf(BookText document) {
        return new NodeCopy(document.bookId(), node, document.sha256(), document.bytes());
    }

    private static String required(String parameter, String value) {
        if (value == null) {
            throw new ProblemException(ProblemCode.INVALID_PARAMETER, parameter, parameter + " is required");
        }
        return value;
    }

    private record ReplicateRequest(String target) {
    }

    private record DocumentCopy(int bookId, String header, String body, String sha256) {
    }
}
