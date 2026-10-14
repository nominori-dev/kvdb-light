package com.nominori.persistence.io;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.channels.FileChannel;
import java.nio.file.StandardOpenOption;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;

public final class DbSnapshot {

    private static final byte[] MAGIC = "KVDB".getBytes(StandardCharsets.US_ASCII);
    private static final int VERSION = 1;

    private DbSnapshot() {
    }

    public static void write(Path path, Map<String, byte[]> data) throws IOException {
        List<Map.Entry<String, byte[]>> entries = new ArrayList<>(data.entrySet());
        entries.sort(Map.Entry.comparingByKey());

        ByteArrayOutputStream body = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(body)) {
            for (Map.Entry<String, byte[]> entry : entries) {
                byte[] key = entry.getKey().getBytes(StandardCharsets.UTF_8);
                byte[] value = entry.getValue();
                out.writeInt(key.length);
                out.write(key);
                out.writeInt(value.length);
                out.write(value);
            }
            out.flush();
        }
        int checksum = Checksum.of(body.toByteArray());

        Path tmp = path.resolveSibling(path.getFileName() + ".tmp");
        try (FileOutputStream fos = new FileOutputStream(tmp.toFile())) {
            DataOutputStream out = new DataOutputStream(new BufferedOutputStream(fos));
            out.write(MAGIC);
            out.writeInt(VERSION);
            out.writeLong(entries.size());
            out.writeInt(checksum);
            out.write(body.toByteArray());
            out.flush();
            fos.getFD().sync();
        }

        Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        syncDirectory(path);
    }

    static void syncDirectory(Path path) throws IOException {
        try (FileChannel directory = FileChannel.open(path.toAbsolutePath().getParent(), StandardOpenOption.READ)) {
            directory.force(true);
        }
    }

    public static Map<String, byte[]> read(Path path) throws IOException {
        if (!Files.exists(path)) {
            return new HashMap<>();
        }
        Map<String, byte[]> data = new HashMap<>();
        CRC32 crc = Checksum.newStream();
        int storedChecksum;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(path.toFile())))) {
            byte[] magic = new byte[4];
            in.readFully(magic);
            if (!Arrays.equals(magic, MAGIC)) {
                throw new IOException("Snapshot file is corrupt: bad magic");
            }
            int version = in.readInt();
            if (version != VERSION) {
                throw new IOException("Snapshot file is corrupt: unsupported version " + version);
            }
            long count = in.readLong();
            if (count < 0 || count > Files.size(path) / 8) throw new IOException("Invalid snapshot count");
            storedChecksum = in.readInt();

            for (long i = 0; i < count; i++) {
                int keyLen = in.readInt();
                RecordCodec.validateLength(keyLen);
                if (keyLen > Files.size(path)) throw new IOException("Invalid snapshot key length");
                byte[] key = new byte[keyLen];
                in.readFully(key);
                int valueLen = in.readInt();
                RecordCodec.validateLength(valueLen);
                if (valueLen > Files.size(path)) throw new IOException("Invalid snapshot value length");
                byte[] value = new byte[valueLen];
                in.readFully(value);

                Checksum.updateInt(crc, keyLen);
                crc.update(key, 0, key.length);
                Checksum.updateInt(crc, valueLen);
                crc.update(value, 0, value.length);

                data.put(new String(key, StandardCharsets.UTF_8), value);
            }
        }
        if ((int) crc.getValue() != storedChecksum) {
            throw new IOException("Snapshot file is corrupt: checksum mismatch");
        }
        return data;
    }
}
