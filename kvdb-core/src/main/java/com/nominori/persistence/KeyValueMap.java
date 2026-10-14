package com.nominori.persistence;

import java.util.Optional;

public interface KeyValueMap<K, V> {

    void put(K key, V value);

    Optional<V> get(K key);

    boolean delete(K key);

    boolean containsKey(K key);

    void update(K key, V value);

    boolean updateIfPresent(K key, V value);
    /** Begins a transaction owned by this thread. Other threads block until it ends. */
    void begin();

    /** Atomically commits the current thread's transaction. */
    void commit();

    /** Discards the current thread's transaction. */
    void rollback();
}
