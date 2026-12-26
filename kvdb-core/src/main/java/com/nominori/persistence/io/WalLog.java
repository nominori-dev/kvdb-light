package com.nominori.persistence.io;

import java.io.EOFException;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class WalLog implements AutoCloseable {

    private static final byte[] MAGIC = "KVDB".getBytes(StandardCharsets.US_ASCII);
    private static final int VERSION = 2;
    private static final int HEADER_SIZE = 4 + 4 + 8;

    private RandomAccessFile file;
    private final Path path;
    private boolean failed;
    private final SyncMode syncMode;
    private long generation;
    private int frameCount;
    private boolean grouping;
    /** End of the synced part while later frames wait for {@link #endGroup}, otherwise -1. */
    private long syncedEnd = -1;
    private boolean syncFailed;

    private WalLog(Path path, RandomAccessFile file, SyncMode syncMode, long generation) {
        this.path = path;
        this.file = file;
        this.syncMode = syncMode;
        this.generation = generation;
    }

    public static WalLog open(Path path, SyncMode syncMode) throws IOException {
        if (!Files.exists(path)) {
            Files.createDirectories(path.toAbsolutePath().getParent());
            RandomAccessFile file = new RandomAccessFile(path.toFile(), "rw");
            try {
                writeHeader(file, 1L);
                file.getFD().sync();
                DbSnapshot.syncDirectory(path);
                return new WalLog(path, file, syncMode, 1L);
            } catch (IOException e) {
                file.close();
                throw e;
            }
        }
        RandomAccessFile file = new RandomAccessFile(path.toFile(), "rw");
        try {
            long generation = readHeader(file);
            file.seek(4);
            if (file.readInt() == 1) {
                Path upgrade = path.resolveSibling(path.getFileName() + ".upgrade");
                Files.copy(path, upgrade, StandardCopyOption.REPLACE_EXISTING);
                try (RandomAccessFile replacement = new RandomAccessFile(upgrade.toFile(), "rw")) {
                    writeHeader(replacement, generation);
                    replacement.getFD().sync();
                }
                Files.move(upgrade, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                DbSnapshot.syncDirectory(path);
                file.close();
                file = new RandomAccessFile(path.toFile(), "rw");
            }
            return new WalLog(path, file, syncMode, generation);
        } catch (IOException e) {
            file.close();
            throw e;
        }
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
        if (version != 1 && version != VERSION) {
            throw new IOException("WAL file is corrupt: unsupported version " + version);
        }
        return file.readLong();
    }

    public void append(byte op, String key, byte[] value) throws IOException {
        if (failed) {
            throw new IOException("WAL is unusable; reopen the store");
        }
        byte[] frame = RecordCodec.encode(op, key, value);
        long offset = file.length();
        try {
            file.seek(offset);
            file.write(frame);
            if (syncMode == SyncMode.FULL) {
                if (!grouping) sync();
                else if (syncedEnd < 0) syncedEnd = offset;
            }
            frameCount++;
        } catch (IOException e) {
            try {
                file.setLength(offset);
                sync();
            } catch (IOException cleanup) {
                failed = true;
                e.addSuppressed(cleanup);
            }
            throw e;
        }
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
            if (record.op() == RecordCodec.OP_BATCH) {
                try {
                    records.addAll(RecordCodec.decodeBatch(record.value()));
                } catch (IOException e) { break; }
            } else {
                records.add(record);
            }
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
            if (op != RecordCodec.OP_PUT && op != RecordCodec.OP_DELETE && op != RecordCodec.OP_BATCH) {
                return null;
            }
            int keyLen = file.readInt();
            if (keyLen < 0 || keyLen > RecordCodec.MAX_FIELD_SIZE) {
                return null;
            }
            if (keyLen > file.length() - file.getFilePointer()) {
                return null;
            }
            byte[] keyBytes = new byte[keyLen];
            file.readFully(keyBytes);
            int valueLen = file.readInt();
            if (valueLen < 0 || valueLen > RecordCodec.MAX_FIELD_SIZE) {
                return null;
            }
            if (valueLen > file.length() - file.getFilePointer()) {
                return null;
            }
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
        if (failed) {
            throw new IOException("WAL is unusable; reopen the store");
        }
        Path tmp = path.resolveSibling(path.getFileName() + ".reset");
        try (RandomAccessFile replacement = new RandomAccessFile(tmp.toFile(), "rw")) {
            replacement.setLength(0);
            writeHeader(replacement, generation + 1);
            replacement.getFD().sync();
        }
        try {
            Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            DbSnapshot.syncDirectory(path);
            file.close();
            file = new RandomAccessFile(path.toFile(), "rw");
            generation++;
            frameCount = 0;
            syncedEnd = -1;
        } catch (IOException e) {
            failed = true;
            throw e;
        }
    }

    public int frameCount() {
        return frameCount;
    }

    public long generation() {
        return generation;
    }

    public void sync() throws IOException {
        if (syncFailed) {
            // The OS may have dropped the unwritten data, so a retry could succeed without saving it.
            throw new IOException("An earlier WAL sync failed");
        }
        try {
            file.getFD().sync();
            syncedEnd = -1;
        } catch (IOException e) {
            syncFailed = true;
            throw e;
        }
    }

    /** Lets appends skip their own sync until {@link #endGroup}. */
    void beginGroup() {
        grouping = true;
    }

    /** Syncs the frames appended since {@link #beginGroup}, or tries to remove them if that fails. */
    void endGroup() throws IOException {
        grouping = false;
        if (syncedEnd < 0) {
            return;
        }
        long end = syncedEnd;
        try {
            sync();
        } catch (IOException e) {
            failed = true;
            try {
                file.setLength(end);
            } catch (IOException cleanup) {
                e.addSuppressed(cleanup);
            }
            throw e;
        }
    }

    @Override
    public void close() throws IOException {
        file.close();
    }
}
