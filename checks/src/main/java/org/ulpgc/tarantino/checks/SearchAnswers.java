package org.ulpgc.tarantino.checks;

import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;

import static java.net.HttpURLConnection.HTTP_OK;
import static org.ulpgc.tarantino.checks.ApiNames.FILTERS;
import static org.ulpgc.tarantino.checks.ApiNames.LIMIT;
import static org.ulpgc.tarantino.checks.ApiNames.RESULTS;
import static org.ulpgc.tarantino.checks.ApiNames.TOTAL;
import static org.ulpgc.tarantino.checks.CheckAssertions.assertEquals;
import static org.ulpgc.tarantino.checks.CheckAssertions.assertStatus;
import static org.ulpgc.tarantino.checks.CheckAssertions.assertTrue;
import static org.ulpgc.tarantino.checks.SampleBooks.PRIDE_AND_PREJUDICE;

/** The {@code 200} answer of a {@code GET /search} on the front-end port (SPEC §6.3), and what the search checks expect of it. */
final class SearchAnswers {

    /** The largest page of {@code GET /search} (SPEC §6.3), so a book's presence does not hang on the corpus's size. */
    private static final int WIDEST_PAGE = 100;

    private final CheckedClient client;
    private final String frontEndUrl;

    SearchAnswers(CheckedClient client, String frontEndUrl) {
        this.client = client;
        this.frontEndUrl = frontEndUrl;
    }

    JsonNode answer(String path) throws IOException, InterruptedException {
        CheckedClient.Response response = client.get(frontEndUrl + path);
        assertStatus(HTTP_OK, response, "GET " + path);
        return response.json();
    }

    JsonNode findsPrideAndPrejudice(String path) throws IOException, InterruptedException {
        return finds(path, PRIDE_AND_PREJUDICE);
    }

    /**
     * The answer of {@code path} on its widest page, which finds {@code bookId}: on the whole corpus a book that matches
     * can rank below the default 20, which only {@code checks equivalence} compares with the expected ranking.
     */
    JsonNode finds(String path, int bookId) throws IOException, InterruptedException {
        JsonNode answer = answer(path + "&" + LIMIT + "=" + WIDEST_PAGE);
        assertTrue(answer.get(TOTAL).asInt() >= 1, path + " finds at least one book");
        assertTrue(SearchResults.containsBook(answer.get(RESULTS), bookId), path + " finds book " + bookId);
        return answer;
    }

    JsonNode findsNothing(String path) throws IOException, InterruptedException {
        JsonNode answer = answer(path);
        assertEquals(0, answer.get(TOTAL).asInt(), "the total of " + path);
        assertEquals(0, answer.get(RESULTS).size(), "the results of " + path);
        return answer;
    }

    static void assertFilter(String path, JsonNode answer, String filter, String expected) {
        assertEquals(expected, answer.get(FILTERS).get(filter).asText(), "the " + filter + " filter of " + path);
    }
}
