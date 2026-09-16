package com.nominori.persistence.io;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class RecordCodecTest {

    @Test
    void encodesAndDecodesPut() {
        byte[] frame = RecordCodec.encode(RecordCodec.OP_PUT, "key", "value".getBytes(StandardCharsets.UTF_8));

        Record record = RecordCodec.decode(frame);

        assertNotNull(record);
        assertEquals(RecordCodec.OP_PUT, record.op());
        assertEquals("key", record.key());
        assertEquals("value", new String(record.value(), StandardCharsets.UTF_8));
    }

    @Test
    void encodesAndDecodesDeleteWithNullValue() {
        byte[] frame = RecordCodec.encode(RecordCodec.OP_DELETE, "key", null);

        Record record = RecordCodec.decode(frame);

        assertNotNull(record);
        assertEquals(RecordCodec.OP_DELETE, record.op());
        assertEquals(0, record.value().length);
    }

    @Test
    void rejectsCorruptFrame() {
        byte[] frame = RecordCodec.encode(RecordCodec.OP_PUT, "key", "value".getBytes(StandardCharsets.UTF_8));
        frame[frame.length - 1] ^= 0x01;

        assertNull(RecordCodec.decode(frame));
    }

    @Test
    void rejectsTruncatedFrame() {
        byte[] frame = RecordCodec.encode(RecordCodec.OP_PUT, "key", "value".getBytes(StandardCharsets.UTF_8));
        byte[] truncated = new byte[frame.length - 3];
        System.arraycopy(frame, 0, truncated, 0, truncated.length);

        assertNull(RecordCodec.decode(truncated));
    }
}
