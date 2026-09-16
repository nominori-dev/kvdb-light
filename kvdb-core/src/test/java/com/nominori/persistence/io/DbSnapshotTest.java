package com.nominori.persistence.io;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DbSnapshotTest {

    @TempDir
    Path tempDir;

    @Test
    void writeThenReadRoundTrips() throws IOException {
        Path file = tempDir.resolve("kvdb.db");
        Map<String, byte[]> data = Map.of(
                "b", "2".getBytes(StandardCharsets.UTF_8),
                "a", "1".getBytes(StandardCharsets.UTF_8));

        DbSnapshot.write(file, data);
        Map<String, byte[]> result = DbSnapshot.read(file);

        assertEquals(data.size(), result.size());
        assertArrayEquals(data.get("a"), result.get("a"));
        assertArrayEquals(data.get("b"), result.get("b"));
    }

    @Test
    void readMissingFileReturnsEmpty() throws IOException {
        assertTrue(DbSnapshot.read(tempDir.resolve("missing.db")).isEmpty());
    }

    @Test
    void writeEmptyMap() throws IOException {
        Path file = tempDir.resolve("kvdb.db");

        DbSnapshot.write(file, Map.of());

        assertTrue(DbSnapshot.read(file).isEmpty());
    }

    @Test
    void writeLeavesNoTemporaryFile() throws IOException {
        Path file = tempDir.resolve("kvdb.db");
        DbSnapshot.write(file, Map.of("k", "v".getBytes(StandardCharsets.UTF_8)));

        assertTrue(Files.exists(file));
        assertTrue(!Files.exists(tempDir.resolve("kvdb.db.tmp")));
    }

    @Test
    void readCorruptMagicThrows() throws IOException {
        Path file = tempDir.resolve("kvdb.db");
        DbSnapshot.write(file, Map.of("k", "v".getBytes(StandardCharsets.UTF_8)));
        byte[] bytes = Files.readAllBytes(file);
        bytes[0] ^= 0x01;
        Files.write(file, bytes);

        assertThrows(IOException.class, () -> DbSnapshot.read(file));
    }
}
