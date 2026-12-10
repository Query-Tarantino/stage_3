package org.ulpgc.tarantino.desktop;

import com.mongodb.client.*;
import com.mongodb.client.model.*;
import org.bson.Document;
import org.ulpgc.tarantino.common.datalake.*;
import org.ulpgc.tarantino.common.mongo.*;
import org.ulpgc.tarantino.common.terms.Tokenizer;
import org.ulpgc.tarantino.indexer.adapters.documents.HttpPeerDocuments;
import org.ulpgc.tarantino.indexer.adapters.documents.NodeDocumentReader;
import org.ulpgc.tarantino.indexer.adapters.datalake.batch.BatchBasedDatalakeReader;
import org.ulpgc.tarantino.indexer.adapters.mongo.MongoStoredDocuments;
import org.ulpgc.tarantino.indexer.model.book.*;
import java.nio.file.Path;
import java.time.*;
import java.util.*;

import static org.ulpgc.tarantino.common.mongo.MongoFields.*;

public final class Library implements AutoCloseable {
    public record Entry(int id,String title,String author,List<String> languages,String status) {}
    public record Page(Entry book,String body) {}
    private final MongoClient client;
    private final MongoDatabase db;
    private final NodeDocumentReader reader;
    private final HeaderParser headers = new HeaderParser(new Tokenizer(Set.of()));

    public Library(String uri, Path home) {
        client = MongoClients.create(uri);
        db = client.getDatabase("tarantino");
        var registry = new WorkerRegistry(db);
        reader = new NodeDocumentReader("operator",new BatchBasedDatalakeReader(home),
            new MongoStoredDocuments(db),() -> registry.alive(Duration.ofSeconds(10)),
            new HttpPeerDocuments(Duration.ofSeconds(5)),Clock.systemUTC(),Duration.ofSeconds(10));
    }

    public List<Entry> list(int after) {
        var entries = new ArrayList<Entry>();
        var documents = db.getCollection(MongoCollections.BOOK_STATES).find(
            Filters.and(Filters.gt(ID,after),Filters.exists(LOCATIONS+".0"),Filters.type(SHA256,org.bson.BsonType.STRING)))
            .sort(Sorts.ascending(ID)).limit(20);
        int generation = new IndexState(db).currentGeneration();
        for (Document state : documents) {
            int id = state.getInteger(ID);
            Document metadata = db.getCollection(MongoCollections.metadata(generation)).find(Filters.eq(ID,id)).first();
            entries.add(new Entry(id,metadata==null?null:metadata.getString(TITLE),metadata==null?null:metadata.getString(AUTHOR),
                metadata==null?List.of():metadata.getList(LANGUAGE_NAMES,String.class,List.of()),state.getString(STATUS)));
        }
        return entries;
    }

    public Page read(int id) {
        Document state = db.getCollection(MongoCollections.BOOK_STATES).find(Filters.eq(ID,id)).first();
        if (state == null) throw new NoSuchElementException("Libro desconocido");
        if (!(reader.lookup(id) instanceof BookLookup.Found(var text)))
            throw new IllegalStateException("Ninguna réplica íntegra está disponible. Vuelve a intentarlo.");
        BookMetadata meta = headers.metadata(text);
        return new Page(new Entry(id,meta.title(),meta.author(),meta.languageNames(),state.getString(STATUS)),text.body());
    }

    public void close() { client.close(); }
}
