package com.nominori.persistence.io;

import com.nominori.exception.DatabaseException;
import com.nominori.exception.TransactionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.RandomAccessFile;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

/** Java engine only: the native engine's write failures are tested in kvdb-native/src/store.rs. */
class WalWriteFailureTest {
    @TempDir Path directory;

    private IoConfig config() {
        return new IoConfig(directory, "test", SyncMode.FULL, 1000, false);
    }

    private void breakWal(WalKeyValueMap map) throws Exception {
        var walField = WalKeyValueMap.class.getDeclaredField("wal");
        walField.setAccessible(true);
        var fileField = WalLog.class.getDeclaredField("file");
        fileField.setAccessible(true);
        ((RandomAccessFile) fileField.get(walField.get(map))).close();
    }

    @Test
    void failedGroupSyncReportsFailureAndDoesNotReachRecovery() throws Exception {
        IoConfig config = config();
        try (var map = new WalKeyValueMap(config)) {
            map.put("key", new byte[]{1});
            var walField = WalKeyValueMap.class.getDeclaredField("wal");
            walField.setAccessible(true);
            var syncFailed = WalLog.class.getDeclaredField("syncFailed");
            syncFailed.setAccessible(true);
            assertThrows(DatabaseException.class, () -> map.group(() -> {
                map.put("key", new byte[]{2});
                map.put("new", new byte[]{3});
                try {
                    syncFailed.setBoolean(walField.get(map), true);
                } catch (IllegalAccessException e) {
                    throw new AssertionError(e);
                }
            }));
            assertThrows(DatabaseException.class, () -> map.get("key"));
        }
        try (var map = new WalKeyValueMap(config)) {
            assertArrayEquals(new byte[]{1}, map.get("key").orElseThrow());
            assertFalse(map.containsKey("new"));
        }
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
}
