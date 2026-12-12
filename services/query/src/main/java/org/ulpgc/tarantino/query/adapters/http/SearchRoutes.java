package org.ulpgc.tarantino.query.adapters.http;

import io.javalin.Javalin;
import io.javalin.http.Context;
import io.javalin.http.Header;
import io.javalin.http.HttpStatus;
import org.ulpgc.tarantino.common.http.BookIds;
import org.ulpgc.tarantino.common.http.ProblemException;
import org.ulpgc.tarantino.common.http.SearchHeaders;
import org.ulpgc.tarantino.common.json.TarantinoJson;
import org.ulpgc.tarantino.common.model.ProblemCode;
import org.ulpgc.tarantino.common.terms.Tokenizer;
import org.ulpgc.tarantino.query.commands.QueryRole;
import org.ulpgc.tarantino.query.commands.QueryRole.BookLookup;
import org.ulpgc.tarantino.query.model.IndexUnavailableException;
import org.ulpgc.tarantino.query.model.QueryNotReadyException;
import org.ulpgc.tarantino.query.model.ReadinessStatus;
import org.ulpgc.tarantino.query.model.SearchContext;
import org.ulpgc.tarantino.query.model.SearchOutcome;
import org.ulpgc.tarantino.query.model.SearchQuery;
import org.ulpgc.tarantino.query.model.Snapshot;

import java.util.UUID;

/**
 * Javalin HTTP routes for {@code /search}, {@code /books/{book_id}}, {@code /search/filters} and {@code /ready/query}
 * (SPEC §6.3, §6.4, §6.8 and §12.2).
 */
public class SearchRoutes {

    private static final String SEARCH_PATH = "/search";
    private static final String BOOK_PATH = "/books/{" + BookIds.PARAMETER + "}";
    private static final String BOOKS_PREFIX = "/books/*";
    private static final String FILTERS_PATH = "/search/filters";
    private static final String READY_PATH = "/ready/query";
    private static final String ALLOWED_METHODS = "GET, OPTIONS";
    private static final String ANY_HEADER = "*";
    private static final String JSON_CONTENT_TYPE = "application/json";

    private final QueryRole role;
    private final Tokenizer tokenizer;
    private final String corsOrigin;

    public SearchRoutes(QueryRole role, Tokenizer tokenizer, String corsOrigin) {
        this.role = role;
        this.tokenizer = tokenizer;
        this.corsOrigin = corsOrigin;
    }

    public void register(Javalin app) {
        if (corsOrigin != null && !corsOrigin.isBlank()) {
            app.before(SEARCH_PATH, this::addCorsHeader);
            app.before(FILTERS_PATH, this::addCorsHeader);
            app.before(BOOKS_PREFIX, this::addCorsHeader);
        }
        app.before(SEARCH_PATH, this::addCommonHeaders);
        app.before(FILTERS_PATH, this::addCommonHeaders);
        app.before(BOOKS_PREFIX, this::addCommonHeaders);
        app.get(SEARCH_PATH, this::search);
        app.get(BOOK_PATH, this::book);
        app.get(FILTERS_PATH, this::filters);
        app.get(READY_PATH, this::ready);
        app.options(SEARCH_PATH, this::options);
        app.options(BOOK_PATH, this::options);
        app.options(FILTERS_PATH, this::options);
    }

    private void addCorsHeader(Context context) {
        context.header(Header.ACCESS_CONTROL_ALLOW_ORIGIN, corsOrigin);
    }

    private void addCommonHeaders(Context context) {
        String requestId = requestId(context);
        context.header(SearchHeaders.REQUEST_ID, requestId);
        context.header(SearchHeaders.WORKER, role.identity().workerId());
        context.header(SearchHeaders.NODE, role.identity().node());
    }

