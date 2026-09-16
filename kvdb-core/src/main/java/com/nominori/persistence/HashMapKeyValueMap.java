package com.nominori.persistence;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

// TODO: temporary solution, will be replaced with a custom key-value map implementation
public class HashMapKeyValueMap<K, V> implements KeyValueMap<K, V> {

    private final Map<K, V> map = new HashMap<>();

    @Override
    public void put(K key, V value) {
        map.put(key, value);
    }

    @Override
    public Optional<V> get(K key) {
        return Optional.ofNullable(map.get(key));
    }

    @Override
    public boolean delete(K key) {
        return map.remove(key) != null;
    }

    @Override
    public boolean containsKey(K key) {
        return map.containsKey(key);
    }

    @Override
    public void update(K key, V value) {
        map.put(key, value);
    }
}
