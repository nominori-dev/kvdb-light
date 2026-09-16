package com.nominori.serialization;

import com.nominori.exception.SerializationException;
import com.nominori.model.Entry;
import com.nominori.model.Key;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

class JavaSerializationEngineTest {

    private SerializationEngine engine;

    @BeforeEach
    void setUp() {
        engine = new JavaSerializationEngine();
    }

    @Test
    void roundTripString() {
        byte[] serialized = engine.serialize("hello");
        Object result = engine.deserialize(serialized);

        assertEquals("hello", result);
    }

    @Test
    void roundTripInteger() {
        byte[] serialized = engine.serialize(42);
        Object result = engine.deserialize(serialized);

        assertEquals(42, result);
        assertInstanceOf(Integer.class, result);
    }

    @Test
    void roundTripEntryWithoutExpiration() {
        Key key = new Key("user:1", null);
        Entry<String> entry = Entry.of(key, "alice");

        byte[] serialized = engine.serialize(entry);
        Object result = engine.deserialize(serialized);

        assertEquals(entry, result);
    }

    @Test
    void roundTripEntryWithExpiration() {
        Key key = new Key("user:1", null);
        Entry<String> entry = new Entry<>(key, "alice", Instant.now().plusSeconds(60));

        byte[] serialized = engine.serialize(entry);
        Object result = engine.deserialize(serialized);

        assertEquals(entry, result);
        assertEquals(entry.expirationTime(), ((Entry<?>) result).expirationTime());
    }

    @Test
    void roundTripPreservesBytes() {
        byte[] original = "value".getBytes();
        byte[] serialized = engine.serialize(original);

        assertArrayEquals(original, (byte[]) engine.deserialize(serialized));
    }

    @Test
    void deserializeInvalidBytesThrows() {
        assertThrows(SerializationException.class, () -> engine.deserialize(new byte[]{1, 2, 3}));
    }
}
