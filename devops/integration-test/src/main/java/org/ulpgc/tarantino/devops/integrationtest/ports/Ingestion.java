package org.ulpgc.tarantino.devops.integrationtest.ports;

import java.util.List;

/** {@code POST /ingest/{book_id}} for books one after another, each until it is accepted (SPEC §6, §8.3 step 3). */
public interface Ingestion {

    /** Starts sending them in the background; it ends with the last book or when stopped. */
    BackgroundTools.Running submit(String operationalUrl, List<String> bookIds);
}
