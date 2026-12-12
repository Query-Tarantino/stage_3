package org.ulpgc.tarantino.control.ports;

import java.util.List;

/** The order of SPEC §4.6 in which a book's copies go to nodes, the same one the crawler follows. */
@FunctionalInterface
public interface PlacementOrder {

    List<String> order(int bookId, List<String> nodes);
}
