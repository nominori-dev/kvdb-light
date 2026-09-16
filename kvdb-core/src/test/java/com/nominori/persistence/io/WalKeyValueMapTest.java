package com.nominori.persistence.io;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WalKeyValueMapTest {

    @TempDir
    Path tempDir;

    private IoConfig config(boolean checkpointOnClose) {
        return new IoConfig(tempDir, "kvdb", SyncMode.OFF, 1000, checkpointOnClose);
    }

    @Test
    void persistsAcrossReopenWithoutCheckpoint() {
        IoConfig config = config(false);
        try (WalKeyValueMap map = new WalKeyValueMap(config)) {
            map.put("key", "value".getBytes(StandardCharsets.UTF_8));
        }

        try (WalKeyValueMap map = new WalKeyValueMap(config)) {
            assertArrayEquals("value".getBytes(StandardCharsets.UTF_8), map.get("key").orElseThrow());
        }
    }

    @Test
    void deletePersistsAcrossReopen() {
        IoConfig config = config(false);
        try (WalKeyValueMap map = new WalKeyValueMap(config)) {
            map.put("key", "value".getBytes(StandardCharsets.UTF_8));
            map.delete("key");
        }

        try (WalKeyValueMap map = new WalKeyValueMap(config)) {
            assertTrue(map.get("key").isEmpty());
        }
    }

    @Test
    void checkpointOnCloseFoldsWalIntoSnapshotAndDeletesWal() {
        IoConfig config = config(true);
        try (WalKeyValueMap map = new WalKeyValueMap(config)) {
            map.put("key", "value".getBytes(StandardCharsets.UTF_8));
        }

        assertFalse(Files.exists(config.walFile()));
        assertTrue(Files.exists(config.dbFile()));

        try (WalKeyValueMap map = new WalKeyValueMap(config)) {
            assertArrayEquals("value".getBytes(StandardCharsets.UTF_8), map.get("key").orElseThrow());
        }
    }

    @Test
    void updateReplacesValueAcrossReopen() {
        IoConfig config = config(false);
        try (WalKeyValueMap map = new WalKeyValueMap(config)) {
            map.put("key", "old".getBytes(StandardCharsets.UTF_8));
            map.update("key", "new".getBytes(StandardCharsets.UTF_8));
        }

        try (WalKeyValueMap map = new WalKeyValueMap(config)) {
            assertArrayEquals("new".getBytes(StandardCharsets.UTF_8), map.get("key").orElseThrow());
        }
    }

    @Test
    void recoversFromTornWrite() throws Exception {
        IoConfig config = config(false);
        try (WalKeyValueMap map = new WalKeyValueMap(config)) {
            map.put("key", "value".getBytes(StandardCharsets.UTF_8));
        }

        try (RandomAccessFile raf = new RandomAccessFile(config.walFile().toFile(), "rw")) {
            raf.seek(raf.length());
            raf.write(new byte[]{9, 9, 9, 9, 9, 9, 9, 9, 9, 9});
        }

        try (WalKeyValueMap map = new WalKeyValueMap(config)) {
            assertArrayEquals("value".getBytes(StandardCharsets.UTF_8), map.get("key").orElseThrow());
        }
    }

    @Test
    void autoCheckpointResetsWal() {
        IoConfig config = new IoConfig(tempDir, "kvdb", SyncMode.OFF, 2, false);
        try (WalKeyValueMap map = new WalKeyValueMap(config)) {
            map.put("a", "1".getBytes(StandardCharsets.UTF_8));
            map.put("b", "2".getBytes(StandardCharsets.UTF_8));
            map.put("c", "3".getBytes(StandardCharsets.UTF_8));
        }

        try (WalKeyValueMap map = new WalKeyValueMap(config)) {
            assertArrayEquals("1".getBytes(StandardCharsets.UTF_8), map.get("a").orElseThrow());
            assertArrayEquals("3".getBytes(StandardCharsets.UTF_8), map.get("c").orElseThrow());
        }
    }

    @Test
    void containsKeyAndDeleteReflectState() {
        IoConfig config = config(false);
        try (WalKeyValueMap map = new WalKeyValueMap(config)) {
            assertFalse(map.containsKey("key"));

            map.put("key", "value".getBytes(StandardCharsets.UTF_8));
            assertTrue(map.containsKey("key"));

            assertTrue(map.delete("key"));
            assertFalse(map.delete("key"));
            assertFalse(map.containsKey("key"));
        }
    }
}
