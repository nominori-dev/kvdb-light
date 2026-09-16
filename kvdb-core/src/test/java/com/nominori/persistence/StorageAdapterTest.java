package com.nominori.persistence;

import com.nominori.model.Entry;
import com.nominori.model.Key;
import com.nominori.serialization.JavaSerializationEngine;
import com.nominori.serialization.SerializationEngine;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StorageAdapterTest {

    private StorageAdapter storageAdapter;

    @BeforeEach
    void setUp() {
        KeyValueMap<String, byte[]> keyValueMap = new HashMapKeyValueMap<>();
        SerializationEngine serializationEngine = new JavaSerializationEngine();
        storageAdapter = new StorageAdapter(keyValueMap, serializationEngine);
    }

    @Test
    void putThenGetRoundTripsEntry() {
        Key key = new Key("user:1", null);
        Entry<Object> entry = Entry.of(key, "alice");

        storageAdapter.put(entry);

        Entry<Object> result = storageAdapter.get(key).orElseThrow();
        assertEquals("alice", result.value());
        assertEquals(key, result.key());
    }

    @Test
    void getMissingReturnsEmpty() {
        assertTrue(storageAdapter.get(new Key("missing", null)).isEmpty());
    }

    @Test
    void deleteExistingReturnsTrue() {
        Key key = new Key("user:1", null);
        storageAdapter.put(Entry.of(key, "alice"));

        assertTrue(storageAdapter.delete(key));
        assertTrue(storageAdapter.get(key).isEmpty());
    }

    @Test
    void deleteMissingReturnsFalse() {
        assertFalse(storageAdapter.delete(new Key("missing", null)));
    }

    @Test
    void updateExistingReturnsTrueAndReplaces() {
        Key key = new Key("user:1", null);
        storageAdapter.put(Entry.of(key, "alice"));

        assertTrue(storageAdapter.update(Entry.of(key, "bob")));

        assertEquals("bob", storageAdapter.get(key).orElseThrow().value());
    }

    @Test
    void updateMissingReturnsFalse() {
        Key key = new Key("missing", null);
        assertFalse(storageAdapter.update(Entry.of(key, "value")));
    }
}
