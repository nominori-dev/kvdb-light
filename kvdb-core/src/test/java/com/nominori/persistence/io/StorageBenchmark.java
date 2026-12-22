package com.nominori.persistence.io;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;

/** Compares the disk engines. Not a test; see kvdb-native/README.md for how to run it. */
public final class StorageBenchmark {
    private static final int KEYS = 100_000;
    private static final int VALUE_SIZE = 256;
    private static final int ROUNDS = 7;

    private StorageBenchmark() {
    }

    @FunctionalInterface
    private interface Body {
        void run(DiskStore store);
    }

    public static void main(String[] args) throws Exception {
        String[] names = {"put, no sync", "put, FULL sync", "get", "1-write transaction", "checkpoint",
                "open from WAL", "open from snapshot"};
        double[][][] times = new double[names.length][2][ROUNDS];
        // Alternate engines each round so drift affects both; the first round only warms up.
        for (int round = -1; round < ROUNDS; round++) {
            for (int engine = 0; engine < 2; engine++) {
                double[] measured = round(engine == 0 ? NativeMode.OFF : NativeMode.REQUIRED);
                for (int i = 0; round >= 0 && i < names.length; i++) times[i][engine][round] = measured[i];
            }
        }
        System.out.printf("%d keys, %d-byte values, median of %d rounds%n", KEYS, VALUE_SIZE, ROUNDS);
        for (int i = 0; i < names.length; i++) {
            double java = median(times[i][0]);
            double rust = median(times[i][1]);
            System.out.printf(Locale.ROOT, "%-22s java %10.2f us   rust %10.2f us   %6.1fx%n",
                    names[i], java, rust, java / rust);
        }
    }

    private static double median(double[] values) {
        Arrays.sort(values);
        return values[values.length / 2];
    }

    /** Microseconds per operation, in the order of the names above. */
    private static double[] round(NativeMode mode) throws Exception {
        Path directory = Files.createTempDirectory(Path.of(System.getProperty("bench.dir", ".")), "bench");
        String[] keys = new String[KEYS];
        for (int i = 0; i < KEYS; i++) keys[i] = "user_" + i;
        byte[] value = new byte[VALUE_SIZE];
        IoConfig noSync = new IoConfig(directory, "bench", SyncMode.OFF, Integer.MAX_VALUE, false);
        IoConfig full = new IoConfig(directory, "full", SyncMode.FULL, Integer.MAX_VALUE, false);
        double[] result = new double[7];
        try {
            result[0] = with(noSync, mode, KEYS, store -> {
                for (String key : keys) store.put(key, value);
            });
            result[1] = with(full, mode, 200, store -> {
                for (int i = 0; i < 200; i++) store.put(keys[i], value);
            });
            result[5] = open(noSync, mode);
            result[2] = with(noSync, mode, KEYS, store -> {
                for (String key : keys) if (store.get(key).isEmpty()) throw new AssertionError(key);
            });
            result[3] = with(noSync, mode, 20, store -> {
                for (int i = 0; i < 20; i++) {
                    store.begin();
                    store.put(keys[i], value);
                    store.commit();
                }
            });
            result[4] = with(noSync, mode, 1, DiskStore::checkpoint);
            result[6] = open(noSync, mode);
            return result;
        } finally {
            try (var files = Files.list(directory)) {
                for (Path file : files.toList()) Files.delete(file);
            }
            Files.delete(directory);
        }
    }

    private static double with(IoConfig config, NativeMode mode, int operations, Body body) {
        try (DiskStore store = DiskStore.open(config, mode)) {
            long start = System.nanoTime();
            body.run(store);
            return (System.nanoTime() - start) / 1e3 / operations;
        }
    }

    private static double open(IoConfig config, NativeMode mode) {
        long start = System.nanoTime();
        DiskStore store = DiskStore.open(config, mode);
        double elapsed = (System.nanoTime() - start) / 1e3;
        store.close();
        return elapsed;
    }
}
