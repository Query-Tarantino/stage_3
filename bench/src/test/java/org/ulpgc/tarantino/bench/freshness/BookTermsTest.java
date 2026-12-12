package org.ulpgc.tarantino.bench.freshness;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.IntPredicate;
import java.util.function.IntUnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BookTermsTest {

    @TempDir
    Path workload;

    @Test
    void takesTheFirstThirtyBooksOfTrancheTwoWhoseTermIsInAtMostAHundredBooks() throws IOException {
        List<Integer> tranche = IntStream.rangeClosed(1, 40).boxed().toList();
        write(tranche, bookId -> bookId % 5 == 0 ? 101 : 100, bookId -> true);

        List<FreshnessBook> books = BookTerms.select(workload);

        List<Integer> expected = tranche.stream().filter(bookId -> bookId % 5 != 0).limit(BookTerms.BOOKS).toList();
        assertEquals(expected, books.stream().map(FreshnessBook::bookId).toList());
        assertEquals("term1", books.getFirst().term());
    }

    @Test
    void failsWhenFewerThanThirtyBooksQualify() throws IOException {
        write(IntStream.rangeClosed(1, 31).boxed().toList(), bookId -> bookId < 3 ? 500 : 2, bookId -> true);

        assertThrows(IllegalStateException.class, () -> BookTerms.select(workload));
    }

    @Test
    void failsWhenABookOfTheTrancheHasNoTermInsteadOfSkippingIt() throws IOException {
        write(IntStream.rangeClosed(1, 40).boxed().toList(), bookId -> 2, bookId -> bookId != 7);

        assertThrows(IllegalStateException.class, () -> BookTerms.select(workload));
    }

    private void write(List<Integer> tranche, IntUnaryOperator booksWithTerm,
                       IntPredicate hasTerm) throws IOException {
        Files.write(workload.resolve(BookTerms.TRANCHE_2), tranche.stream().map(bookId -> bookId + "\r").toList());
        Files.createDirectories(workload.resolve(BookTerms.BOOK_TERMS).getParent());
        String terms = tranche.stream()
                .filter(hasTerm::test)
                .map(bookId -> "\"" + bookId + "\": {\"term\": \"term" + bookId + "\", \"books\": " + booksWithTerm.applyAsInt(bookId) + "}")
                .collect(Collectors.joining(", ", "{", "}"));
        Files.writeString(workload.resolve(BookTerms.BOOK_TERMS), terms);
    }
}
