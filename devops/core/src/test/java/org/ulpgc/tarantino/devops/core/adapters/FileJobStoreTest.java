package org.ulpgc.tarantino.devops.core.adapters;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.devops.core.model.Job;
import org.ulpgc.tarantino.devops.core.model.OperationName;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class FileJobStoreTest {

    private static final String JOB_ID = "6f1c1a7e-0000-4000-8000-000000000002";

    @TempDir
    Path home;

    @Test
    void readsBackAJobAndItsLogFromAnyByte() {
        FileJobStore store = new FileJobStore(home);
        Job job = Job.started(JOB_ID, OperationName.parse("integration-test.e2e"), List.of("grid"), "B", Instant.parse("2026-12-10T12:00:00Z"));

        store.save(job);
        store.append(JOB_ID, "first");
        store.append(JOB_ID, "second");

        assertEquals(job, new FileJobStore(home).find(JOB_ID).orElseThrow());
        assertEquals(List.of(job), store.all());
        String log = store.log(JOB_ID, 0);
        assertEquals("second" + System.lineSeparator(), store.log(JOB_ID, ("first" + System.lineSeparator()).length()));
        assertEquals("", store.log(JOB_ID, log.length() + 10));
    }

    @Test
    void refusesAJobIdThatIsNotAUuid() {
        assertThrows(IllegalArgumentException.class, () -> new FileJobStore(home).find("../machine.json"));
    }
}
