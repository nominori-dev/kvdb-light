package com.nominori.persistence.io;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;

public final class RecordCodec {

    public static final byte OP_PUT = 0;
    public static final byte OP_DELETE = 1;

    private RecordCodec() {
    }

    public static byte[] encode(byte op, String key, byte[] value) {
        byte[] keyBytes = key.getBytes(StandardCharsets.UTF_8);
        byte[] valueBytes = value == null ? new byte[0] : value;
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
            int keyLen = in.readInt();
            byte[] keyBytes = new byte[keyLen];
            in.readFully(keyBytes);
            int valueLen = in.readInt();
            byte[] valueBytes = new byte[valueLen];
            in.readFully(valueBytes);
            int storedCrc = in.readInt();

            if (storedCrc != bodyChecksum(op, keyBytes, valueBytes)) {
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
