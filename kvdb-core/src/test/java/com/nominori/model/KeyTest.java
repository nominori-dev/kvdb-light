package com.nominori.model;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class KeyTest {

    @Test
    void constructorStoresNameAndExpiration() {
        Instant expiration = Instant.now();
        Key key = new Key("user:1", expiration);

        assertEquals("user:1", key.getName());
        assertEquals(expiration, key.getExpirationTime());
    }

    @Test
    void constructorAllowsNullExpiration() {
        Key key = new Key("user:1", null);

        assertNull(key.getExpirationTime());
    }

    @Test
    void equalsIsBasedOnNameOnly() {
        Key first = new Key("user:1", Instant.now());
        Key second = new Key("user:1", null);

        assertEquals(first, second);
    }

    @Test
    void equalsIgnoresExpirationTime() {
        Key first = new Key("user:1", Instant.now());
        Key second = new Key("user:1", Instant.now().plusSeconds(60));

        assertEquals(first, second);
    }

    @Test
    void notEqualsWhenNameDiffers() {
        Key first = new Key("user:1", null);
        Key second = new Key("user:2", null);

        assertNotEquals(first, second);
    }

    @Test
    void hashCodeIsConsistentWithEquals() {
        Key first = new Key("user:1", Instant.now());
        Key second = new Key("user:1", null);

        assertEquals(first.hashCode(), second.hashCode());
    }

    @Test
    void settersUpdateFields() {
        Key key = new Key("user:1", null);
        Instant expiration = Instant.now();

        key.setName("user:2");
        key.setExpirationTime(expiration);

        assertEquals("user:2", key.getName());
        assertEquals(expiration, key.getExpirationTime());
    }
}
