package com.nominori.engine;

import com.nominori.api.Database;
import com.nominori.model.Entry;
import com.nominori.model.Key;
import com.nominori.persistence.StorageAdapter;

import java.time.Duration;
import java.util.Optional;

public class DatabaseEngine<V> implements Database<V> {

    private final StorageAdapter<V> storageAdapter;

    public DatabaseEngine(StorageAdapter<V> storageAdapter) {
        this.storageAdapter = storageAdapter;
    }

    @Override
    public void put(Key key, V value) {
        storageAdapter.put(Entry.of(key, value));
    }

    @Override
    public void put(Key key, V value, Duration ttl) {
        storageAdapter.put(Entry.of(key, value, ttl));
    }

    @Override
    public Optional<Entry<V>> get(Key key) {
        Optional<Entry<V>> entry = storageAdapter.get(key);
        if (entry.isPresent() && entry.get().isExpired()) {
            storageAdapter.delete(key);
            return Optional.empty();
        }
        return entry;
    }

    @Override
    public boolean delete(Key key) {
        return storageAdapter.delete(key);
    }

    @Override
    public void update(Key key, V value) {
        storageAdapter.update(Entry.of(key, value));
    }
}
