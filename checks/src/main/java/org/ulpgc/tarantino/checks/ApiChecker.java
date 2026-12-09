package org.ulpgc.tarantino.checks;

import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.common.terms.Tokenizer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * The executable checks of the Stage 3 HTTP API (SPEC §6) against the running deployment, over the 20 books of
 * {@code workload/sample_ids.txt} and {@code checks/expected.json}.
 */
public class ApiChecker {

    private static final Logger LOGGER = LoggerFactory.getLogger(ApiChecker.class);

    private final HealthChecks health;
    private final EntryPortChecks entryPorts;
    private final OperationalChecks operational;
    private final SampleIngestion ingestion;
    private final SnapshotRefreshWait snapshots;
    private final BookChecks books;
    private final SearchValidationChecks searchValidation;
    private final SearchChecks searches;
    private final SearchPageChecks pages;
    private final ExpectedAnswers expectedAnswers;
    private final ExpectedAnswersWriter expectedAnswersWriter;

    public ApiChecker(CheckedClient client, String publicUrl, String operationalUrl, Tokenizer tokenizer) {
        this(client, publicUrl, operationalUrl, tokenizer, NodeInventory.findDefault(), Optional.empty());
    }

    ApiChecker(
            CheckedClient client,
            String publicUrl,
            String operationalUrl,
            Tokenizer tokenizer,
            Optional<NodeInventory> inventory,
            Optional<InsideCompose> insideCompose) {
        String publicPort = withoutTrailingSlash(publicUrl);
        String operationalPort = withoutTrailingSlash(operationalUrl);
        ProblemChecks problems = new ProblemChecks(client);
        SearchAnswers answers = new SearchAnswers(client, publicPort);
        SearchTerms terms = new SearchTerms(tokenizer);
        this.health = new HealthChecks(client, operationalPort, inventory, insideCompose);
        this.entryPorts = new EntryPortChecks(client, publicPort, operationalPort);
        this.operational = new OperationalChecks(client, problems, operationalPort);
        this.ingestion = new SampleIngestion(client, operationalPort);
        this.snapshots = new SnapshotRefreshWait(client, publicPort);
        this.books = new BookChecks(client, problems, publicPort);
        this.searchValidation = new SearchValidationChecks(problems, publicPort);
        this.searches = new SearchChecks(client, answers, terms, publicPort);
        this.pages = new SearchPageChecks(answers);
        this.expectedAnswers = new ExpectedAnswers(client, publicPort);
        this.expectedAnswersWriter = new ExpectedAnswersWriter(client, terms, publicPort);
    }

    public void checkAll(List<Integer> sampleIds, Path expectedPath) throws IOException, InterruptedException {
        if (!Files.exists(expectedPath)) {
            throw new AssertionError("Expected answers file not found at " + expectedPath);
        }
        LOGGER.info("Starting Stage 3 API conformance checks");
        health.check();
        entryPorts.check();
        operational.checkStatusPages();
        publishAndWaitUntilServed(sampleIds);
        operational.checkBookStatus();
        operational.checkIdempotency(sampleIds);
        List<JsonNode> sampleBooks = books.check(sampleIds);
        searches.checkFilters();
        searchValidation.check();
        searches.check(sampleBooks);
        searches.checkPublicDocumentsAndHeaders();
        pages.check();
        expectedAnswers.check(expectedPath);
        LOGGER.info("All API conformance checks passed successfully");
    }

    public void generateExpected(List<Integer> sampleIds, Path expectedPath) throws IOException, InterruptedException {
        publishAndWaitUntilServed(sampleIds);
        expectedAnswersWriter.write(sampleIds, expectedPath);
    }

    private void publishAndWaitUntilServed(List<Integer> sampleIds) throws IOException, InterruptedException {
        ingestion.publish(sampleIds);
        snapshots.waitUntilServed(sampleIds);
    }

    private static String withoutTrailingSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
