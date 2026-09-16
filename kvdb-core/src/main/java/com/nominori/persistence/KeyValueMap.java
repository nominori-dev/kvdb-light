package com.nominori.persistence;

import java.util.Optional;

public interface KeyValueMap<K, V> {

    void put(K key, V value);

    Optional<V> get(K key);

    boolean delete(K key);

    boolean containsKey(K key);

    void update(K key, V value);
}
