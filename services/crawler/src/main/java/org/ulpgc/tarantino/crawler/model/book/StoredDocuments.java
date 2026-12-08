package org.ulpgc.tarantino.crawler.model.book;

/** The books of this node's datalake with both files, and the bytes of those files: {@code documents} and {@code document_bytes} (SPEC §6.8). */
public record StoredDocuments(long documents, long bytes) {

    public static final StoredDocuments NONE = new StoredDocuments(0, 0);

    public StoredDocuments plus(StoredDocuments other) {
        return new StoredDocuments(documents + other.documents, bytes + other.bytes);
    }
}
