package com.nominori.engine;

import com.nominori.api.Database;
import com.nominori.exception.RecordNotFoundException;
import com.nominori.model.Entry;
import com.nominori.model.Key;
import com.nominori.persistence.StorageAdapter;

import java.time.Duration;

public class DatabaseEngine implements Database {

    private final StorageAdapter storageAdapter;

    public DatabaseEngine(StorageAdapter storageAdapter) {
        this.storageAdapter = storageAdapter;
    }

    @Override
    public void put(Key key, Object value) {
        storageAdapter.put(Entry.of(key, value));
    }

    @Override
    public void put(Key key, Object value, Duration ttl) {
        storageAdapter.put(Entry.of(key, value, ttl));
    }

    @Override
    public Entry<Object> get(Key key) {
        return storageAdapter.get(key)
                .map(entry -> {
                    if (entry.isExpired()) {
                        storageAdapter.delete(key);
                        return null;
                    }
                    return entry;
                })
                .orElseThrow(() -> new RecordNotFoundException("Record not found: " + key.getName()));
    }

    @Override
    public boolean delete(Key key) {
        return storageAdapter.delete(key);
    }

    @Override
    public void update(Key key, Object value) {
        if (!storageAdapter.update(Entry.of(key, value))) {
            throw new RecordNotFoundException("Record not found: " + key.getName());
        }
    }
    @Override
    public void begin() {
        storageAdapter.begin();
    }

    @Override
    public void commit() {
        storageAdapter.commit();
    }

    @Override
    public void rollback() {
        storageAdapter.rollback();
    }

    @Override
    public void group(Runnable work) {
        storageAdapter.group(work);
    }
}
