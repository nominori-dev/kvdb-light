package com.nominori.persistence.io;

import com.nominori.exception.DatabaseException;
import com.nominori.persistence.KeyValueMap;

/** A key-value map persisted to a snapshot and a write-ahead log. */
public interface DiskStore extends KeyValueMap<String, byte[]>, AutoCloseable {

    /** Writes a new snapshot and starts an empty log. */
    void checkpoint();

    @Override
    void close();

    /** Opens the store with the engine selected by {@code mode}. Both engines share one file format. */
    static DiskStore open(IoConfig config, NativeMode mode) {
        if (mode != NativeMode.OFF && NativeStore.isAvailable()) {
            return new NativeWalKeyValueMap(config);
        }
        if (mode == NativeMode.REQUIRED) {
            throw new DatabaseException("Native store is unavailable", NativeStore.loadFailure());
        }
        return new WalKeyValueMap(config);
    }
}
