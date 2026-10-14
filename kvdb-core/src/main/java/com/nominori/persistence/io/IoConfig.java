package com.nominori.persistence.io;

import java.nio.file.Path;

public final class IoConfig {

    public static final Path DEFAULT_DATA_DIR = Path.of("./data");
    public static final String DEFAULT_DB_NAME = "kvdb";
    public static final int DEFAULT_WAL_AUTOCHECKPOINT = 1000;

    private final Path dataDir;
    private final String dbName;
    private final SyncMode syncMode;
    private final int walAutoCheckpoint;
    private final boolean checkpointOnClose;

    public IoConfig() {
        this(DEFAULT_DATA_DIR, DEFAULT_DB_NAME, SyncMode.FULL, DEFAULT_WAL_AUTOCHECKPOINT, true);
    }

    public IoConfig(Path dataDir, String dbName, SyncMode syncMode, int walAutoCheckpoint, boolean checkpointOnClose) {
        if (walAutoCheckpoint < 1) {
            throw new IllegalArgumentException("WAL checkpoint threshold must be positive");
        }
        java.util.Objects.requireNonNull(dataDir, "dataDir");
        java.util.Objects.requireNonNull(syncMode, "syncMode");
        if (dbName == null || !dbName.matches("[A-Za-z0-9._-]+"))
            throw new IllegalArgumentException("Invalid database name");
        this.dataDir = dataDir;
        this.dbName = dbName;
        this.syncMode = syncMode;
        this.walAutoCheckpoint = walAutoCheckpoint;
        this.checkpointOnClose = checkpointOnClose;
    }

    public Path dataDir() {
        return dataDir;
    }

    public String dbName() {
        return dbName;
    }

    public SyncMode syncMode() {
        return syncMode;
    }

    public int walAutoCheckpoint() {
        return walAutoCheckpoint;
    }

    public boolean checkpointOnClose() {
        return checkpointOnClose;
    }

    public Path dbFile() {
        return dataDir.resolve(dbName + ".db");
    }

    public Path walFile() {
        return dataDir.resolve(dbName + ".db-wal");
    }

    public Path shmFile() {
        return dataDir.resolve(dbName + ".db-shm");
    }
}
