package com.nominori.persistence.io;

import com.nominori.exception.DatabaseException;
import com.nominori.exception.TransactionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.*;

class TransactionRecoveryTest {
    @TempDir Path directory;

    /** Overridden to run the same tests against the native engine. */
    DiskStore open(IoConfig config) {
        return new WalKeyValueMap(config);
    }

    private IoConfig config() {
        return new IoConfig(directory, "test", SyncMode.FULL, 1000, false);
    }

    @Test
    void committedBatchReplaysAllOperationsAndRollbackIsNotLogged() {
        IoConfig config = config();
        try (var map = open(config)) {
            map.put("old", new byte[]{1});
            map.begin();
            map.delete("old");
            map.put("first", new byte[]{2});
            map.put("second", new byte[]{3});
            map.commit();
            map.begin();
            map.delete("first");
            map.put("discarded", new byte[]{4});
            map.rollback();
        }
        try (var map = open(config)) {
            assertFalse(map.containsKey("old"));
            assertArrayEquals(new byte[]{2}, map.get("first").orElseThrow());
            assertArrayEquals(new byte[]{3}, map.get("second").orElseThrow());
            assertFalse(map.containsKey("discarded"));
        }
    }

    @Test
    void everyTruncatedBatchRecoversNoneOfItsChanges() throws Exception {
        IoConfig config = config();
        long baseline;
        try (var map = open(config)) {
            map.put("old", new byte[]{1});
            baseline = Files.size(config.walFile());
            map.begin();
            map.delete("old");
            map.put("first", new byte[]{2});
            map.put("second", new byte[]{3});
            map.commit();
        }
        byte[] full = Files.readAllBytes(config.walFile());
        for (int length = (int) baseline; length < full.length; length++) {
            Files.write(config.walFile(), Arrays.copyOf(full, length));
            try (var map = open(config)) {
                assertArrayEquals(new byte[]{1}, map.get("old").orElseThrow(), "length=" + length);
                assertFalse(map.containsKey("first"));
                assertFalse(map.containsKey("second"));
            }
        }
    }

    @Test
    void closeRollsBackAndCheckpointRejectsUncommittedChanges() {
        IoConfig config = config();
        try (var map = open(config)) {
            map.put("key", new byte[]{1});
            map.begin();
            map.put("key", new byte[]{2});
            assertThrows(TransactionException.class, map::checkpoint);
        }
        try (var map = open(config)) {
            assertArrayEquals(new byte[]{1}, map.get("key").orElseThrow());
        }
    }

    @Test
    void callersCannotMutateStoredBytesOutsideWal() {
        IoConfig config = config();
        try (var map = open(config)) {
            byte[] value = {1};
            map.put("key", value);
            value[0] = 2;
            map.get("key").orElseThrow()[0] = 3;
            assertArrayEquals(new byte[]{1}, map.get("key").orElseThrow());
        }
    }

    @Test
    void invalidLengthsAreTruncatedWithoutAllocating() throws Exception {
        IoConfig config = config();
        for (int length : new int[]{-1, Integer.MAX_VALUE}) {
            Files.deleteIfExists(config.walFile());
            try (var map = open(config)) { map.put("valid", new byte[]{1}); }
            try (var file = new RandomAccessFile(config.walFile().toFile(), "rw")) {
                file.seek(file.length());
                file.writeByte(RecordCodec.OP_PUT);
                file.writeInt(length);
            }
            try (var map = open(config)) {
                assertArrayEquals(new byte[]{1}, map.get("valid").orElseThrow());
            }
        }
    }
    @Test
    void groupedWritesAndTransactionsSurviveReopen() {
        IoConfig config = new IoConfig(directory, "test", SyncMode.FULL, 3, false);
        try (var map = open(config)) {
            map.group(() -> {
                for (int i = 0; i < 10; i++) map.put("key" + i, new byte[]{(byte) i});
                map.delete("key0");
                map.begin();
            });
            map.group(() -> {
                map.put("key1", new byte[]{42});
                map.commit();
            });
            assertThrows(IllegalStateException.class, () -> map.group(() -> {
                map.put("before", new byte[]{1});
                throw new IllegalStateException();
            }));
            map.put("after", new byte[]{1});
        }
        try (var map = open(config)) {
            assertFalse(map.containsKey("key0"));
            assertArrayEquals(new byte[]{42}, map.get("key1").orElseThrow());
            assertArrayEquals(new byte[]{9}, map.get("key9").orElseThrow());
            assertTrue(map.containsKey("before"));
            assertTrue(map.containsKey("after"));
        }
    }

    @Test
    void exclusiveFileLockIsReleasedOnClose() {
        IoConfig config = config();
        try (var first = open(config)) {
            assertThrows(DatabaseException.class, () -> open(config));
        }
        try (var reopened = open(config)) {
            reopened.put("key", new byte[]{1});
        }
    }
    @Test
    void legacyWalIsUpgradedWithoutLosingRecords() throws Exception {
        IoConfig config = config();
        try (var map = open(config)) {
            map.put("legacy", new byte[]{1});
        }
        try (var file = new RandomAccessFile(config.walFile().toFile(), "rw")) {
            file.seek(4);
            file.writeInt(1);
        }
        try (var map = open(config)) {
            assertArrayEquals(new byte[]{1}, map.get("legacy").orElseThrow());
            map.begin();
            map.put("new", new byte[]{2});
            map.commit();
        }
        try (var file = new RandomAccessFile(config.walFile().toFile(), "r")) {
            file.seek(4);
            assertEquals(2, file.readInt());
        }
        try (var map = open(config)) {
            assertArrayEquals(new byte[]{1}, map.get("legacy").orElseThrow());
            assertArrayEquals(new byte[]{2}, map.get("new").orElseThrow());
        }
    }

    @Test
    void resetFailurePreservesRecoveryAndReleasesFileLock() throws Exception {
        IoConfig config = config();
        Path reset = config.walFile().resolveSibling(config.walFile().getFileName() + ".reset");
        Files.createDirectory(reset);
        try (var map = open(config)) {
            map.put("key", new byte[]{1});
            map.begin();
            map.put("key", new byte[]{2});
            map.put("second", new byte[]{3});
            map.commit();
            assertThrows(DatabaseException.class, map::checkpoint);
        }
        Files.delete(reset);
        try (var map = open(config)) {
            assertArrayEquals(new byte[]{2}, map.get("key").orElseThrow());
            assertArrayEquals(new byte[]{3}, map.get("second").orElseThrow());
            map.checkpoint();
        }
        try (var map = open(config)) {
            assertArrayEquals(new byte[]{2}, map.get("key").orElseThrow());
            assertArrayEquals(new byte[]{3}, map.get("second").orElseThrow());
        }
    }
}
