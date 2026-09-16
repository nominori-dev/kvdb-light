package com.nominori.persistence.io;

import com.nominori.persistence.KeyValueMap;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;

public class WalKeyValueMap implements KeyValueMap<String, byte[]>, AutoCloseable {

    private final Map<String, byte[]> store = new HashMap<>();
    private final IoConfig config;
    private final WalLog wal;
    private final ReentrantLock lock = new ReentrantLock();

    public WalKeyValueMap(IoConfig config) {
        this.config = config;
        try {
            Files.createDirectories(config.dataDir());
            store.putAll(DbSnapshot.read(config.dbFile()));
            this.wal = WalLog.open(config.walFile(), config.syncMode());
            for (Record record : wal.replayAndTruncate()) {
                apply(record);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to open key-value store", e);
        }
    }

    private void apply(Record record) {
        if (record.op() == RecordCodec.OP_DELETE) {
            store.remove(record.key());
        } else {
            store.put(record.key(), record.value());
        }
    }

    @Override
    public void put(String key, byte[] value) {
        lock.lock();
        try {
            store.put(key, value);
            append(RecordCodec.OP_PUT, key, value);
        } finally {
            lock.unlock();
        }
    }

    @Override
    public Optional<byte[]> get(String key) {
        lock.lock();
        try {
            return Optional.ofNullable(store.get(key));
        } finally {
            lock.unlock();
        }
    }

    @Override
    public boolean delete(String key) {
        lock.lock();
        try {
            if (store.remove(key) == null) {
                return false;
            }
            append(RecordCodec.OP_DELETE, key, null);
            return true;
        } finally {
            lock.unlock();
        }
    }

    @Override
    public boolean containsKey(String key) {
        lock.lock();
        try {
            return store.containsKey(key);
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void update(String key, byte[] value) {
        lock.lock();
        try {
            store.put(key, value);
            append(RecordCodec.OP_PUT, key, value);
        } finally {
            lock.unlock();
        }
    }

    private void append(byte op, String key, byte[] value) {
        try {
            wal.append(op, key, value);
            if (wal.frameCount() >= config.walAutoCheckpoint()) {
                checkpoint();
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to write write-ahead log", e);
        }
    }

    public void checkpoint() {
        lock.lock();
        try {
            wal.sync();
            DbSnapshot.write(config.dbFile(), store);
            wal.reset();
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to checkpoint key-value store", e);
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void close() {
        lock.lock();
        try {
            if (config.checkpointOnClose()) {
                checkpoint();
            }
            wal.close();
            if (config.checkpointOnClose()) {
                Files.deleteIfExists(config.walFile());
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to close key-value store", e);
        } finally {
            lock.unlock();
        }
    }
}
