package org.ulpgc.tarantino.frontend.adapters.http;

import io.javalin.Javalin;
import io.javalin.http.Context;
import org.ulpgc.tarantino.common.http.BookIds;
import org.ulpgc.tarantino.common.http.ProblemException;
import org.ulpgc.tarantino.common.model.ProblemCode;
import org.ulpgc.tarantino.devops.monitor.commands.BrowseCatalog;
import org.ulpgc.tarantino.devops.monitor.commands.ReadBook;
import org.ulpgc.tarantino.devops.monitor.model.library.UnreadableBookException;

import java.util.NoSuchElementException;
import java.util.Optional;

import static org.ulpgc.tarantino.frontend.adapters.http.EnrollmentProblems.translated;

/** {@code GET /api/library/books} and {@code GET /api/library/books/{book_id}} (SPEC §14.6). */
public final class LibraryApi {

    private static final int FIRST_PAGE_SIZE = 20;

    private final BrowseCatalog catalog;
    private final ReadBook reader;

    public LibraryApi(BrowseCatalog catalog, ReadBook reader) {
        this.catalog = catalog;
        this.reader = reader;
    }

    public void register(Javalin app) {
        app.get("/api/library/books", this::page);
        app.get("/api/library/books/{book_id}", this::read);
    }

    private void page(Context context) {
        int offset = number(context, "offset", 0);
        int limit = number(context, "limit", FIRST_PAGE_SIZE);
        if (limit < 1 || limit > BrowseCatalog.LARGEST_PAGE) {
            throw new ProblemException(ProblemCode.INVALID_PARAMETER, "limit", "limit must be between 1 and " + BrowseCatalog.LARGEST_PAGE);
        }
        try {
            context.json(translated(() -> catalog.page(offset, limit, Optional.ofNullable(context.queryParam("status")))));
        } catch (IllegalArgumentException refused) {
            throw new ProblemException(ProblemCode.INVALID_PARAMETER, "status", refused.getMessage());
        }
    }

    private void read(Context context) {
        int bookId = BookIds.parse(context.pathParam("book_id"));
        try {
            context.json(translated(() -> reader.read(bookId)));
        } catch (NoSuchElementException notDownloaded) {
            throw new ProblemException(ProblemCode.BOOK_NOT_FOUND, notDownloaded.getMessage());
        } catch (UnreadableBookException unreadable) {
            throw new ProblemException(ProblemCode.DEPENDENCY_UNAVAILABLE, unreadable.getMessage());
        }
    }

    private static int number(Context context, String name, int fallback) {
        String value = context.queryParam(name);
        if (value == null) {
            return fallback;
        }
        if (!value.matches("[0-9]{1,9}")) {
            throw new ProblemException(ProblemCode.INVALID_PARAMETER, name, name + " must be a whole number");
        }
        return Integer.parseInt(value);
    }
}
