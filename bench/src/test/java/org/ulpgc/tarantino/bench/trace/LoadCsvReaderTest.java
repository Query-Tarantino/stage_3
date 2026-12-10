package org.ulpgc.tarantino.bench.trace;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.io.FilterInputStream;
import java.io.FilterReader;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.StringReader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LoadCsvReaderTest {

    private static final String B1_HEADER =
            "instant,path,status,latency_us,request_id,worker,node,index_version,computed_by,error_kind";

    private final LoadCsvReader reader = new LoadCsvReader();

    @Test
    void readsValidPlainCsvFileWithAllErrorKindsAndStreamsRecords(@TempDir Path tempDir) throws IOException {
        Path csvFile = tempDir.resolve("trial1-steady.csv");
        String content = B1_HEADER + "\n"
                + "2026-12-08T10:00:00.100Z,/documents/love,200,12450,req-001,w1,node-a,42,local,none\n"
                + "2026-12-08T10:00:00.250Z,/search?q=whale,503,8300,req-002,w2,node-b,42,grid,http_error\n"
                + "2026-12-08T10:00:00.400Z,/documents/pride,,2000100,,,, , ,timeout\n"
                + "2026-12-08T10:00:00.550Z,/documents/ocean,,,req-004,,,, ,connection_error\n";
        Files.writeString(csvFile, content, StandardCharsets.UTF_8);

        List<LoadObservation> streamed = new ArrayList<>();
        long count = reader.readFile(csvFile, streamed::add);
        List<LoadObservation> collected = reader.readFile(csvFile);

        assertEquals(4L, count);
        assertEquals(streamed, collected);

        assertEquals(
                new LoadObservation(
                        Instant.parse("2026-12-08T10:00:00.100Z"),
                        "/documents/love",
                        OptionalInt.of(200),
                        OptionalLong.of(12450L),
                        Optional.of("req-001"),
                        Optional.of("w1"),
                        Optional.of("node-a"),
                        LoadObservation.ErrorKind.NONE),
                streamed.get(0));

        assertEquals(
                new LoadObservation(
                        Instant.parse("2026-12-08T10:00:00.250Z"),
                        "/search?q=whale",
                        OptionalInt.of(503),
                        OptionalLong.of(8300L),
                        Optional.of("req-002"),
                        Optional.of("w2"),
                        Optional.of("node-b"),
                        LoadObservation.ErrorKind.HTTP_ERROR),
                streamed.get(1));

        assertEquals(
                new LoadObservation(
                        Instant.parse("2026-12-08T10:00:00.400Z"),
                        "/documents/pride",
                        OptionalInt.empty(),
                        OptionalLong.of(2_000_100L),
                        Optional.empty(),
                        Optional.empty(),
                        Optional.empty(),
                        LoadObservation.ErrorKind.TIMEOUT),
                streamed.get(2));

        assertEquals(
                new LoadObservation(
                        Instant.parse("2026-12-08T10:00:00.550Z"),
                        "/documents/ocean",
                        OptionalInt.empty(),
                        OptionalLong.empty(),
                        Optional.of("req-004"),
                        Optional.empty(),
                        Optional.empty(),
                        LoadObservation.ErrorKind.CONNECTION_ERROR),
                streamed.get(3));
    }

    @Test
    void readsValidGzipCompressedCsvFile(@TempDir Path tempDir) throws IOException {
        Path gzFile = tempDir.resolve("trial1-fault.csv.gz");
        String content = B1_HEADER + "\n"
                + "2026-12-08T10:01:00.000Z,/documents/sherlock,200,9500,req-gz-1,w3,node-c,7,grid,none\n"
                + "2026-12-08T10:01:00.100Z,/documents/holmes,502,1500,req-gz-2,w3,node-c,7,grid,http_error";
        writeGzip(gzFile, content);

        List<LoadObservation> fromFile = reader.readFile(gzFile);
        List<LoadObservation> fromStream = reader.read(Files.newInputStream(gzFile), true);
        Path upperGzFile = tempDir.resolve("TRIAL1-FAULT.CSV.GZ");
        writeGzip(upperGzFile, content);
        List<LoadObservation> fromUpperGzFile = reader.readFile(upperGzFile);

        assertEquals(2, fromFile.size());
        assertEquals(fromFile, fromStream);
        assertEquals(fromFile, fromUpperGzFile);
        assertEquals(Instant.parse("2026-12-08T10:01:00.000Z"), fromFile.get(0).instant());
        assertEquals("req-gz-1", fromFile.get(0).requestId().orElseThrow());
        assertEquals(LoadObservation.ErrorKind.HTTP_ERROR, fromFile.get(1).errorKind());
        assertEquals(OptionalInt.of(502), fromFile.get(1).status());
    }

    @Test
    void resolvesFieldsByHeaderNameWhenColumnsAreReorderedOrOptionalColumnsAreOmitted() throws IOException {
        String reorderedWithExtra = """
                error_kind,extra_col,latency_us,node,path,status,instant
                none,ignored-value,4200,node-z,/documents/whale,200,2026-12-08T10:02:00.000Z
                timeout,another-ignored,1500000,,/documents/star,,2026-12-08T10:02:00.500Z
                """;

        List<LoadObservation> observations = reader.read(new StringReader(reorderedWithExtra));

        assertEquals(2, observations.size());
        assertEquals(
                new LoadObservation(
                        Instant.parse("2026-12-08T10:02:00.000Z"),
                        "/documents/whale",
                        OptionalInt.of(200),
                        OptionalLong.of(4200L),
                        Optional.empty(),
                        Optional.empty(),
                        Optional.of("node-z"),
                        LoadObservation.ErrorKind.NONE),
                observations.get(0));
        assertEquals(
                new LoadObservation(
                        Instant.parse("2026-12-08T10:02:00.500Z"),
                        "/documents/star",
                        OptionalInt.empty(),
                        OptionalLong.of(1_500_000L),
                        Optional.empty(),
                        Optional.empty(),
                        Optional.empty(),
                        LoadObservation.ErrorKind.TIMEOUT),
                observations.get(1));
    }

    @Test
    void handlesRfc4180QuotingEscapedQuotesEmbeddedNewlinesBomAndCrlf() throws IOException {
        String csv = "\uFEFF"
                + "\"instant\",\"path\",\"status\",\"latency_us\",\"request_id\",\"worker\",\"node\",\"error_kind\"\r\n"
                + "2026-12-08T10:03:00.000Z,\"/search?q=a,b&title=\"\"Moby\"\"\",200,0,\"req,\"\"1\"\"\",\"w-café\",\"node\n1\",none\r\n"
                + "2026-12-08T10:03:00.100Z,\"/search?q=line1\r\nline2\",500,50,req-2,w2,\"node-2\",HTTP_ERROR\r\n";

        List<LoadObservation> observations = reader.read(new StringReader(csv));

        assertEquals(2, observations.size());
        LoadObservation first = observations.get(0);
        assertEquals("/search?q=a,b&title=\"Moby\"", first.path());
        assertEquals(OptionalLong.of(0L), first.latencyMicros());
        assertEquals(Optional.of("req,\"1\""), first.requestId());
        assertEquals(Optional.of("w-café"), first.worker());
        assertEquals(Optional.of("node\n1"), first.node());

        LoadObservation second = observations.get(1);
        assertEquals("/search?q=line1\r\nline2", second.path());
        assertEquals(OptionalInt.of(500), second.status());
        assertEquals(LoadObservation.ErrorKind.HTTP_ERROR, second.errorKind());
    }

    @Test
    void preservesEmptyOptionalValuesIncludingTrailingEmptyField() throws IOException {
        String csv = "instant,path,status,latency_us,error_kind,request_id,worker,node\n"
                + "2026-12-08T10:04:00.000Z,/documents/test,,,timeout,,,\n"
                + "2026-12-08T10:04:00.100Z,/documents/test,200,120,none,   , ,";

        List<LoadObservation> observations = reader.read(new StringReader(csv));

        assertEquals(2, observations.size());
        LoadObservation first = observations.get(0);
        assertEquals(OptionalInt.empty(), first.status());
        assertEquals(OptionalLong.empty(), first.latencyMicros());
        assertEquals(Optional.empty(), first.requestId());
        assertEquals(Optional.empty(), first.worker());
        assertEquals(Optional.empty(), first.node());

        LoadObservation second = observations.get(1);
        assertEquals(OptionalInt.of(200), second.status());
        assertEquals(OptionalLong.of(120L), second.latencyMicros());
        assertEquals(Optional.empty(), second.requestId());
        assertEquals(Optional.empty(), second.worker());
        assertEquals(Optional.empty(), second.node());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "path,status,latency_us,error_kind",
            "instant,status,latency_us,error_kind",
            "instant,path,latency_us,error_kind",
            "instant,path,status,error_kind",
            "instant,path,status,latency_us"
    })
    void rejectsHeaderMissingAnyMandatoryColumn(String headerWithoutOneRequiredColumn) {
        IllegalArgumentException error = assertThrows(
                IllegalArgumentException.class,
                () -> reader.read(new StringReader(headerWithoutOneRequiredColumn + "\n")));

        assertTrue(error.getMessage().contains("missing mandatory columns"));
    }

    @Test
    void rejectsDuplicateOrBlankHeaderColumns() {
        IllegalArgumentException duplicate = assertThrows(
                IllegalArgumentException.class,
                () -> reader.read(new StringReader("instant,path,status,latency_us,error_kind,path\n")));
        assertTrue(duplicate.getMessage().contains("duplicate column 'path'"));

        IllegalArgumentException blank = assertThrows(
                IllegalArgumentException.class,
                () -> reader.read(new StringReader("instant,path, ,status,latency_us,error_kind\n")));
        assertTrue(blank.getMessage().contains("column 3"));
        assertTrue(blank.getMessage().contains("blank column name"));
    }

    @Test
    void rejectsInvalidNumericTemporalAndDomainValuesWithRowAndColumnContext() {
        assertRowError(
                "2026-12-08T10:05:00.000Z,/documents/a,abc,100,none",
                "Row 2",
                "status");
        assertRowError(
                "2026-12-08T10:05:00.000Z,/documents/a,99,100,http_error",
                "Row 2",
                "status");
        assertRowError(
                "2026-12-08T10:05:00.000Z,/documents/a,600,100,http_error",
                "Row 2",
                "status");
        assertRowError(
                "2026-12-08T10:05:00.000Z,/documents/a,200,not-a-number,none",
                "Row 2",
                "latency_us");
        assertRowError(
                "2026-12-08T10:05:00.000Z,/documents/a,200,-1,none",
                "Row 2",
                "latency_us");
        assertRowError(
                "not-an-instant,/documents/a,200,100,none",
                "Row 2",
                "instant");
        assertRowError(
                ",/documents/a,200,100,none",
                "Row 2",
                "instant");
        assertRowError(
                "2026-12-08T10:05:00.000Z,   ,200,100,none",
                "Row 2",
                "path");
        assertRowError(
                "2026-12-08T10:05:00.000Z,/documents/a,200,100,unexpected_kind",
                "Row 2",
                "error_kind");
        assertRowError(
                "2026-12-08T10:05:00.000Z,/documents/a,200,100,",
                "Row 2",
                "error_kind");
        assertRowError(
                "2026-12-08T10:05:00.000Z,/documents/a,503,100,none",
                "Row 2",
                "HTTP status 200");
        assertRowError(
                "2026-12-08T10:05:00.000Z,/documents/a,200,100,http_error",
                "Row 2",
                "non-200 HTTP status");
    }

    @Test
    void rejectsMalformedRowsWithRowContext() {
        String header = "instant,path,status,latency_us,error_kind\n";

        IllegalArgumentException tooFew = assertThrows(
                IllegalArgumentException.class,
                () -> reader.read(new StringReader(header + "2026-12-08T10:06:00Z,/documents/a,200,100\n")));
        assertTrue(tooFew.getMessage().contains("Row 2"));
        assertTrue(tooFew.getMessage().contains("expected 5 columns, found 4"));

        IllegalArgumentException tooMany = assertThrows(
                IllegalArgumentException.class,
                () -> reader.read(new StringReader(header + "2026-12-08T10:06:00Z,/documents/a,200,100,none,extra\n")));
        assertTrue(tooMany.getMessage().contains("Row 2"));
        assertTrue(tooMany.getMessage().contains("expected 5 columns, found 6"));

        IllegalArgumentException unclosedQuote = assertThrows(
                IllegalArgumentException.class,
                () -> reader.read(new StringReader(header + "2026-12-08T10:06:00Z,\"/documents/a,200,100,none")));
        assertTrue(unclosedQuote.getMessage().contains("Row 2"));
        assertTrue(unclosedQuote.getMessage().contains("unclosed quoted field"));

        IllegalArgumentException quoteInUnquoted = assertThrows(
                IllegalArgumentException.class,
                () -> reader.read(new StringReader(header + "2026-12-08T10:06:00Z,/doc\"a,200,100,none\n")));
        assertTrue(quoteInUnquoted.getMessage().contains("Row 2"));
        assertTrue(quoteInUnquoted.getMessage().contains("unexpected quote"));

        IllegalArgumentException trailingAfterQuote = assertThrows(
                IllegalArgumentException.class,
                () -> reader.read(new StringReader(header + "2026-12-08T10:06:00Z,\"/documents/a\"junk,200,100,none\n")));
        assertTrue(trailingAfterQuote.getMessage().contains("Row 2"));
        assertTrue(trailingAfterQuote.getMessage().contains("after closing quote"));

        IllegalArgumentException blankLine = assertThrows(
                IllegalArgumentException.class,
                () -> reader.read(new StringReader(
                        header
                                + "2026-12-08T10:06:00Z,/documents/a,200,100,none\n"
                                + "\n")));
        assertTrue(blankLine.getMessage().contains("Row 3"));
    }

    @Test
    void handlesEmptyInputAndHeaderOnlyInput(@TempDir Path tempDir) throws IOException {
        IllegalArgumentException emptyReader = assertThrows(
                IllegalArgumentException.class,
                () -> reader.read(new StringReader("")));
        assertTrue(emptyReader.getMessage().contains("empty"));

        IllegalArgumentException bomOnlyReader = assertThrows(
                IllegalArgumentException.class,
                () -> reader.read(new StringReader("\uFEFF")));
        assertTrue(bomOnlyReader.getMessage().contains("empty"));

        Path emptyGzip = tempDir.resolve("empty.csv.gz");
        writeGzip(emptyGzip, "");
        IllegalArgumentException emptyGzError = assertThrows(
                IllegalArgumentException.class,
                () -> reader.readFile(emptyGzip));
        assertTrue(emptyGzError.getMessage().contains("empty"));

        List<LoadObservation> headerOnly = reader.read(new StringReader(B1_HEADER + "\n"));
        assertEquals(List.of(), headerOnly);

        long headerOnlyCount = reader.read(new StringReader(B1_HEADER), observation -> {
            throw new AssertionError("No observations expected for header-only CSV");
        });
        assertEquals(0L, headerOnlyCount);
    }

    @Test
    void closesStreamsAndReadersOnNormalCompletionCsvErrorAndCorruptGzip() throws IOException {
        String validCsv = "instant,path,status,latency_us,error_kind\n"
                + "2026-12-08T10:07:00Z,/documents/ok,200,500,none\n";
        String invalidCsv = "instant,path,status,latency_us,error_kind\n"
                + "2026-12-08T10:07:00Z,/documents/bad,not-int,500,none\n";

        TrackingReader okReader = new TrackingReader(new StringReader(validCsv));
        assertEquals(1, reader.read(okReader).size());
        assertTrue(okReader.isClosed());

        TrackingReader failingReader = new TrackingReader(new StringReader(invalidCsv));
        assertThrows(IllegalArgumentException.class, () -> reader.read(failingReader));
        assertTrue(failingReader.isClosed());

        TrackingInputStream okStream = new TrackingInputStream(validCsv.getBytes(StandardCharsets.UTF_8));
        assertEquals(1, reader.read(okStream, false).size());
        assertTrue(okStream.isClosed());

        TrackingInputStream failingStream = new TrackingInputStream(invalidCsv.getBytes(StandardCharsets.UTF_8));
        assertThrows(IllegalArgumentException.class, () -> reader.read(failingStream, false));
        assertTrue(failingStream.isClosed());

        TrackingInputStream corruptGzipStream = new TrackingInputStream(new byte[]{0x01, 0x02, 0x03, 0x04});
        assertThrows(IOException.class, () -> reader.read(corruptGzipStream, true));
        assertTrue(corruptGzipStream.isClosed());
    }

    private void assertRowError(String row, String expectedRowFragment, String expectedDetailFragment) {
        String csv = "instant,path,status,latency_us,error_kind\n" + row + "\n";
        IllegalArgumentException error = assertThrows(
                IllegalArgumentException.class,
                () -> reader.read(new StringReader(csv)));
        assertTrue(
                error.getMessage().contains(expectedRowFragment),
                () -> "Expected '" + expectedRowFragment + "' in: " + error.getMessage());
        assertTrue(
                error.getMessage().contains(expectedDetailFragment),
                () -> "Expected '" + expectedDetailFragment + "' in: " + error.getMessage());
    }

    @Test
    void readsFaultLoadSchemaWithSequenceEmptyErrorKindSaturatedAndCancelledRows() throws IOException {
        String csv = """
                sequence,scheduled_at,started_at,completed_at,path,kind,status,latency_us,request_id,worker,node,index_version,error_kind,probe
                1,2026-12-08T10:00:00.000Z,2026-12-08T10:00:00.002Z,2026-12-08T10:00:00.014Z,/documents/sherlock,query,200,12000,req-1,n1-w1,n1,v3,,
                2,2026-12-08T10:00:00.020Z,2026-12-08T10:00:00.021Z,2026-12-08T10:00:00.030Z,/documents/watson,probe,503,9000,req-2,n2-w1,n2,v3,http_error,
                3,2026-12-08T10:00:00.040Z,,2026-12-08T10:00:00.040Z,/documents/holmes,query,,,,,,,saturated,
                4,2026-12-08T10:00:00.060Z,,2026-12-08T10:00:00.061Z,/documents/moriarty,probe,,,,,,,cancelled,
                5,2026-12-08T10:00:00.080Z,2026-12-08T10:00:00.081Z,2026-12-08T10:00:00.095Z,/documents/irene,probe,200,14000,req-5,n1-w1,n1,v3,,ok
                """;

        List<LoadObservation> rows = reader.read(new StringReader(csv));

        assertEquals(5, rows.size());
        assertEquals(Instant.parse("2026-12-08T10:00:00.002Z"), rows.get(0).instant());
        assertTrue(rows.get(0).isSuccess());
        assertFalse(rows.get(0).isFailed());

        assertTrue(rows.get(1).isHttpError());
        assertTrue(rows.get(1).isFailed());

        assertEquals(Instant.parse("2026-12-08T10:00:00.040Z"), rows.get(2).instant());
        assertEquals(LoadObservation.ErrorKind.SATURATED, rows.get(2).errorKind());
        assertFalse(rows.get(2).isSuccess());
        assertFalse(rows.get(2).isFailed());

        assertEquals(Instant.parse("2026-12-08T10:00:00.060Z"), rows.get(3).instant());
        assertEquals(LoadObservation.ErrorKind.CANCELLED, rows.get(3).errorKind());
        assertFalse(rows.get(3).isSuccess());
        assertFalse(rows.get(3).isFailed());

        assertTrue(rows.get(4).isSuccess());
    }

    private static void writeGzip(Path path, String content) throws IOException {
        try (Writer writer = new OutputStreamWriter(new GZIPOutputStream(Files.newOutputStream(path)), StandardCharsets.UTF_8)) {
            writer.write(content);
        }
    }

    private static final class TrackingInputStream extends FilterInputStream {

        private final AtomicBoolean closed = new AtomicBoolean(false);

        TrackingInputStream(byte[] bytes) {
            super(new ByteArrayInputStream(bytes));
        }

        @Override
        public void close() throws IOException {
            closed.set(true);
            super.close();
        }

        boolean isClosed() {
            return closed.get();
        }
    }

    private static final class TrackingReader extends FilterReader {

        private final AtomicBoolean closed = new AtomicBoolean(false);

        TrackingReader(Reader delegate) {
            super(delegate);
        }

        @Override
        public void close() throws IOException {
            closed.set(true);
            super.close();
        }

        boolean isClosed() {
            return closed.get();
        }
    }
}
