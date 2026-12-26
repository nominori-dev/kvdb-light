package com.nominori.dbms;

import com.nominori.api.Database;
import com.nominori.engine.DatabaseEngine;
import com.nominori.persistence.HashMapKeyValueMap;
import com.nominori.persistence.KeyValueMap;
import com.nominori.persistence.StorageAdapter;
import com.nominori.persistence.io.DiskStore;
import com.nominori.persistence.io.IoConfig;
import com.nominori.serialization.BinarySerializationEngine;
import com.nominori.serialization.SerializationEngine;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Inject;
import org.jboss.logging.Logger;

import java.nio.file.Path;

@ApplicationScoped
public class DatabaseProducer {

    private static final Logger log = Logger.getLogger(DatabaseProducer.class);

    private final KvdbConfig config;
    private KeyValueMap<String, byte[]> keyValueMap;

    @Inject
    public DatabaseProducer(KvdbConfig config) {
        this.config = config;
    }

    @Produces
    @ApplicationScoped
    public Database database() {
        keyValueMap = createKeyValueMap();
        SerializationEngine serializationEngine = new BinarySerializationEngine();
        return new DatabaseEngine(new StorageAdapter(keyValueMap, serializationEngine));
    }

    private KeyValueMap<String, byte[]> createKeyValueMap() {
        if (!config.enabled()) {
            return new HashMapKeyValueMap<>();
        }
        IoConfig ioConfig = new IoConfig(
                Path.of(config.dataDir()),
                config.dbName(),
                config.syncMode(),
                config.walAutoCheckpoint(),
                config.checkpointOnClose());
        DiskStore store = DiskStore.open(ioConfig, config.nativeStore());
        log.debugf("Disk storage engine: %s", store.getClass().getSimpleName());
        return store;
    }

    @PreDestroy
    void shutdown() {
        if (keyValueMap instanceof AutoCloseable closeable) {
            try {
                closeable.close();
            } catch (Exception e) {
                log.warn("Failed to close key-value store", e);
            }
        }
    }
}
