package com.nominori.persistence.io;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WalLogTest {

    @TempDir
    Path tempDir;

    @Test
    void appendThenReplayRoundTrips() throws IOException {
        Path file = tempDir.resolve("kvdb.db-wal");
        try (WalLog wal = WalLog.open(file, SyncMode.OFF)) {
            wal.append(RecordCodec.OP_PUT, "key", "value".getBytes(StandardCharsets.UTF_8));
            wal.append(RecordCodec.OP_DELETE, "other", null);
        }

        try (WalLog wal = WalLog.open(file, SyncMode.OFF)) {
            List<Record> records = wal.replayAndTruncate();

            assertEquals(2, records.size());
            assertEquals("key", records.get(0).key());
            assertEquals(RecordCodec.OP_PUT, records.get(0).op());
            assertEquals(RecordCodec.OP_DELETE, records.get(1).op());
        }
    }

    @Test
    void resetClearsFramesAndBumpsGeneration() throws IOException {
        Path file = tempDir.resolve("kvdb.db-wal");
        try (WalLog wal = WalLog.open(file, SyncMode.OFF)) {
            long generation = wal.generation();
            wal.append(RecordCodec.OP_PUT, "key", "value".getBytes(StandardCharsets.UTF_8));
            assertEquals(1, wal.frameCount());

            wal.reset();

            assertEquals(0, wal.frameCount());
            assertEquals(generation + 1, wal.generation());
            assertTrue(wal.replayAndTruncate().isEmpty());
        }
    }

    @Test
    void truncatesTornTailOnReplay() throws IOException {
        Path file = tempDir.resolve("kvdb.db-wal");
        try (WalLog wal = WalLog.open(file, SyncMode.OFF)) {
            wal.append(RecordCodec.OP_PUT, "key", "value".getBytes(StandardCharsets.UTF_8));
        }

        try (RandomAccessFile raf = new RandomAccessFile(file.toFile(), "rw")) {
            raf.seek(raf.length());
            raf.write(new byte[]{1, 2, 3, 4, 5, 6, 7, 8});
        }

        try (WalLog wal = WalLog.open(file, SyncMode.OFF)) {
            List<Record> records = wal.replayAndTruncate();

            assertEquals(1, records.size());
            assertEquals("key", records.get(0).key());
            assertEquals(1, wal.frameCount());
        }
    }

    @Test
    void corruptFrameStopsReplay() throws IOException {
        Path file = tempDir.resolve("kvdb.db-wal");
        try (WalLog wal = WalLog.open(file, SyncMode.OFF)) {
            wal.append(RecordCodec.OP_PUT, "first", "1".getBytes(StandardCharsets.UTF_8));
            wal.append(RecordCodec.OP_PUT, "second", "2".getBytes(StandardCharsets.UTF_8));
        }

        byte[] bytes = java.nio.file.Files.readAllBytes(file);
        int headerSize = 4 + 4 + 8;
        byte[] secondFrame = RecordCodec.encode(RecordCodec.OP_PUT, "second", "2".getBytes(StandardCharsets.UTF_8));
        int secondFrameOffset = headerSize + (bytes.length - headerSize - secondFrame.length);
        bytes[secondFrameOffset + secondFrame.length - 1] ^= 0x01;
        java.nio.file.Files.write(file, bytes);

        try (WalLog wal = WalLog.open(file, SyncMode.OFF)) {
            List<Record> records = wal.replayAndTruncate();

            assertEquals(1, records.size());
            assertEquals("first", records.get(0).key());
        }
    }
}
