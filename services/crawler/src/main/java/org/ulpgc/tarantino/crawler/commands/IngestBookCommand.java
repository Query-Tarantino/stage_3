package org.ulpgc.tarantino.crawler.commands;

import org.ulpgc.tarantino.common.datalake.GutenbergText;
import org.ulpgc.tarantino.common.model.BookErrorCode;
import org.ulpgc.tarantino.common.operations.Lease;
import org.ulpgc.tarantino.crawler.model.failure.DownloadException;
import org.ulpgc.tarantino.crawler.ports.BookDownloader;
import org.ulpgc.tarantino.crawler.ports.DatalakeStorage;

import java.io.UncheckedIOException;
import java.util.Optional;

/**
 * Ingests a book: looks it up in the datalake and, if it is not there, downloads, splits and stores it. A book is
 * in the datalake once its header and body exist (SPEC §4.6). Nothing is written once the book's lease is lost (SPEC §5.1).
 */
public class IngestBookCommand {

    private final BookDownloader downloader;
    private final DatalakeStorage datalake;

    public IngestBookCommand(BookDownloader downloader, DatalakeStorage datalake) {
        this.downloader = downloader;
        this.datalake = datalake;
    }

    /** The ingested book, or empty if the lease was lost before writing it to the datalake. */
    public Optional<IngestResult> execute(int bookId, Lease lease) {
        Optional<IngestResult> stored = stored(bookId);
        if (stored.isPresent()) {
            return stored;
        }
        DownloadResult downloaded = download(bookId);
        return lease.lost() ? Optional.empty() : Optional.of(store(downloaded));
    }

    /** The book, if the datalake already holds it: it is not downloaded again. A stored book that cannot be read is a {@code STORAGE_ERROR}. */
    public Optional<IngestResult> stored(int bookId) {
        try {
            return datalake.read(bookId).map(IngestResult::success);
        } catch (UncheckedIOException e) {
            return Optional.of(IngestResult.failure(bookId, BookErrorCode.STORAGE_ERROR));
        }
    }

    public DownloadResult download(int bookId) {
        try {
            return DownloadResult.success(GutenbergText.split(bookId, downloader.rawText(bookId))
                    .orElseThrow(() -> new DownloadException(BookErrorCode.MISSING_MARKERS, "Missing Gutenberg markers in book " + bookId)));
        } catch (DownloadException e) {
            return DownloadResult.failure(bookId, e.reason());
        }
    }

    /** Stores a downloaded book in the datalake; a failed download stores nothing. */
    public IngestResult store(DownloadResult download) {
        if (!download.succeeded()) {
            return IngestResult.failure(download.bookId(), download.failure());
        }
        try {
            datalake.save(download.text());
            return IngestResult.success(download.text());
        } catch (UncheckedIOException e) {
            return IngestResult.failure(download.bookId(), BookErrorCode.STORAGE_ERROR);
        }
    }
}
