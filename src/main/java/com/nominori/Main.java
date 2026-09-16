package com.nominori;

import com.nominori.api.Database;
import com.nominori.engine.DatabaseEngine;
import com.nominori.model.Key;
import com.nominori.persistence.HashMapKeyValueMap;
import com.nominori.persistence.KeyValueMap;
import com.nominori.persistence.StorageAdapter;
import com.nominori.serialization.JavaSerializationEngine;
import com.nominori.serialization.SerializationEngine;

import java.time.Instant;

//TIP To <b>Run</b> code, press <shortcut actionId="Run"/> or
// click the <icon src="AllIcons.Actions.Execute"/> icon in the gutter.
public class Main {

    private final SerializationEngine serializationEngine = new JavaSerializationEngine();
    private final KeyValueMap<String, byte[]> keyValueMap = new HashMapKeyValueMap<>();
    private final StorageAdapter storageAdapter = new StorageAdapter(keyValueMap, serializationEngine);
    private final Database database = new DatabaseEngine(storageAdapter);


    private void runtimeTest() {
        System.out.println("PUT ('key':'value')");
        try {
            database.put(new Key("key", null), "value");
        } catch (Exception e) {
            System.err.println("Error during PUT operation: " + e.getMessage());
            return;
        }

        System.out.println("GET ('key')");
        try {
            var entry = database.get(new Key("key", null));
            System.out.println("Retrieved value: " + entry.value());
        } catch (Exception e) {
            System.err.println("Error during GET operation: " + e.getMessage());
            return;
        }

        System.out.println("DELETE ('key')");
        try {
            database.delete(new Key("key", null));
        } catch (Exception e) {
            System.err.println("Error during delete operation: " + e.getMessage());
        }

    }

    public static void main(String[] args) {
        new Main().runtimeTest();
    }
}