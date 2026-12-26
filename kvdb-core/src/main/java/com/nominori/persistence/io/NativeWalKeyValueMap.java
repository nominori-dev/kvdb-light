package com.nominori.persistence.io;

import com.nominori.exception.DatabaseException;
import com.nominori.exception.TransactionException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Disk store whose map, log and snapshots live in Rust. Behaves like {@link WalKeyValueMap}.
 *
 * <p>This class owns locking, transaction ownership and the handle's lifetime.
 */
public final class NativeWalKeyValueMap implements DiskStore {
    private final IoConfig config;
    private final DatabaseLock databaseLock;
    private final long handle;
    private final ReentrantLock lock = new ReentrantLock();
    private boolean inTransaction;
    private boolean grouping;
    private boolean closed;
    private boolean failed;

    public NativeWalKeyValueMap(IoConfig config) {
        if (!NativeStore.isAvailable()) {
            throw new DatabaseException("Native store is unavailable", NativeStore.loadFailure());
        }
        this.config = config;
        DatabaseLock acquired = null;
        try {
            acquired = DatabaseLock.acquire(config);
            this.handle = NativeStore.open(config.dbFile().toString(), config.walFile().toString(),
                    config.syncMode() == SyncMode.FULL, config.walAutoCheckpoint());
            this.databaseLock = acquired;
        } catch (IOException e) {
            if (acquired != null) {
                try { acquired.close(); } catch (IOException close) { e.addSuppressed(close); }
            }
            throw new DatabaseException("Failed to open key-value store", e);
        }
    }

    @FunctionalInterface
    private interface Call<T> {
        T run() throws IOException;
    }

    private <T> T locked(Call<T> call) {
        lock.lock();
        try {
            return callNative(call);
        } finally {
            lock.unlock();
        }
    }

    /** Runs {@code call} with the lock held; an I/O error makes the store unusable. */
    private <T> T callNative(Call<T> call) {
        if (closed || failed) {
            throw new DatabaseException("Store is closed or unusable; reopen it");
        }
        try {
            return call.run();
        } catch (IOException e) {
            failed = true;
            throw new DatabaseException("Key-value store I/O failed; reopen the store", e);
        }
    }

    private static byte[] bytes(String key) {
        return key.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public void put(String key, byte[] value) {
        byte[] keyBytes = bytes(key);
        Objects.requireNonNull(value, "value");
        locked(() -> {
            NativeStore.put(handle, keyBytes, value);
            return null;
        });
    }

    @Override
    public Optional<byte[]> get(String key) {
        byte[] keyBytes = bytes(key);
        return Optional.ofNullable(locked(() -> NativeStore.get(handle, keyBytes)));
    }

    @Override
    public boolean delete(String key) {
        byte[] keyBytes = bytes(key);
        return locked(() -> NativeStore.delete(handle, keyBytes));
    }

    @Override
    public boolean containsKey(String key) {
        byte[] keyBytes = bytes(key);
        return locked(() -> NativeStore.contains(handle, keyBytes));
    }

    @Override
    public void update(String key, byte[] value) {
        put(key, value);
    }

    @Override
    public boolean updateIfPresent(String key, byte[] value) {
        byte[] keyBytes = bytes(key);
        Objects.requireNonNull(value, "value");
        return locked(() -> NativeStore.update(handle, keyBytes, value));
    }

    @Override
    public void begin() {
        lock.lock();
        try {
            if (inTransaction) {
                throw new TransactionException("Nested transactions are not supported");
            }
            callNative(() -> {
                NativeStore.begin(handle);
                return null;
            });
            inTransaction = true;
        } catch (RuntimeException e) {
            lock.unlock();
            throw e;
        }
    }

    private void requireTransaction() {
        if (!lock.isHeldByCurrentThread() || !inTransaction) {
            throw new TransactionException("No transaction active on this thread");
        }
    }

    @Override
    public void commit() {
        requireTransaction();
        try {
            callNative(() -> {
                NativeStore.commit(handle);
                return null;
            });
        } finally {
            inTransaction = false;
            lock.unlock();
        }
    }

    @Override
    public void rollback() {
        requireTransaction();
        try {
            if (!failed) {
                callNative(() -> {
                    NativeStore.rollback(handle);
                    return null;
                });
            }
        } finally {
            inTransaction = false;
            lock.unlock();
        }
    }

    @Override
    public void group(Runnable work) {
        lock.lock();
        try {
            if (grouping || closed || failed) {
                work.run();
                return;
            }
            callNative(() -> {
                NativeStore.beginGroup(handle);
                return null;
            });
            grouping = true;
            try {
                work.run();
            } finally {
                grouping = false;
                endGroup();
            }
        } finally {
            lock.unlock();
        }
    }

    /** Runs even after a failed write: earlier writes of the group still need their sync. */
    private void endGroup() {
        if (closed) return;
        try {
            NativeStore.endGroup(handle);
        } catch (IOException e) {
            failed = true;
            throw new DatabaseException("Failed to sync WAL; reopen the store", e);
        }
    }

    @Override
    public void checkpoint() {
        locked(() -> {
            if (inTransaction) {
                throw new TransactionException("Cannot checkpoint an active transaction");
            }
            NativeStore.checkpoint(handle);
            return null;
        });
    }

    @Override
    public void close() {
        lock.lock();
        try {
            if (closed) return;
            if (inTransaction) rollback();
            try {
                if (!failed && config.checkpointOnClose()) checkpoint();
            } finally {
                closed = true;
                NativeStore.close(handle);
                try {
                    if (!failed && config.checkpointOnClose()) {
                        Files.deleteIfExists(config.walFile());
                        DbSnapshot.syncDirectory(config.walFile());
                    }
                } finally {
                    databaseLock.close();
                }
            }
        } catch (IOException e) {
            throw new DatabaseException("Failed to close key-value store", e);
        } finally {
            lock.unlock();
        }
    }
}
