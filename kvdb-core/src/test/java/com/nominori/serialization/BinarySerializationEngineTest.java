package com.nominori.serialization;

import com.nominori.exception.SerializationException;
import com.nominori.model.Entry;
import com.nominori.model.Key;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class BinarySerializationEngineTest {
    private final BinarySerializationEngine engine = new BinarySerializationEngine();
    private final Key key = new Key("user_1", null);

    @Test
    void roundTripsEveryTypeWithAndWithoutExpiration() {
        Instant expiration = Instant.now().plusSeconds(60).plusNanos(7);
        for (Object value : new Object[]{"", "héllo 🚀\n", 42, Long.MIN_VALUE, -0.0, true, false}) {
            for (Instant expires : new Instant[]{null, expiration, Instant.EPOCH.minusNanos(1)}) {
                Entry<Object> entry = new Entry<>(key, value, expires);
                byte[] bytes = engine.serialize(entry);
                assertEquals(1, bytes[0]);
                assertEquals(entry, engine.deserialize(bytes));
            }
        }
    }

    @Test
    void readsEntriesWrittenByJavaSerialization() {
        Entry<Object> entry = new Entry<>(key, "legacy", Instant.now());
        assertEquals(entry, engine.deserialize(new JavaSerializationEngine().serialize(entry)));
    }

    @Test
    void keepsValuesTheFormatCannotRepresent() {
        for (Object value : new Object[]{List.of(1, "two"), "unpaired \uD800 surrogate"}) {
            Entry<Object> entry = Entry.of(key, value);
            assertEquals(entry, engine.deserialize(engine.serialize(entry)));
        }
        Key expiring = new Key("key", Instant.EPOCH);
        Entry<?> read = (Entry<?>) engine.deserialize(engine.serialize(Entry.of(expiring, 1)));
        assertEquals(Instant.EPOCH, read.key().getExpirationTime());
    }

    @Test
    void rejectsMalformedData() {
        byte[] valid = engine.serialize(new Entry<Object>(key, 42, Instant.now()));
        for (int length = 0; length < valid.length; length++) {
            byte[] truncated = Arrays.copyOf(valid, length);
            assertThrows(SerializationException.class, () -> engine.deserialize(truncated), "length " + length);
        }
        assertThrows(SerializationException.class, () -> engine.deserialize(Arrays.copyOf(valid, valid.length + 1)));
        assertThrows(SerializationException.class, () -> engine.deserialize(new byte[]{2, 0}));
        assertThrows(SerializationException.class, () -> engine.deserialize(new byte[]{1, 9, 0, 0, 0, 0}));
    }
}
