package org.ulpgc.tarantino.bench.faultload;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * Typed semantic validation outcome of a probe HTTP 200 response against {@link ExpectedProbe} (SPEC §8.4).
 *
 * <p>Non-200 HTTP responses, timeouts, connection errors, saturation drops and cancellations use
 * {@link Status#NOT_APPLICABLE} because SPEC §8.4 defines {@code incorrect_responses} strictly over HTTP 200 probe
 * answers whose {@code total} or ordered {@code book_id}s differ from {@code workload/expected/probes.json}.</p>
 */
public record ProbeValidationResult(
        Status status,
        OptionalInt actualTotal,
        Optional<List<Integer>> actualBookIds,
        Optional<String> detail) {

    private static final ProbeValidationResult NOT_APPLICABLE_INSTANCE =
            new ProbeValidationResult(Status.NOT_APPLICABLE, OptionalInt.empty(), Optional.empty(), Optional.empty());

    /** Semantic comparison status of a probe answer. */
    public enum Status {
        NOT_APPLICABLE,
        VALID,
        INCORRECT_TOTAL,
        INCORRECT_BOOK_IDS,
        INCORRECT_TOTAL_AND_BOOK_IDS,
        INVALID_BODY
    }

    public ProbeValidationResult {
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(actualTotal, "actualTotal must not be null");
        Objects.requireNonNull(actualBookIds, "actualBookIds must not be null");
        Objects.requireNonNull(detail, "detail must not be null");
        actualBookIds = actualBookIds.map(List::copyOf);
    }

    /** Returns {@link Status#NOT_APPLICABLE} for normal queries or non-200 probe outcomes. */
    public static ProbeValidationResult notApplicable() {
        return NOT_APPLICABLE_INSTANCE;
    }

    /** Creates a {@link Status#VALID} result matching expected {@code total} and ordered {@code book_ids}. */
    public static ProbeValidationResult valid(int actualTotal, List<Integer> actualBookIds) {
        return new ProbeValidationResult(
                Status.VALID, OptionalInt.of(actualTotal), Optional.of(actualBookIds), Optional.empty());
    }

    /** Creates an incorrect result with parsed {@code actualTotal} and {@code actualBookIds}. */
    public static ProbeValidationResult mismatch(
            Status status, int actualTotal, List<Integer> actualBookIds, String detail) {
        if (status != Status.INCORRECT_TOTAL
                && status != Status.INCORRECT_BOOK_IDS
                && status != Status.INCORRECT_TOTAL_AND_BOOK_IDS) {
            throw new IllegalArgumentException("Expected a mismatch status, got: " + status);
        }
        return new ProbeValidationResult(
                status, OptionalInt.of(actualTotal), Optional.of(actualBookIds), Optional.of(detail));
    }

    /** Creates an {@link Status#INVALID_BODY} result for an HTTP 200 probe whose JSON body could not be validated. */
    public static ProbeValidationResult invalidBody(String detail) {
        return new ProbeValidationResult(
                Status.INVALID_BODY, OptionalInt.empty(), Optional.empty(), Optional.of(detail));
    }

    /** {@code true} when a probe HTTP 200 response was validated and matched the expected answer exactly. */
    public boolean isValid() {
        return status == Status.VALID;
    }

    /** {@code true} when a probe HTTP 200 response failed semantic validation (counts toward {@code incorrect_responses}). */
    public boolean isIncorrect() {
        return status == Status.INCORRECT_TOTAL
                || status == Status.INCORRECT_BOOK_IDS
                || status == Status.INCORRECT_TOTAL_AND_BOOK_IDS
                || status == Status.INVALID_BODY;
    }

    /** {@code true} when semantic probe validation was performed (an HTTP 200 probe response). */
    public boolean isApplicable() {
        return status != Status.NOT_APPLICABLE;
    }
}
