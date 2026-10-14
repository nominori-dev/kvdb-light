package com.nominori.dbms.command;

import com.nominori.dbms.api.CommandResult;
import com.nominori.dbms.api.CommandSession;
import com.nominori.dbms.api.DbmsCommand;
import com.nominori.engine.DatabaseEngine;
import com.nominori.model.Key;
import com.nominori.persistence.HashMapKeyValueMap;
import com.nominori.persistence.StorageAdapter;
import com.nominori.persistence.io.IoConfig;
import com.nominori.persistence.io.SyncMode;
import com.nominori.persistence.io.WalKeyValueMap;
import com.nominori.serialization.JavaSerializationEngine;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import static com.nominori.dbms.api.CommandResult.Code.*;
import static org.junit.jupiter.api.Assertions.*;

class DatabaseCommandServiceTest {
    @TempDir Path directory;

    private CommandResult execute(CommandSession session, String text) throws Exception {
        return session.execute(CommandParser.parse(text)).toCompletableFuture().get(3, TimeUnit.SECONDS);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void sessionsOwnTransactionsEvenWhenRequestsComeFromDifferentThreads(boolean disk) throws Exception {
        var map = disk ? new WalKeyValueMap(new IoConfig(directory, "port", SyncMode.FULL, 2, false))
                : new HashMapKeyValueMap<String, byte[]>();
        var database = new DatabaseEngine(new StorageAdapter(map, new JavaSerializationEngine()));
        try (var service = new DatabaseCommandService(database);
             var first = service.openSession(); var second = service.openSession();
             var callers = Executors.newFixedThreadPool(2)) {
            assertEquals(OK, execute(first, "put key str:original").code());
            assertEquals(OK, callers.submit(() -> execute(first, "begin")).get().code());
            assertEquals(OK, callers.submit(() -> execute(first, "put key str:pending")).get().code());
            assertEquals("pending", execute(first, "get key").value().value());
            assertEquals(TRANSACTION_ERROR, execute(second, "commit").code());
            assertEquals(TRANSACTION_ERROR, execute(second, "rollback").code());
            assertEquals(TRANSACTION_BUSY, execute(second, "get key").code());
            assertEquals(TRANSACTION_BUSY, execute(second, "put key str:other").code());
            assertEquals(TRANSACTION_ERROR, execute(first, "begin").code());
            assertEquals(OK, execute(first, "rollback").code());
            assertEquals("original", execute(second, "get key").value().value());
            assertEquals(OK, execute(second, "begin").code());
            assertEquals(OK, execute(second, "update key str:committed").code());
            assertEquals(OK, execute(second, "commit").code());
            assertEquals("committed", execute(first, "get key").value().value());
        } finally {
            if (map instanceof AutoCloseable closeable) closeable.close();
        }
        if (disk) {
            try (var reopened = new WalKeyValueMap(new IoConfig(directory, "port", SyncMode.FULL, 2, false))) {
                var engine = new DatabaseEngine(new StorageAdapter(reopened, new JavaSerializationEngine()));
                assertEquals("committed", engine.get(new Key("key", null)).value());
            }
        }
    }

    @Test
    void closingSessionRollsBackAndRejectsFurtherCommands() throws Exception {
        var database = new DatabaseEngine(new StorageAdapter(new HashMapKeyValueMap<>(), new JavaSerializationEngine()));
        try (var service = new DatabaseCommandService(database); var second = service.openSession()) {
            var first = service.openSession();
            execute(first, "put key int:1");
            execute(first, "begin");
            execute(first, "update key int:2");
            first.close();
            first.close();
            assertEquals(1, execute(second, "get key").value().value());
            assertEquals(SESSION_CLOSED, execute(first, "get key").code());
        }
    }

    @Test
    void shutdownRollsBackBeforeDatabaseCloses() throws Exception {
        var database = new DatabaseEngine(new StorageAdapter(new HashMapKeyValueMap<>(), new JavaSerializationEngine()));
        var service = new DatabaseCommandService(database);
        var session = service.openSession();
        execute(session, "put key int:1");
        execute(session, "begin");
        execute(session, "update key int:2");
        service.close();
        assertEquals(1, database.get(new Key("key", null)).value());
        assertEquals(SESSION_CLOSED, execute(session, "get key").code());
        assertThrows(IllegalStateException.class, service::openSession);
        service.close();
    }

    @Test
    void validatesProgrammaticCommandsBeforeChangingDatabase() throws Exception {
        var database = new DatabaseEngine(new StorageAdapter(new HashMapKeyValueMap<>(), new JavaSerializationEngine()));
        try (var service = new DatabaseCommandService(database); var session = service.openSession()) {
            assertEquals(INVALID_COMMAND, session.execute(new DbmsCommand.Get("bad key")).toCompletableFuture().get().code());
            assertEquals(INVALID_COMMAND, session.execute(new DbmsCommand.Put("key", null, null)).toCompletableFuture().get().code());
            assertEquals(INVALID_COMMAND, execute(session, "put key int:1 ttl -1").code());
            assertEquals(INVALID_COMMAND, execute(session, "put key int:1 ttl 9223372036854775807").code());
            assertEquals(NOT_FOUND, execute(session, "get key").code());
            assertEquals(OK, execute(session, "put key int:1 ttl 0").code());
            assertEquals(NOT_FOUND, execute(session, "get key").code());
        }
    }
}
