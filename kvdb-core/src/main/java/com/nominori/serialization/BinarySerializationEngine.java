package com.nominori.serialization;

import com.nominori.exception.SerializationException;
import com.nominori.model.Entry;
import com.nominori.model.Key;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Instant;

/**
 * Compact format for entries holding a string, integer, long, double or boolean:
 *
 * <pre>version:u8 | type:u8 (high bit: expires) | [epoch second:i64 | nano:i32] | key length:i32 | key | value</pre>
 *
 * Anything else is written by {@link JavaSerializationEngine}. Its data starts with a different byte, so
 * databases written before this format existed stay readable.
 */
public class BinarySerializationEngine implements SerializationEngine {
    private static final byte VERSION = 1;
    private static final byte JAVA_STREAM = (byte) 0xAC;
    private static final int EXPIRES = 0x80;
    private static final int STRING = 0;
    private static final int INTEGER = 1;
    private static final int LONG = 2;
    private static final int DOUBLE = 3;
    private static final int BOOLEAN = 4;

    private final JavaSerializationEngine fallback = new JavaSerializationEngine();

    @Override
    public byte[] serialize(Object object) {
        byte[] encoded = object instanceof Entry<?> entry ? encode(entry) : null;
        return encoded != null ? encoded : fallback.serialize(object);
    }

    /** Returns null if the entry does not fit the format. */
    private static byte[] encode(Entry<?> entry) {
        Key key = entry.key();
        if (key.getClass() != Key.class || key.getExpirationTime() != null || key.getName() == null) {
            return null;
        }
        byte[] name = utf8(key.getName());
        Object value = entry.value();
        byte[] text = value instanceof String string ? utf8(string) : null;
        int type;
        int size;
        switch (value) {
            case String ignored -> { type = STRING; size = text == null ? 0 : text.length; }
            case Integer ignored -> { type = INTEGER; size = Integer.BYTES; }
            case Long ignored -> { type = LONG; size = Long.BYTES; }
            case Double ignored -> { type = DOUBLE; size = Double.BYTES; }
            case Boolean ignored -> { type = BOOLEAN; size = 1; }
            default -> { return null; }
        }
        if (name == null || type == STRING && text == null) {
            return null;
        }
        Instant expiration = entry.expirationTime();
        ByteBuffer out = ByteBuffer.allocate(2 + (expiration == null ? 0 : 12) + 4 + name.length + size);
        out.put(VERSION).put((byte) (expiration == null ? type : type | EXPIRES));
        if (expiration != null) {
            out.putLong(expiration.getEpochSecond()).putInt(expiration.getNano());
        }
        out.putInt(name.length).put(name);
        switch (value) {
            case Integer number -> out.putInt(number);
            case Long number -> out.putLong(number);
            case Double number -> out.putDouble(number);
            case Boolean flag -> out.put((byte) (flag ? 1 : 0));
            default -> out.put(text);
        }
        return out.array();
    }

    /** Returns null for text that UTF-8 cannot represent, such as an unpaired surrogate. */
    private static byte[] utf8(String text) {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        return new String(bytes, StandardCharsets.UTF_8).equals(text) ? bytes : null;
    }

    @Override
    public Object deserialize(byte[] bytes) {
        if (bytes.length > 0 && bytes[0] == JAVA_STREAM) {
            return fallback.deserialize(bytes);
        }
        try {
            ByteBuffer in = ByteBuffer.wrap(bytes);
            if (in.get() != VERSION) {
                throw new SerializationException("Unsupported value format", null);
            }
            int header = in.get() & 0xFF;
            Instant expiration = (header & EXPIRES) == 0 ? null : Instant.ofEpochSecond(in.getLong(), in.getInt());
            Key key = new Key(text(in, in.getInt()), null);
            Object value = switch (header & ~EXPIRES) {
                case STRING -> text(in, in.remaining());
                case INTEGER -> in.getInt();
                case LONG -> in.getLong();
                case DOUBLE -> in.getDouble();
                case BOOLEAN -> in.get() != 0;
                default -> throw new SerializationException("Unknown value type", null);
            };
            if (in.hasRemaining()) {
                throw new SerializationException("Trailing bytes after value", null);
            }
            return new Entry<>(key, value, expiration);
        } catch (BufferUnderflowException | DateTimeException | ArithmeticException e) {
            throw new SerializationException("Malformed value", e);
        }
    }

    private static String text(ByteBuffer in, int length) {
        if (length < 0 || length > in.remaining()) {
            throw new SerializationException("Invalid length in value", null);
        }
        String text = new String(in.array(), in.position(), length, StandardCharsets.UTF_8);
        in.position(in.position() + length);
        return text;
    }
}
