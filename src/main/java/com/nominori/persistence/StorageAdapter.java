package com.nominori.persistence;

import com.nominori.model.Entry;
import com.nominori.model.Key;
import com.nominori.serialization.SerializationEngine;

import java.util.Optional;

public class StorageAdapter<V> {

    private final KeyValueMap<String, byte[]> keyValueMap;
    private final SerializationEngine serializationEngine;

    public StorageAdapter(KeyValueMap<String, byte[]> keyValueMap, SerializationEngine serializationEngine) {
        this.keyValueMap = keyValueMap;
        this.serializationEngine = serializationEngine;
    }

    public void put(Entry<V> entry) {
        keyValueMap.put(entry.key().getName(), serialize(entry));
    }

    public Optional<Entry<V>> get(Key key) {
        return keyValueMap.get(key.getName())
                .map(this::deserialize);
    }

    public boolean delete(Key key) {
        return keyValueMap.delete(key.getName());
    }

    public void update(Entry<V> entry) {
        Key key = entry.key();
        if (!keyValueMap.containsKey(key.getName())) {
            // TODO: implement custom exception with proper message
            throw new RuntimeException("Update failed: key not found: " + key.getName());
        }
        keyValueMap.update(key.getName(), serialize(entry));
    }

    @SuppressWarnings("unchecked")
    private byte[] serialize(Entry<V> entry) {
        return serializationEngine.serialize(entry);
    }

    @SuppressWarnings("unchecked")
    private Entry<V> deserialize(byte[] bytes) {
        return (Entry<V>) serializationEngine.deserialize(bytes);
    }
}
