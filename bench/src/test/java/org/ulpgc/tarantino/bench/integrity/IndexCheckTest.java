package org.ulpgc.tarantino.bench.integrity;

import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.bench.integrity.IndexReport.BookNotServed;
import org.ulpgc.tarantino.bench.integrity.IndexReport.InstanceTotals;
import org.ulpgc.tarantino.common.config.IndexDesign;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IndexCheckTest {

    private static final String VERSION = "g1-b28-3f2a9c1e";
    private static final String OLDER_VERSION = "g1-b27-0d41e9a2";
    private static final PublishedTotals PUBLISHED = new PublishedTotals(2_809_440, 18_204_881, 2_800);

    @Test
    void inDesignLocalEveryReadyInstanceHoldsWhatWasPublished() {
        IndexReport report = new IndexCheck(IndexDesign.LOCAL, VERSION, PUBLISHED).check(List.of(
                instance("n1-w1", true, VERSION, PUBLISHED),
                instance("n2-w1", true, OLDER_VERSION, new PublishedTotals(2_700_000, 17_500_000, 2_700)),
                instance("n3-w1", false, null, null)), List.of(new BookNotServed("n2-w1", 1342)));

        assertEquals(List.of("n3-w1"), report.notReady());
        assertEquals(List.of("n2-w1"), report.stale());
        assertEquals(List.of(new InstanceTotals("n2-w1", new PublishedTotals(2_700_000, 17_500_000, 2_700))), report.countsDiffer());
        assertEquals(List.of(new BookNotServed("n2-w1", 1342)), report.booksNotServed());
        assertNull(report.gridTotals());
    }

    @Test
    void inDesignGridTheMembersOwnedCountsAddUpOnceEveryMemberIsOnTheVersion() {
        IndexReport report = new IndexCheck(IndexDesign.GRID, VERSION, PUBLISHED).check(List.of(
                instance("n1-w1", true, VERSION, new PublishedTotals(1_400_000, 9_000_000, 1_400)),
                instance("n2-w1", true, VERSION, new PublishedTotals(1_409_440, 9_204_881, 1_400))), List.of());

        assertTrue(report.gridMembersAgree());
        assertEquals(PUBLISHED, report.gridTotals());
        assertEquals(List.of(), report.countsDiffer());
    }

    @Test
    void inDesignGridNothingIsAddedWhileAMemberIsOnAnotherVersion() {
        IndexReport report = new IndexCheck(IndexDesign.GRID, VERSION, PUBLISHED).check(List.of(
                instance("n1-w1", true, VERSION, PUBLISHED),
                instance("n2-w1", false, null, null)), List.of());

        assertFalse(report.gridMembersAgree());
        assertNull(report.gridTotals());
    }

    private static InstanceIndex instance(String workerId, boolean ready, String version, PublishedTotals totals) {
        return new InstanceIndex(workerId, ready, Optional.ofNullable(version), Optional.ofNullable(totals));
    }
}
