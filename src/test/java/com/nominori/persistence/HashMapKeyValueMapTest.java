package com.nominori.persistence;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HashMapKeyValueMapTest {

    private KeyValueMap<String, String> map;

    @BeforeEach
    void setUp() {
        map = new HashMapKeyValueMap<>();
    }

    @Test
    void getReturnsPutValue() {
        map.put("key", "value");

        assertEquals("value", map.get("key").orElseThrow());
    }

    @Test
    void getMissingReturnsEmpty() {
        assertTrue(map.get("missing").isEmpty());
    }

    @Test
    void putOverwritesExistingValue() {
        map.put("key", "first");
        map.put("key", "second");

        assertEquals("second", map.get("key").orElseThrow());
    }

    @Test
    void deleteExistingReturnsTrueAndRemoves() {
        map.put("key", "value");

        assertTrue(map.delete("key"));
        assertTrue(map.get("key").isEmpty());
    }

    @Test
    void deleteMissingReturnsFalse() {
        assertFalse(map.delete("missing"));
    }

    @Test
    void containsKeyReflectsState() {
        assertFalse(map.containsKey("key"));

        map.put("key", "value");

        assertTrue(map.containsKey("key"));
    }

    @Test
    void updateReplacesExistingValue() {
        map.put("key", "first");
        map.update("key", "second");

        assertEquals("second", map.get("key").orElseThrow());
    }

    @Test
    void updateOnMissingKeyInsertsValue() {
        map.update("key", "value");

        assertEquals("value", map.get("key").orElseThrow());
    }
}
