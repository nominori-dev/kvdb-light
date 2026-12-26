package com.nominori.dbms;

import com.nominori.persistence.io.NativeMode;
import com.nominori.persistence.io.SyncMode;
import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

import java.util.OptionalInt;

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

    /** Port for Redis clients; not opened if unset. */
    OptionalInt respPort();
}
