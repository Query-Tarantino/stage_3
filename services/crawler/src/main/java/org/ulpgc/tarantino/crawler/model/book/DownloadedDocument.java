package org.ulpgc.tarantino.crawler.model.book;

import java.util.List;
import org.ulpgc.tarantino.common.datalake.BookText;

/**
 * What “Finish a download” records of a book (SPEC §4.6 and §5.1): the nodes that hold it, the downloader's first, and
 * the digest and size of its document.
 */
public record DownloadedDocument(List<String> locations, String sha256, int bytes) {

    public DownloadedDocument {
        locations = List.copyOf(locations);
    }

    public static DownloadedDocument on(List<String> locations, BookText document) {
        return new DownloadedDocument(locations, document.sha256(), document.bytes());
    }
}
