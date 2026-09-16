package com.nominori.dbms;

import com.nominori.api.Database;
import com.nominori.engine.DatabaseEngine;
import com.nominori.persistence.HashMapKeyValueMap;
import com.nominori.persistence.KeyValueMap;
import com.nominori.persistence.StorageAdapter;
import com.nominori.serialization.JavaSerializationEngine;
import com.nominori.serialization.SerializationEngine;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;

@ApplicationScoped
public class DatabaseProducer {

    @Produces
    @ApplicationScoped
    public Database database() {
        KeyValueMap<String, byte[]> keyValueMap = new HashMapKeyValueMap<>();
        SerializationEngine serializationEngine = new JavaSerializationEngine();
        return new DatabaseEngine(new StorageAdapter(keyValueMap, serializationEngine));
    }
}
