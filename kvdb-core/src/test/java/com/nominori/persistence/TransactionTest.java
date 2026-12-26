package com.nominori.persistence;

import com.nominori.api.Database;
import com.nominori.engine.DatabaseEngine;
import com.nominori.exception.RecordNotFoundException;
import com.nominori.exception.TransactionException;
import com.nominori.model.Key;
import com.nominori.persistence.io.DiskStore;
import com.nominori.persistence.io.IoConfig;
import com.nominori.persistence.io.NativeMode;
import com.nominori.persistence.io.SyncMode;
import com.nominori.persistence.io.NativeTestSupport;
import com.nominori.serialization.BinarySerializationEngine;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class TransactionTest {
    @TempDir Path directory;

    private KeyValueMap<String, byte[]> map(String engine) {
        IoConfig config = new IoConfig(directory, "test", SyncMode.FULL, 2, false);
        return switch (engine) {
            case "heap" -> new HashMapKeyValueMap<>();
            case "java" -> DiskStore.open(config, NativeMode.OFF);
            default -> {
                assumeTrue(NativeTestSupport.available(), "native library not built");
                yield DiskStore.open(config, NativeMode.REQUIRED);
            }
        };
    }

    private void close(KeyValueMap<String, byte[]> map) throws Exception {
        if (map instanceof AutoCloseable resource) resource.close();
    }

    @ParameterizedTest
    @ValueSource(strings = {"heap", "java", "native"})
    void commitAndRollbackThroughDatabaseApi(String engine) throws Exception {
        var map = map(engine);
        try {
            Database db = new DatabaseEngine(new StorageAdapter(map, new BinarySerializationEngine()));
            Key first = new Key("first", null);
            Key second = new Key("second", null);
            db.put(first, "original");
            db.begin();
            db.update(first, "changed");
            db.put(second, 42);
            assertEquals("changed", db.get(first).value());
            db.rollback();
            assertEquals("original", db.get(first).value());
            assertThrows(RecordNotFoundException.class, () -> db.get(second));
            db.begin();
            db.delete(first);
            db.put(second, 42);
            db.commit();
            assertThrows(RecordNotFoundException.class, () -> db.get(first));
            assertEquals(42, db.get(second).value());
        } finally { close(map); }
    }

    @ParameterizedTest
    @ValueSource(strings = {"heap", "java", "native"})
    void rejectsInvalidLifecycleWithoutLosingActiveTransaction(String engine) throws Exception {
        var map = map(engine);
        try {
            assertThrows(TransactionException.class, map::commit);
            assertThrows(TransactionException.class, map::rollback);
            map.begin();
            assertThrows(TransactionException.class, map::begin);
            map.put("key", new byte[]{1});
            map.commit();
            map.begin();
            map.commit();
            assertArrayEquals(new byte[]{1}, map.get("key").orElseThrow());
        } finally { close(map); }
    }

    @ParameterizedTest
    @ValueSource(strings = {"heap", "java", "native"})
    void readersWaitForRollbackAndWrongThreadCannotCommit(String engine) throws Exception {
        var map = map(engine);
        try (var executor = Executors.newSingleThreadExecutor()) {
            map.put("key", new byte[]{1});
            map.begin();
            try {
                map.put("key", new byte[]{2});
                executor.submit(() -> assertThrows(TransactionException.class, map::commit)).get(2, TimeUnit.SECONDS);
                CountDownLatch started = new CountDownLatch(1);
                var read = executor.submit(() -> {
                    started.countDown();
                    return map.get("key").orElseThrow();
                });
                assertTrue(started.await(2, TimeUnit.SECONDS));
                assertThrows(TimeoutException.class, () -> read.get(100, TimeUnit.MILLISECONDS));
                map.rollback();
                assertArrayEquals(new byte[]{1}, read.get(2, TimeUnit.SECONDS));
            } catch (Throwable e) {
                try { map.rollback(); } catch (TransactionException ignored) { }
                throw e;
            }
        } finally { close(map); }
    }

    @ParameterizedTest
    @ValueSource(strings = {"heap", "java", "native"})
    void updateIfPresentDoesNotCreateMissingKeys(String engine) throws Exception {
        var map = map(engine);
        try {
            assertFalse(map.updateIfPresent("absent", new byte[]{1}));
            assertFalse(map.containsKey("absent"));
        } finally { close(map); }
    }
}
