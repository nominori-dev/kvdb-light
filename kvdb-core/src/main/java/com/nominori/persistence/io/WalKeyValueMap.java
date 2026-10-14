package com.nominori.persistence.io;

import com.nominori.persistence.KeyValueMap;
import com.nominori.exception.DatabaseException;
import com.nominori.exception.TransactionException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;

public class WalKeyValueMap implements KeyValueMap<String, byte[]>, AutoCloseable {
    private final Map<String, byte[]> store = new HashMap<>();
    private final IoConfig config;
    private final WalLog wal;
    private final FileChannel lockFile;
    private final FileLock fileLock;
    private final ReentrantLock lock = new ReentrantLock();
    private Map<String, byte[]> backup;
    private final List<Record> pending = new ArrayList<>();
    private boolean closed;
    private boolean failed;

    public WalKeyValueMap(IoConfig config) {
        this.config = config;
        WalLog opened = null;
        FileChannel acquired = null;
        FileLock acquiredLock = null;
        try {
            Files.createDirectories(config.dataDir());
            acquired = FileChannel.open(config.dataDir().resolve(config.dbName() + ".db-lock"),
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            try {
                acquiredLock = acquired.tryLock();
            } catch (OverlappingFileLockException e) {
                throw new IOException("Database is already open", e);
            }
            if (acquiredLock == null) {
                throw new IOException("Database is already open");
            }
            store.putAll(DbSnapshot.read(config.dbFile()));
            opened = WalLog.open(config.walFile(), config.syncMode());
            for (Record record : opened.replayAndTruncate()) apply(record);
            this.wal = opened;
            this.lockFile = acquired;
            this.fileLock = acquiredLock;
        } catch (IOException e) {
            if (opened != null) {
                try { opened.close(); } catch (IOException close) { e.addSuppressed(close); }
            }
            if (acquired != null) {
                try { acquired.close(); } catch (IOException close) { e.addSuppressed(close); }
            }
            throw new DatabaseException("Failed to open key-value store", e);
        }
    }

    private void ensureOpen() {
        if (closed || failed) {
            throw new DatabaseException("Store is closed or unusable; reopen it");
        }
    }

    private void apply(Record record) {
        if (record.op() == RecordCodec.OP_DELETE) store.remove(record.key());
        else store.put(record.key(), record.value());
    }

    private void mutate(Record record) {
        ensureOpen();
        if (backup != null) {
            pending.add(record);
        } else {
            prepareWrite();
            append(record.op(), record.key(), record.value());
        }
        apply(record);
    }

    private void prepareWrite() {
        if (wal.frameCount() >= config.walAutoCheckpoint()) checkpoint();
    }

    private void append(byte op, String key, byte[] value) {
        try {
            wal.append(op, key, value);
        } catch (IOException e) {
            failed = true;
            throw new DatabaseException("Failed to write WAL; reopen the store", e);
        }
    }

    @Override
    public void put(String key, byte[] value) {
        lock.lock();
        try {
            mutate(new Record(RecordCodec.OP_PUT, key, value.clone()));
        } finally {
            lock.unlock();
        }
    }

    @Override
    public Optional<byte[]> get(String key) {
        lock.lock();
        try {
            ensureOpen();
            return Optional.ofNullable(store.get(key)).map(byte[]::clone);
        } finally {
            lock.unlock();
        }
    }

    @Override
    public boolean delete(String key) {
        lock.lock();
        try {
            ensureOpen();
            if (!store.containsKey(key)) {
                return false;
            }
            mutate(new Record(RecordCodec.OP_DELETE, key, null));
            return true;
        } finally {
            lock.unlock();
        }
    }

    @Override
    public boolean containsKey(String key) {
        lock.lock();
        try {
            ensureOpen();
            return store.containsKey(key);
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void update(String key, byte[] value) {
        put(key, value);
    }

    @Override
    public boolean updateIfPresent(String key, byte[] value) {
        lock.lock();
        try {
            ensureOpen();
            if (!store.containsKey(key)) {
                return false;
            }
            mutate(new Record(RecordCodec.OP_PUT, key, value.clone()));
            return true;
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void begin() {
        lock.lock();
        try {
            ensureOpen();
            if (backup != null) {
                throw new TransactionException("Nested transactions are not supported");
            }
            prepareWrite();
            backup = new HashMap<>(store);
        } catch (RuntimeException e) {
            lock.unlock();
            throw e;
        }
    }

    private void requireTransaction() {
        if (!lock.isHeldByCurrentThread() || backup == null)
            throw new TransactionException("No transaction active on this thread");
    }

    @Override
    public void commit() {
        requireTransaction();
        try {
            ensureOpen();
            if (!pending.isEmpty()) append(RecordCodec.OP_BATCH, "", RecordCodec.encodeBatch(pending));
        } catch (IOException | RuntimeException e) {
            store.clear();
            store.putAll(backup);
            if (e instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new DatabaseException("Failed to encode transaction", e);
        } finally {
            backup = null;
            pending.clear();
            lock.unlock();
        }
    }

    @Override
    public void rollback() {
        requireTransaction();
        store.clear();
        store.putAll(backup);
        backup = null;
        pending.clear();
        lock.unlock();
    }

    public void checkpoint() {
        lock.lock();
        try {
            ensureOpen();
            if (backup != null) {
                throw new TransactionException("Cannot checkpoint an active transaction");
            }
            wal.sync();
            DbSnapshot.write(config.dbFile(), store);
            wal.reset();
        } catch (IOException e) {
            failed = true;
            throw new DatabaseException("Failed to checkpoint key-value store; reopen it", e);
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void close() {
        lock.lock();
        try {
            if (closed) return;
            if (backup != null) rollback();
            try {
                if (!failed && config.checkpointOnClose()) checkpoint();
            } finally {
                closed = true;
                try {
                    wal.close();
                    if (!failed && config.checkpointOnClose()) {
                        Files.deleteIfExists(config.walFile());
                        DbSnapshot.syncDirectory(config.walFile());
                    }
                } finally {
                    try {
                        fileLock.release();
                    } finally {
                        lockFile.close();
                    }
                }
            }
        } catch (IOException e) {
            throw new DatabaseException("Failed to close key-value store", e);
        } finally {
            lock.unlock();
        }
    }
}
