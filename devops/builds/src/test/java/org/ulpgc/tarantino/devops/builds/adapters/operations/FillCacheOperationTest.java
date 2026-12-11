package org.ulpgc.tarantino.devops.builds.adapters.operations;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FillCacheOperationTest {

    @Test
    void readsItsFlagsAndRefusesAnythingElse() {
        assertEquals(new FillCacheOperation.Flags("workload/book_ids.txt", Optional.of(2800), 16), FillCacheOperation.Flags.parse(List.of()).orElseThrow());
        assertEquals(new FillCacheOperation.Flags("workload/sample_ids.txt", Optional.empty(), 4),
                FillCacheOperation.Flags.parse(List.of("--candidates", "workload/sample_ids.txt", "--books", "all", "--parallel", "4")).orElseThrow());
        assertTrue(FillCacheOperation.Flags.parse(List.of("--books", "0")).isEmpty());
        assertTrue(FillCacheOperation.Flags.parse(List.of("--source", "rsync")).isEmpty());
        assertTrue(FillCacheOperation.Flags.parse(List.of("--books")).isEmpty());
    }
}
