package com.nominori.dbms;

import com.nominori.persistence.io.NativeMode;
import com.nominori.persistence.io.SyncMode;
import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

@ConfigMapping(prefix = "kvdb")
public interface KvdbConfig {

    @WithDefault("false")
    boolean enabled();

    @WithDefault("./data")
    String dataDir();

    @WithDefault("kvdb")
    String dbName();

    @WithDefault("FULL")
    SyncMode syncMode();

    @WithDefault("1000")
    int walAutoCheckpoint();

    @WithDefault("true")
    boolean checkpointOnClose();

    @WithDefault("AUTO")
    NativeMode nativeStore();
}
