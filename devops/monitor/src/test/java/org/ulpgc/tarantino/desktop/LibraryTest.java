package org.ulpgc.tarantino.desktop;

import com.sun.net.httpserver.HttpServer;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.common.config.IndexDesign;
import org.ulpgc.tarantino.common.datalake.*;
import org.ulpgc.tarantino.common.json.TarantinoJson;
import org.ulpgc.tarantino.common.mongo.*;

import java.net.*;
import java.nio.file.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.ulpgc.tarantino.common.mongo.MongoFields.*;

class LibraryTest {
    @RegisterExtension final TemporaryMongoDatabase mongo = new TemporaryMongoDatabase();
    @TempDir Path home;

    @Test void downloadedBookSurvivesCorruptAndUnreachableReplicasAndReportsLossOfLastCopy() throws Exception {
        String source = System.getProperty("tarantino.test.book");
        BookText book = source == null ? new BookText(1342,"Title: Pride and Prejudice\nAuthor: Jane Austen\nLanguage: English",
            "A first paragraph.\n\n    An indented verse.\n<script>text only</script>") :
            GutenbergText.split(1342,Files.readString(Path.of(source))).orElseThrow();
        String hash = DocumentDigest.of(book.header(),book.body());
        var db = MongoDatabases.database(mongo.uri());
        new IndexState(db).createPointer(IndexDesign.LOCAL);
        var states = db.getCollection(MongoCollections.BOOK_STATES);
        states.insertOne(new Document(ID,1342).append(STATUS,"DOWNLOADED").append(SHA256,hash).append(LOCATIONS,List.of("n1","n2")));
        var first = replica(book,"corrupt body");
        var second = replica(book,book.body());
        var workers = db.getCollection(MongoCollections.WORKERS);
        for (var entry : Map.of("n1",first,"n2",second).entrySet())
            workers.insertOne(new Document(ID,entry.getKey()+"-w1").append(NODE,entry.getKey()).append(HOST,"127.0.0.1")
                .append(PORT,entry.getValue().getAddress().getPort()).append(HEARTBEAT_AT,new Date()));
        try (var library = new Library(mongo.uri(),home)) {
            var entry = library.list(0).getFirst();
            assertEquals("Jane Austen",entry.author());
            assertEquals("Pride and Prejudice",entry.title());
            assertEquals("DOWNLOADED",entry.status());
            assertEquals(book.body(),library.read(1342).body());
            first.stop(0);
            assertEquals(book.body(),library.read(1342).body());
            second.stop(0);
            assertThrows(IllegalStateException.class,()->library.read(1342));
        } finally { first.stop(0); second.stop(0); }
    }

    private static HttpServer replica(BookText book,String body) throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/internal/documents/1342",exchange -> {
            try(exchange) {
                byte[] bytes = TarantinoJson.mapper().writeValueAsBytes(Map.of("header",book.header(),"body",body));
                exchange.sendResponseHeaders(200,bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        return server;
    }
}
