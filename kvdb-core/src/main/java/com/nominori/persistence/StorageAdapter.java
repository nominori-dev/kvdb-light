package com.nominori.persistence;

import com.nominori.model.Entry;
import com.nominori.model.Key;
import com.nominori.serialization.SerializationEngine;

import java.util.Optional;

public class StorageAdapter {

    private final KeyValueMap<String, byte[]> keyValueMap;
    private final SerializationEngine serializationEngine;

    public StorageAdapter(KeyValueMap<String, byte[]> keyValueMap, SerializationEngine serializationEngine) {
        this.keyValueMap = keyValueMap;
        this.serializationEngine = serializationEngine;
    }

    public void put(Entry<Object> entry) {
        keyValueMap.put(entry.key().getName(), serializationEngine.serialize(entry));
    }

    public Optional<Entry<Object>> get(Key key) {
        return keyValueMap.get(key.getName())
                .map(this::deserialize);
    }

    public boolean delete(Key key) {
        return keyValueMap.delete(key.getName());
    }

    public boolean update(Entry<Object> entry) {
        return keyValueMap.updateIfPresent(entry.key().getName(), serializationEngine.serialize(entry));
    }

    public void begin() {
        keyValueMap.begin();
    }
    public void commit() {
        keyValueMap.commit();
    }
    public void rollback() {
        keyValueMap.rollback();
    }
    public void group(Runnable work) {
        keyValueMap.group(work);
    }

    @SuppressWarnings("unchecked")
    private Entry<Object> deserialize(byte[] bytes) {
        return (Entry<Object>) serializationEngine.deserialize(bytes);
    }
}
