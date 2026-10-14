package com.nominori.persistence;

import com.nominori.exception.TransactionException;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;

public class HashMapKeyValueMap<K, V> implements KeyValueMap<K, V> {
    private final Map<K, V> map = new HashMap<>();
    private final ReentrantLock lock = new ReentrantLock();
    private Map<K, V> backup;

    @Override
    public void put(K key, V value) {
        lock.lock();
        try {
            map.put(key, value);
        } finally {
            lock.unlock();
        }
    }

    @Override
    public Optional<V> get(K key) {
        lock.lock();
        try {
            return Optional.ofNullable(map.get(key));
        } finally {
            lock.unlock();
        }
    }

    @Override
    public boolean delete(K key) {
        lock.lock();
        try {
            return map.remove(key) != null;
        } finally {
            lock.unlock();
        }
    }

    @Override
    public boolean containsKey(K key) {
        lock.lock();
        try {
            return map.containsKey(key);
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void update(K key, V value) {
        put(key, value);
    }

    @Override
    public boolean updateIfPresent(K key, V value) {
        lock.lock();
        try {
            if (!map.containsKey(key)) {
                return false;
            }
            map.put(key, value);
            return true;
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void begin() {
        lock.lock();
        if (backup != null) {
            lock.unlock();
            throw new TransactionException("Nested transactions are not supported");
        }
        backup = new HashMap<>(map);
    }

    @Override
    public void commit() {
        requireTransaction();
        backup = null;
        lock.unlock();
    }

    @Override
    public void rollback() {
        requireTransaction();
        map.clear();
        map.putAll(backup);
        backup = null;
        lock.unlock();
    }

    private void requireTransaction() {
        if (!lock.isHeldByCurrentThread() || backup == null)
            throw new TransactionException("No transaction active on this thread");
    }
}