    private void options(Context context) {
        if (corsOrigin != null && !corsOrigin.isBlank()) {
            context.header(Header.ACCESS_CONTROL_ALLOW_ORIGIN, corsOrigin);
            context.header(Header.ACCESS_CONTROL_ALLOW_METHODS, ALLOWED_METHODS);
            context.header(Header.ACCESS_CONTROL_ALLOW_HEADERS, ANY_HEADER);
        }
        context.status(HttpStatus.OK);
    }

    private void search(Context context) {
        SearchQuery query = SearchParameters.query(
                tokenizer,
                context.queryParam("q"),
                context.queryParam("author"),
                context.queryParam("language"),
                context.queryParam("year"),
                context.queryParam("offset"),
                context.queryParam("limit"));
        SearchContext searchContext = searchContext(context);
        SearchOutcome outcome = executeSearch(query, searchContext);
        context.header(SearchHeaders.INDEX_VERSION, outcome.indexVersion());
        if (searchContext.trace()) {
            context.header(SearchHeaders.COMPUTED_BY, String.join(",", outcome.computedBy()));
        }
        context.json(outcome.response());
    }

    private void book(Context context) {
        int bookId = BookIds.parse(context.pathParam(BookIds.PARAMETER));
        BookLookup lookup = executeBookLookup(bookId);
        context.header(SearchHeaders.INDEX_VERSION, lookup.indexVersion());
        if (lookup.book().isEmpty()) {
            throw new ProblemException(
                    ProblemCode.BOOK_NOT_FOUND, "book " + bookId + " is not in the index state");
        }
        if (isTraced(context)) {
            context.header(SearchHeaders.COMPUTED_BY, role.identity().workerId());
        }
        context.json(lookup.book().get());
    }

    private void filters(Context context) {
        Snapshot snapshot = requireSnapshot();
        context.header(SearchHeaders.INDEX_VERSION, snapshot.indexVersion());
        if (isTraced(context)) {
            context.header(SearchHeaders.COMPUTED_BY, role.identity().workerId());
        }
        context.json(snapshot.filtersSummary());
    }

    private void ready(Context context) {
        ReadinessStatus status = role.readiness();
        HttpStatus httpStatus = status.ready() ? HttpStatus.OK : HttpStatus.SERVICE_UNAVAILABLE;
        context.status(httpStatus).contentType(JSON_CONTENT_TYPE).result(TarantinoJson.write(status));
    }

    private SearchOutcome executeSearch(SearchQuery query, SearchContext context) {
        try {
            return role.search(query, context);
        } catch (QueryNotReadyException notReady) {
            throw new ProblemException(ProblemCode.NOT_READY, notReady.getMessage());
        } catch (IndexUnavailableException unavailable) {
            throw new ProblemException(ProblemCode.DEPENDENCY_UNAVAILABLE, unavailable.getMessage());
        }
    }

    private BookLookup executeBookLookup(int bookId) {
        try {
            return role.book(bookId);
        } catch (QueryNotReadyException notReady) {
            throw new ProblemException(ProblemCode.NOT_READY, notReady.getMessage());
        } catch (IndexUnavailableException unavailable) {
            throw new ProblemException(ProblemCode.DEPENDENCY_UNAVAILABLE, unavailable.getMessage());
        }
    }

    private Snapshot requireSnapshot() {
        try {
            return role.requireServeableSnapshot();
        } catch (QueryNotReadyException notReady) {
            throw new ProblemException(ProblemCode.NOT_READY, notReady.getMessage());
        }
    }

    private static SearchContext searchContext(Context context) {
        String requestId = context.res().getHeader(SearchHeaders.REQUEST_ID);
        if (requestId == null || requestId.isBlank()) {
            requestId = requestId(context);
        }
        return new SearchContext(requestId, isTraced(context));
    }

    private static String requestId(Context context) {
        String incoming = context.header(SearchHeaders.REQUEST_ID);
        return incoming != null && !incoming.isBlank() ? incoming : UUID.randomUUID().toString();
    }

    private static boolean isTraced(Context context) {
        return SearchHeaders.TRACED.equals(context.header(SearchHeaders.TRACE));
    }
}
