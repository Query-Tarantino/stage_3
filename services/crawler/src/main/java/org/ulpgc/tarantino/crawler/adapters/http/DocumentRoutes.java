package org.ulpgc.tarantino.crawler.adapters.http;

import io.javalin.Javalin;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;
import org.ulpgc.tarantino.common.http.BookIds;
import org.ulpgc.tarantino.common.http.ProblemException;
import org.ulpgc.tarantino.common.model.ProblemCode;
import org.ulpgc.tarantino.crawler.model.book.BookText;
import org.ulpgc.tarantino.crawler.ports.DatalakeStorage;

/**
 * The documents of this node (SPEC §4.6 and §6.8): another node sends a copy with {@code PUT}, which is checked against
 * its digest before anything is written, and reads this node's copy, or only its digest, with {@code GET}. The digest
 * served is always computed from the files as they are.
 */
public class DocumentRoutes {

    private static final String DOCUMENT = "/internal/documents/{" + BookIds.PARAMETER + "}";
    private static final String HEADER = "header";
    private static final String BODY = "body";
    private static final String SHA256 = "sha256";

    private final DatalakeStorage datalake;
    private final String node;

    public DocumentRoutes(DatalakeStorage datalake, String node) {
        this.datalake = datalake;
        this.node = node;
    }

    public void register(Javalin app) {
        app.put(DOCUMENT, this::store);
        app.get(DOCUMENT, this::copy);
        app.get(DOCUMENT + "/digest", this::digest);
    }

    /** Writes the copy only if its digest is the one of its content, and answers {@code 201} also when the node already had it. */
    private void store(Context context) {
        int bookId = BookIds.parse(context.pathParam(BookIds.PARAMETER));
        CopyRequest copy = context.bodyAsClass(CopyRequest.class);
        BookText document = new BookText(bookId, required(HEADER, copy.header()), required(BODY, copy.body()));
        if (!document.sha256().equals(required(SHA256, copy.sha256()))) {
            throw new ProblemException(ProblemCode.INVALID_PARAMETER, SHA256, "sha256 is not the digest of the header and body");
        }
        datalake.save(document);
        context.status(HttpStatus.CREATED).json(digestOf(document));
    }

    private void copy(Context context) {
        BookText document = stored(context);
        context.json(new DocumentCopy(document.bookId(), document.header(), document.body(), document.sha256()));
    }

    private void digest(Context context) {
        context.json(digestOf(stored(context)));
    }

    private BookText stored(Context context) {
        int bookId = BookIds.parse(context.pathParam(BookIds.PARAMETER));
        return datalake.read(bookId)
                .orElseThrow(() -> new ProblemException(ProblemCode.BOOK_NOT_FOUND, "Node " + node + " does not hold book " + bookId));
    }

    private NodeDigest digestOf(BookText document) {
        return new NodeDigest(document.bookId(), node, document.sha256(), document.bytes());
    }

    private static String required(String parameter, String value) {
        if (value == null) {
            throw new ProblemException(ProblemCode.INVALID_PARAMETER, parameter, parameter + " is required");
        }
        return value;
    }

    private record CopyRequest(String header, String body, String sha256) {
    }

    private record DocumentCopy(int bookId, String header, String body, String sha256) {
    }

    private record NodeDigest(int bookId, String node, String sha256, int bytes) {
    }
}
