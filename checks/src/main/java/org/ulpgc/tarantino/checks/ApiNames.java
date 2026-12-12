package org.ulpgc.tarantino.checks;

/** The paths, headers and JSON fields of the Stage 3 HTTP API (SPEC §6) used by the checks. */
final class ApiNames {

    static final String HEALTH = "/health";
    static final String READY_QUERY = "/ready/query";
    static final String INGEST = "/ingest/";
    static final String INGEST_STATUS = "/ingest/status/";
    static final String INGEST_LIST = "/ingest/list";
    static final String INDEX_UPDATE = "/index/update/";
    static final String INDEX_STATUS = "/index/status";
    static final String CONTROL_STATUS = "/control/status";
    static final String CONTROL_WORKERS = "/control/workers";
    static final String BOOKS_PATH = "/books/";
    static final String DOCUMENTS_PATH = "/documents/";
    static final String SEARCH = "/search";
    static final String SEARCH_FILTERS = "/search/filters";
    static final String INTERNAL_DOCUMENTS = "/internal/documents/";
    static final String INTERNAL_PLACEMENT = "/internal/placement";
    static final String INTERNAL_TIME = "/internal/time";

    static final String CONTENT_TYPE = "Content-Type";
    static final String LOCATION = "Location";
    static final String RETRY_AFTER = "Retry-After";
    static final String REQUEST_ID = "X-Request-Id";
    static final String WORKER_HEADER = "X-Tarantino-Worker";
    static final String NODE_HEADER = "X-Tarantino-Node";
    static final String INDEX_VERSION_HEADER = "X-Tarantino-Index-Version";
    static final String TRACE_HEADER = "X-Tarantino-Trace";
    static final String COMPUTED_BY_HEADER = "X-Tarantino-Computed-By";
    static final String TRACE_ENABLED = "1";
    static final String RETRY_AFTER_VALUE = "5";

    static final String ALIVE = "alive";
    static final String AUTHOR = "author";
    static final String BODY = "body";
    static final String BOOK_ID = "book_id";
    static final String BOOKS = "books";
    static final String BOOKS_INDEXED = "books_indexed";
    static final String BYTES = "bytes";
    static final String CODE = "code";
    static final String COUNT = "count";
    static final String DESIGN = "design";
    static final String DETAIL = "detail";
    static final String DOWN = "down";
    static final String FILTERS = "filters";
    static final String GENERATION = "generation";
    static final String HEADER = "header";
    static final String HOST = "host";
    static final String INDEX_VERSION = "index_version";
    static final String LAG_SECONDS = "lag_seconds";
    static final String LANGUAGE = "language";
    static final String LANGUAGES = "languages";
    static final String LAST_ERROR = "last_error";
    static final String LIMIT = "limit";
    static final String NODE = "node";
    static final String OFFSET = "offset";
    static final String ORIGINAL_YEAR = "original_year";
    static final String PARAMETER = "parameter";
    static final String PORT = "port";
    static final String QUERY = "query";
    static final String QUEUES = "queues";
    static final String READY = "ready";
    static final String REASONS = "reasons";
    static final String RESULTS = "results";
    static final String ROLES_ACTIVE = "roles_active";
    static final String ROLES_ASSIGNED = "roles_assigned";
    static final String SHA256 = "sha256";
    static final String STATUS = "status";
    static final String TARGET = "target";
    static final String TITLE = "title";
    static final String TOTAL = "total";
    static final String TOTAL_BOOKS = "total_books";
    static final String WORKER_ID = "worker_id";
    static final String WORKERS = "workers";
    static final String YEAR = "year";
    static final String YEARS = "years";

    static final int WORKER_DEFAULT_PORT = 7000;
    static final int CONTROL_DEFAULT_PORT = 7004;

    private ApiNames() {
    }
}
