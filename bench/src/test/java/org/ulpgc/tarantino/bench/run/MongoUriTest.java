package org.ulpgc.tarantino.bench.run;

import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.common.config.TarantinoConfig;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MongoUriTest {

    private static final String LAB_URI = "mongodb://n1:27017,n2:27017,n3:27017/tarantino?replicaSet=tarantino-rs";

    @Test
    void readsOnlyTheMongoUriOfADeploymentOfTheMirror() {
        assertEquals(LAB_URI, MongoUri.of(Map.of("TARANTINO_CANDIDATES", "mirror", "TARANTINO_MONGO_URI", LAB_URI)));
    }

    @Test
    void takesTheDefaultWhenTheVariableIsUnsetOrBlank() {
        assertEquals(TarantinoConfig.DEFAULT_MONGO_URI, MongoUri.of(Map.of()));
        assertEquals(TarantinoConfig.DEFAULT_MONGO_URI, MongoUri.of(Map.of("TARANTINO_MONGO_URI", " ")));
    }
}
