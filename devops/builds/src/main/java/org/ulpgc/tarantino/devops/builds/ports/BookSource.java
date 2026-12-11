package org.ulpgc.tarantino.devops.builds.ports;

import java.io.IOException;
import java.util.Optional;

/** Where the corpus comes from: a book's text, empty when the collection has no such book. */
public interface BookSource {

    /** @throws IOException when the book could not be read now and may be read on a later run */
    Optional<byte[]> text(int bookId) throws IOException, InterruptedException;
}
