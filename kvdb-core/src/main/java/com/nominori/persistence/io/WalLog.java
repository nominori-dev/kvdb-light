package com.nominori.persistence.io;

import java.io.EOFException;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class WalLog implements AutoCloseable {

    private static final byte[] MAGIC = "KVDB".getBytes(StandardCharsets.US_ASCII);
    private static final int VERSION = 1;
    private static final int HEADER_SIZE = 4 + 4 + 8;

    private final RandomAccessFile file;
    private final SyncMode syncMode;
    private long generation;
    private int frameCount;

    private WalLog(RandomAccessFile file, SyncMode syncMode, long generation) {
        this.file = file;
        this.syncMode = syncMode;
        this.generation = generation;
    }

    public static WalLog open(Path path, SyncMode syncMode) throws IOException {
        if (!Files.exists(path)) {
            Files.createDirectories(path.toAbsolutePath().getParent());
            RandomAccessFile file = new RandomAccessFile(path.toFile(), "rw");
            writeHeader(file, 1L);
            return new WalLog(file, syncMode, 1L);
        }
        RandomAccessFile file = new RandomAccessFile(path.toFile(), "rw");
        return new WalLog(file, syncMode, readHeader(file));
    }

    private static void writeHeader(RandomAccessFile file, long generation) throws IOException {
        file.seek(0);
        file.write(MAGIC);
        file.writeInt(VERSION);
        file.writeLong(generation);
    }

    private static long readHeader(RandomAccessFile file) throws IOException {
        file.seek(0);
        if (file.length() < HEADER_SIZE) {
            throw new IOException("WAL file is corrupt: header too short");
        }
        byte[] magic = new byte[4];
        file.readFully(magic);
        if (!Arrays.equals(magic, MAGIC)) {
            throw new IOException("WAL file is corrupt: bad magic");
        }
        int version = file.readInt();
        if (version != VERSION) {
            throw new IOException("WAL file is corrupt: unsupported version " + version);
        }
        return file.readLong();
    }

    public void append(byte op, String key, byte[] value) throws IOException {
        byte[] frame = RecordCodec.encode(op, key, value);
        file.seek(file.length());
        file.write(frame);
        if (syncMode == SyncMode.FULL) {
            sync();
        }
        frameCount++;
    }

    public List<Record> replayAndTruncate() throws IOException {
        List<Record> records = new ArrayList<>();
        long validEnd = HEADER_SIZE;
        file.seek(HEADER_SIZE);
        frameCount = 0;
        while (true) {
            Record record = readFrame(file);
            if (record == null) {
                break;
            }
            records.add(record);
            validEnd = file.getFilePointer();
            frameCount++;
        }
        file.setLength(validEnd);
        return records;
    }

    private static Record readFrame(RandomAccessFile file) throws IOException {
        int op = file.read();
        if (op < 0) {
            return null;
        }
        try {
            int keyLen = file.readInt();
            byte[] keyBytes = new byte[keyLen];
            file.readFully(keyBytes);
            int valueLen = file.readInt();
            byte[] valueBytes = new byte[valueLen];
            file.readFully(valueBytes);
            int storedCrc = file.readInt();

            if (storedCrc != RecordCodec.bodyChecksum((byte) op, keyBytes, valueBytes)) {
                return null;
            }
            return new Record((byte) op, new String(keyBytes, StandardCharsets.UTF_8), valueBytes);
        } catch (EOFException e) {
            return null;
        }
    }

    public void reset() throws IOException {
        generation++;
        file.setLength(0);
        writeHeader(file, generation);
        if (syncMode != SyncMode.OFF) {
            sync();
        }
        frameCount = 0;
    }

    public int frameCount() {
        return frameCount;
    }

    public long generation() {
        return generation;
    }

    public void sync() throws IOException {
        file.getFD().sync();
    }

    @Override
    public void close() throws IOException {
        file.close();
    }
}
