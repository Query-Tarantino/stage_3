package org.ulpgc.tarantino.control.ports;

import org.ulpgc.tarantino.control.model.UnderReplicatedBook;

import java.util.List;

/** The books the repair copies, and “Add a location” (SPEC §5.1 and step 8 of §5.3). */
public interface DocumentCopies {

    /**
     * Up to {@code limit} books in {@code DOWNLOADED}, {@code INDEXING} or {@code PUBLISHED}, by ascending {@code book_id},
     * held by at least one of {@code nodes} and by fewer than {@code needed} of them. A book none of them holds is left
     * out: there is no copy to send.
     */
    List<UnderReplicatedBook> underReplicated(List<String> nodes, int needed, int limit);

    default List<UnderReplicatedBook> underReplicatedAfter(List<String> nodes, int needed, int limit, int after) {
        return underReplicated(nodes, needed, limit).stream().filter(book -> book.bookId() > after).toList();
    }

    /**
     * How many books in {@code DOWNLOADED}, {@code INDEXING} or {@code PUBLISHED} are held by fewer than {@code needed}
     * of {@code nodes}, those held by none of them included: {@code under_replicated} of SPEC §6.5.
     */
    long countUnderReplicated(List<String> nodes, int needed);

    /** “Add a location”: whether the book still has that digest, so {@code node} is now in its {@code locations}. */
    boolean addLocation(int bookId, String sha256, String node);
}
