package com.nominori.engine;

import com.nominori.exception.RecordNotFoundException;
import com.nominori.model.Entry;
import com.nominori.model.Key;
import com.nominori.persistence.HashMapKeyValueMap;
import com.nominori.persistence.KeyValueMap;
import com.nominori.persistence.StorageAdapter;
import com.nominori.serialization.JavaSerializationEngine;
import com.nominori.serialization.SerializationEngine;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DatabaseEngineTest {

    private DatabaseEngine database;

    @BeforeEach
    void setUp() {
        KeyValueMap<String, byte[]> keyValueMap = new HashMapKeyValueMap<>();
        SerializationEngine serializationEngine = new JavaSerializationEngine();
        database = new DatabaseEngine(new StorageAdapter(keyValueMap, serializationEngine));
    }

    @Test
    void putThenGetRoundTripsValue() {
        Key key = new Key("user:1", null);

        database.put(key, "alice");

        assertEquals("alice", database.get(key).value());
    }

    @Test
    void getMissingThrowsRecordNotFound() {
        assertThrows(RecordNotFoundException.class, () -> database.get(new Key("missing", null)));
    }

    @Test
    void getPreservesMixedTypes() {
        Key stringKey = new Key("string", null);
        Key intKey = new Key("int", null);

        database.put(stringKey, "value");
        database.put(intKey, 42);

        assertEquals("value", database.get(stringKey).value());
        assertEquals(42, database.get(intKey).value());
    }

    @Test
    void updateExistingReplacesValue() {
        Key key = new Key("user:1", null);
        database.put(key, "alice");

        database.update(key, "bob");

        assertEquals("bob", database.get(key).value());
    }

    @Test
    void updateMissingThrowsRecordNotFound() {
        assertThrows(RecordNotFoundException.class, () -> database.update(new Key("missing", null), "value"));
    }

    @Test
    void deleteExistingReturnsTrue() {
        Key key = new Key("user:1", null);
        database.put(key, "alice");

        assertTrue(database.delete(key));
    }

    @Test
    void deleteMissingReturnsFalse() {
        assertFalse(database.delete(new Key("missing", null)));
    }

    @Test
    void getExpiredEntryThrowsAndRemoves() {
        Key key = new Key("user:1", null);
        database.put(key, "alice", Duration.ofMillis(-1000));

        assertThrows(RecordNotFoundException.class, () -> database.get(key));
        assertFalse(database.delete(key));
    }

    @Test
    void getNonExpiredEntryWithTtlReturnsValue() {
        Key key = new Key("user:1", null);
        database.put(key, "alice", Duration.ofSeconds(60));

        Entry<Object> entry = database.get(key);
        assertEquals("alice", entry.value());
    }
}
