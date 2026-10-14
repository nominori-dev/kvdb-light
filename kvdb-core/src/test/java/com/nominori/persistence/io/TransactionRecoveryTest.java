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

    private IoConfig config() {
        return new IoConfig(directory, "test", SyncMode.FULL, 1000, false);
    }

    @Test
    void committedBatchReplaysAllOperationsAndRollbackIsNotLogged() {
        IoConfig config = config();
        try (var map = new WalKeyValueMap(config)) {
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
        try (var map = new WalKeyValueMap(config)) {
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
        try (var map = new WalKeyValueMap(config)) {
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
            try (var map = new WalKeyValueMap(config)) {
                assertArrayEquals(new byte[]{1}, map.get("old").orElseThrow(), "length=" + length);
                assertFalse(map.containsKey("first"));
                assertFalse(map.containsKey("second"));
            }
        }
    }

    @Test
    void closeRollsBackAndCheckpointRejectsUncommittedChanges() {
        IoConfig config = config();
        try (var map = new WalKeyValueMap(config)) {
            map.put("key", new byte[]{1});
            map.begin();
            map.put("key", new byte[]{2});
            assertThrows(TransactionException.class, map::checkpoint);
        }
        try (var map = new WalKeyValueMap(config)) {
            assertArrayEquals(new byte[]{1}, map.get("key").orElseThrow());
        }
    }

    @Test
    void callersCannotMutateStoredBytesOutsideWal() {
        IoConfig config = config();
        try (var map = new WalKeyValueMap(config)) {
            byte[] value = {1};
            map.put("key", value);
            value[0] = 2;
            map.get("key").orElseThrow()[0] = 3;
            assertArrayEquals(new byte[]{1}, map.get("key").orElseThrow());
        }
    }

    private void breakWal(WalKeyValueMap map) throws Exception {
        var walField = WalKeyValueMap.class.getDeclaredField("wal");
        walField.setAccessible(true);
        var fileField = WalLog.class.getDeclaredField("file");
        fileField.setAccessible(true);
        ((RandomAccessFile) fileField.get(walField.get(map))).close();
    }

    @Test
    void failedWriteDoesNotReachSnapshotOrRecovery() throws Exception {
        IoConfig config = config();
        try (var map = new WalKeyValueMap(config)) {
            map.put("key", new byte[]{1});
            breakWal(map);
            assertThrows(DatabaseException.class, () -> map.put("key", new byte[]{2}));
            assertThrows(DatabaseException.class, map::checkpoint);
        }
        try (var map = new WalKeyValueMap(config)) {
            assertArrayEquals(new byte[]{1}, map.get("key").orElseThrow());
        }
    }

    @Test
    void failedCommitEndsTransactionAndDoesNotReachRecovery() throws Exception {
        IoConfig config = config();
        try (var map = new WalKeyValueMap(config)) {
            map.put("key", new byte[]{1});
            map.begin();
            map.put("key", new byte[]{2});
            map.put("new", new byte[]{3});
            breakWal(map);
            assertThrows(DatabaseException.class, map::commit);
            assertThrows(TransactionException.class, map::rollback);
        }
        try (var map = new WalKeyValueMap(config)) {
            assertArrayEquals(new byte[]{1}, map.get("key").orElseThrow());
            assertFalse(map.containsKey("new"));
        }
    }

    @Test
    void invalidLengthsAreTruncatedWithoutAllocating() throws Exception {
        IoConfig config = config();
        for (int length : new int[]{-1, Integer.MAX_VALUE}) {
            Files.deleteIfExists(config.walFile());
            try (var map = new WalKeyValueMap(config)) { map.put("valid", new byte[]{1}); }
            try (var file = new RandomAccessFile(config.walFile().toFile(), "rw")) {
                file.seek(file.length());
                file.writeByte(RecordCodec.OP_PUT);
                file.writeInt(length);
            }
            try (var map = new WalKeyValueMap(config)) {
                assertArrayEquals(new byte[]{1}, map.get("valid").orElseThrow());
            }
        }
    }
    @Test
    void exclusiveFileLockIsReleasedOnClose() {
        IoConfig config = config();
        try (var first = new WalKeyValueMap(config)) {
            assertThrows(DatabaseException.class, () -> new WalKeyValueMap(config));
        }
        try (var reopened = new WalKeyValueMap(config)) {
            reopened.put("key", new byte[]{1});
        }
    }
    @Test
    void legacyWalIsUpgradedWithoutLosingRecords() throws Exception {
        IoConfig config = config();
        try (var map = new WalKeyValueMap(config)) {
            map.put("legacy", new byte[]{1});
        }
        try (var file = new RandomAccessFile(config.walFile().toFile(), "rw")) {
            file.seek(4);
            file.writeInt(1);
        }
        try (var map = new WalKeyValueMap(config)) {
            assertArrayEquals(new byte[]{1}, map.get("legacy").orElseThrow());
            map.begin();
            map.put("new", new byte[]{2});
            map.commit();
        }
        try (var file = new RandomAccessFile(config.walFile().toFile(), "r")) {
            file.seek(4);
            assertEquals(2, file.readInt());
        }
        try (var map = new WalKeyValueMap(config)) {
            assertArrayEquals(new byte[]{1}, map.get("legacy").orElseThrow());
            assertArrayEquals(new byte[]{2}, map.get("new").orElseThrow());
        }
    }

    @Test
    void resetFailurePreservesRecoveryAndReleasesFileLock() throws Exception {
        IoConfig config = config();
        Path reset = config.walFile().resolveSibling(config.walFile().getFileName() + ".reset");
        Files.createDirectory(reset);
        try (var map = new WalKeyValueMap(config)) {
            map.put("key", new byte[]{1});
            map.begin();
            map.put("key", new byte[]{2});
            map.put("second", new byte[]{3});
            map.commit();
            assertThrows(DatabaseException.class, map::checkpoint);
        }
        Files.delete(reset);
        try (var map = new WalKeyValueMap(config)) {
            assertArrayEquals(new byte[]{2}, map.get("key").orElseThrow());
            assertArrayEquals(new byte[]{3}, map.get("second").orElseThrow());
            map.checkpoint();
        }
        try (var map = new WalKeyValueMap(config)) {
            assertArrayEquals(new byte[]{2}, map.get("key").orElseThrow());
            assertArrayEquals(new byte[]{3}, map.get("second").orElseThrow());
        }
    }
}
