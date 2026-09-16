package com.nominori.model;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EntryTest {

    @Test
    void ofWithoutTtlHasNoExpiration() {
        Key key = new Key("user:1", null);
        Entry<String> entry = Entry.of(key, "alice");

        assertEquals(key, entry.key());
        assertEquals("alice", entry.value());
        assertNull(entry.expirationTime());
        assertFalse(entry.isExpired());
    }

    @Test
    void ofWithTtlSetsFutureExpiration() {
        Key key = new Key("user:1", null);
        Entry<String> entry = Entry.of(key, "alice", Duration.ofSeconds(60));

        assertTrue(entry.expirationTime().isAfter(Instant.now()));
        assertFalse(entry.isExpired());
    }

    @Test
    void isExpiredWhenExpirationInThePast() {
        Key key = new Key("user:1", null);
        Entry<String> entry = Entry.of(key, "alice", Duration.ofMillis(-1000));

        assertTrue(entry.isExpired());
    }

    @Test
    void rejectsNullKey() {
        assertThrows(NullPointerException.class, () -> Entry.of(null, "value"));
    }

    @Test
    void rejectsNullValue() {
        Key key = new Key("user:1", null);
        assertThrows(NullPointerException.class, () -> Entry.of(key, null));
    }
}
