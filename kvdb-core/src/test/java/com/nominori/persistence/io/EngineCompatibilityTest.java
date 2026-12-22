package com.nominori.persistence.io;

import com.nominori.exception.DatabaseException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/** The two engines must be interchangeable on the same files. */
@EnabledIf("com.nominori.persistence.io.NativeTestSupport#available")
class EngineCompatibilityTest {
    @TempDir Path directory;

    private IoConfig config(String name) {
        return new IoConfig(directory, name, SyncMode.OFF, 50, false);
    }

    private static void change(DiskStore store, Map<String, byte[]> expected, Random random) {
        String key = "ключ-" + random.nextInt(40);
        if (random.nextInt(4) == 0) {
            assertEquals(expected.remove(key) != null, store.delete(key));
        } else {
            byte[] value = new byte[random.nextInt(300)];
            random.nextBytes(value);
            store.put(key, value);
            expected.put(key, value);
        }
    }

    private static void assertContents(Map<String, byte[]> expected, DiskStore store) {
        for (int i = 0; i < 40; i++) {
            String key = "ключ-" + i;
            assertArrayEquals(expected.get(key), store.get(key).orElse(null), key);
        }
    }

    @Test
    void alternatingEnginesKeepOneDatabase() {
        Random random = new Random(42);
        Map<String, byte[]> expected = new HashMap<>();
        for (int round = 0; round < 40; round++) {
            NativeMode mode = round % 2 == 0 ? NativeMode.REQUIRED : NativeMode.OFF;
            try (DiskStore store = DiskStore.open(config("shared"), mode)) {
                assertContents(expected, store);
                for (int i = 0; i < 30; i++) change(store, expected, random);
                store.begin();
                for (int i = 0; i < 10; i++) change(store, expected, random);
                store.commit();
                store.begin();
                Map<String, byte[]> discarded = new HashMap<>(expected);
                for (int i = 0; i < 10; i++) change(store, discarded, random);
                store.rollback();
                assertContents(expected, store);
            }
        }
    }

    @Test
    void sameOperationsWriteIdenticalFiles() throws Exception {
        for (NativeMode mode : new NativeMode[]{NativeMode.OFF, NativeMode.REQUIRED}) {
            try (DiskStore store = DiskStore.open(config(mode.name()), mode)) {
                Random random = new Random(7);
                for (int i = 0; i < 120; i++) change(store, new HashMap<>(contents(store)), random);
                store.begin();
                store.put("batch", new byte[]{1});
                store.delete("batch");
                store.commit();
            }
        }
        for (var file : Map.of(config("OFF").dbFile(), config("REQUIRED").dbFile(),
                config("OFF").walFile(), config("REQUIRED").walFile()).entrySet()) {
            assertArrayEquals(Files.readAllBytes(file.getKey()), Files.readAllBytes(file.getValue()));
        }
    }

    private static Map<String, byte[]> contents(DiskStore store) {
        Map<String, byte[]> contents = new HashMap<>();
        for (int i = 0; i < 40; i++) {
            String key = "ключ-" + i;
            store.get(key).ifPresent(value -> contents.put(key, value));
        }
        return contents;
    }

    @Test
    void enginesRecoverTheSameRecordsFromDamagedLogs() throws Exception {
        IoConfig source = config("source");
        try (DiskStore store = DiskStore.open(source, NativeMode.OFF)) {
            for (int i = 0; i < 5; i++) store.put("ключ-" + i, new byte[]{(byte) i});
            store.begin();
            store.put("ключ-0", new byte[]{9});
            store.delete("ключ-1");
            store.commit();
        }
        byte[] log = Files.readAllBytes(source.walFile());
        for (int index = 16; index < log.length; index++) {
            byte[] damaged = log.clone();
            damaged[index] ^= 0x41;
            assertSameRecovery(damaged, "flipped byte " + index);
            assertSameRecovery(Arrays.copyOf(log, index), "length " + index);
        }
    }

    private void assertSameRecovery(byte[] log, String message) throws Exception {
        Files.write(config("OFF").walFile(), log);
        Files.write(config("REQUIRED").walFile(), log);
        try (DiskStore java = DiskStore.open(config("OFF"), NativeMode.OFF);
             DiskStore rust = DiskStore.open(config("REQUIRED"), NativeMode.REQUIRED)) {
            for (int i = 0; i < 5; i++) {
                assertArrayEquals(java.get("ключ-" + i).orElse(null), rust.get("ключ-" + i).orElse(null), message);
            }
        }
        assertArrayEquals(Files.readAllBytes(config("OFF").walFile()),
                Files.readAllBytes(config("REQUIRED").walFile()), message);
    }

    @Test
    void enginesExcludeEachOther() {
        try (DiskStore ignored = DiskStore.open(config("locked"), NativeMode.REQUIRED)) {
            assertThrows(DatabaseException.class, () -> DiskStore.open(config("locked"), NativeMode.OFF));
        }
    }

    @Test
    void closedNativeStoreRejectsUse() {
        DiskStore store = DiskStore.open(config("closed"), NativeMode.REQUIRED);
        store.close();
        store.close();
        assertThrows(DatabaseException.class, () -> store.get("key"));
        assertThrows(DatabaseException.class, () -> store.put("key", new byte[0]));
        assertThrows(DatabaseException.class, store::begin);
    }
}
