package com.nominori.persistence.io;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;

public final class RecordCodec {

    public static final byte OP_PUT = 0;
    public static final byte OP_DELETE = 1;
    public static final byte OP_BATCH = 2;
    public static final int MAX_FIELD_SIZE = 64 * 1024 * 1024;

    static void validateLength(int length) throws IOException {
        if (length < 0 || length > MAX_FIELD_SIZE) {
            throw new IOException("Invalid record length: " + length);
        }
    }

    static void validateOp(byte op) throws IOException {
        if (op != OP_PUT && op != OP_DELETE && op != OP_BATCH) {
            throw new IOException("Invalid record operation");
        }
    }

    public static byte[] encodeBatch(List<Record> records) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(records.size());
            for (Record record : records) {
                byte[] frame = encode(record.op(), record.key(), record.value());
                out.writeInt(frame.length);
                out.write(frame);
                if (bytes.size() > MAX_FIELD_SIZE) {
                    throw new IOException("Transaction exceeds 64 MiB");
                }
            }
        }
        return bytes.toByteArray();
    }

    public static List<Record> decodeBatch(byte[] bytes) throws IOException {
        List<Record> records = new ArrayList<>();
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            int count = in.readInt();
            if (count < 0 || count > bytes.length / 17) {
                throw new IOException("Invalid batch count");
            }
            for (int i = 0; i < count; i++) {
                int size = in.readInt();
                validateLength(size);
                if (size > in.available()) {
                    throw new IOException("Truncated batch");
                }
                Record record = decode(in.readNBytes(size));
                if (record == null || record.op() == OP_BATCH) {
                    throw new IOException("Invalid batch record");
                }
                records.add(record);
            }
            if (in.available() != 0) {
                throw new IOException("Trailing batch bytes");
            }
        }
        return records;
    }

    private RecordCodec() {
    }

    public static byte[] encode(byte op, String key, byte[] value) {
        byte[] keyBytes = key.getBytes(StandardCharsets.UTF_8);
        byte[] valueBytes = value == null ? new byte[0] : value;
        if (keyBytes.length > MAX_FIELD_SIZE || valueBytes.length > MAX_FIELD_SIZE)
            throw new IllegalArgumentException("Record exceeds 64 MiB field limit");
        int crc = bodyChecksum(op, keyBytes, valueBytes);

        ByteArrayOutputStream body = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(body)) {
            out.writeByte(op);
            out.writeInt(keyBytes.length);
            out.write(keyBytes);
            out.writeInt(valueBytes.length);
            out.write(valueBytes);
            out.writeInt(crc);
            out.flush();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return body.toByteArray();
    }

    public static Record decode(byte[] frame) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(frame))) {
            byte op = in.readByte();
            validateOp(op);
            int keyLen = in.readInt();
            validateLength(keyLen);
            if (keyLen > in.available()) {
                return null;
            }
            byte[] keyBytes = new byte[keyLen];
            in.readFully(keyBytes);
            int valueLen = in.readInt();
            validateLength(valueLen);
            if (valueLen > in.available()) {
                return null;
            }
            byte[] valueBytes = new byte[valueLen];
            in.readFully(valueBytes);
            int storedCrc = in.readInt();

            if (in.available() != 0 || storedCrc != bodyChecksum(op, keyBytes, valueBytes)) {
                return null;
            }
            return new Record(op, new String(keyBytes, StandardCharsets.UTF_8), valueBytes);
        } catch (IOException e) {
            return null;
        }
    }

    public static int bodyChecksum(byte op, byte[] keyBytes, byte[] valueBytes) {
        CRC32 crc = new CRC32();
        crc.update(op);
        Checksum.updateInt(crc, keyBytes.length);
        crc.update(keyBytes, 0, keyBytes.length);
        Checksum.updateInt(crc, valueBytes.length);
        crc.update(valueBytes, 0, valueBytes.length);
        return (int) crc.getValue();
    }
}
