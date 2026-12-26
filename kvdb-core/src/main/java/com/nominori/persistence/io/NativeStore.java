package com.nominori.persistence.io;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * JNI binding to the {@code kvdb-native} Rust crate.
 *
 * <p>Handles are raw pointers: use one from a single thread at a time and never after {@link #close}.
 * An {@link IOException} means the store must not be used again, except to close it.
 */
final class NativeStore {

    private static final Throwable LOAD_FAILURE = load();

    private NativeStore() {
    }

    static boolean isAvailable() {
        return LOAD_FAILURE == null;
    }

    static Throwable loadFailure() {
        return LOAD_FAILURE;
    }

    private static Throwable load() {
        // Must match the resource targetPath in the "rust" profile of kvdb-core/pom.xml.
        String resource = "/native/" + System.getProperty("os.name") + "-" + System.getProperty("os.arch")
                + "/" + System.mapLibraryName("kvdb_native");
        try (InputStream library = NativeStore.class.getResourceAsStream(resource)) {
            if (library == null) {
                return new FileNotFoundException("No bundled library " + resource);
            }
            // A fresh file per load: the JVM refuses one path in two class loaders.
            Path file = Files.createTempFile("kvdb_native", null);
            try {
                Files.copy(library, file, StandardCopyOption.REPLACE_EXISTING);
                System.load(file.toString());
            } finally {
                Files.deleteIfExists(file);
            }
            return null;
        } catch (IOException | LinkageError e) {
            return e;
        }
    }

    static native long open(String snapshot, String wal, boolean syncWrites, int checkpointAfter) throws IOException;

    static native void close(long handle);

    static native byte[] get(long handle, byte[] key) throws IOException;

    static native boolean contains(long handle, byte[] key) throws IOException;

    static native void put(long handle, byte[] key, byte[] value) throws IOException;

    static native boolean update(long handle, byte[] key, byte[] value) throws IOException;

    static native boolean delete(long handle, byte[] key) throws IOException;

    static native void begin(long handle) throws IOException;

    static native void commit(long handle) throws IOException;

    static native void rollback(long handle) throws IOException;

    /** Lets writes skip their own sync until {@link #endGroup}. */
    static native void beginGroup(long handle) throws IOException;

    static native void endGroup(long handle) throws IOException;

    static native void checkpoint(long handle) throws IOException;
}
