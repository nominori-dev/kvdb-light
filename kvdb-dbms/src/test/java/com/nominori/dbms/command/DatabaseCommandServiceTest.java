package com.nominori.dbms.command;

import com.nominori.dbms.api.CommandResult;
import com.nominori.dbms.api.CommandSession;
import com.nominori.dbms.api.DbmsCommand;
import com.nominori.engine.DatabaseEngine;
import com.nominori.exception.DatabaseException;
import com.nominori.model.Key;
import com.nominori.persistence.HashMapKeyValueMap;
import com.nominori.persistence.StorageAdapter;
import com.nominori.persistence.io.IoConfig;
import com.nominori.persistence.io.SyncMode;
import com.nominori.persistence.io.WalKeyValueMap;
import com.nominori.serialization.BinarySerializationEngine;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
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
        var database = new DatabaseEngine(new StorageAdapter(map, new BinarySerializationEngine()));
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
                var engine = new DatabaseEngine(new StorageAdapter(reopened, new BinarySerializationEngine()));
                assertEquals("committed", engine.get(new Key("key", null)).value());
            }
        }
    }

    @Test
    void closingSessionRollsBackAndRejectsFurtherCommands() throws Exception {
        var database = new DatabaseEngine(new StorageAdapter(new HashMapKeyValueMap<>(), new BinarySerializationEngine()));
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

    private static List<DbmsCommand> commands(String... texts) {
        return Arrays.stream(texts).map(CommandParser::parse).toList();
    }

    @Test
    void atomicCommandsReportEachResultAndRespectOtherTransactions() throws Exception {
        var database = new DatabaseEngine(new StorageAdapter(new HashMapKeyValueMap<>(), new BinarySerializationEngine()));
        try (var service = new DatabaseCommandService(database);
             var first = service.openSession(); var second = service.openSession()) {
            var done = first.executeAtomically(commands("put a int:1", "get missing", "get a")).toCompletableFuture().get();
            assertNull(done.failure());
            assertEquals(List.of(OK, NOT_FOUND, VALUE), done.results().stream().map(CommandResult::code).toList());
            assertEquals(OK, execute(second, "begin").code());
            assertEquals(TRANSACTION_BUSY,
                    first.executeAtomically(commands("put a int:2")).toCompletableFuture().get().failure().code());
            assertEquals(TRANSACTION_ERROR,
                    second.executeAtomically(commands("put a int:2")).toCompletableFuture().get().failure().code());
            assertEquals(OK, execute(second, "commit").code());
            assertEquals(1, execute(first, "get a").value().value());
            assertThrows(IllegalArgumentException.class, () -> first.executeAtomically(commands("begin")));
        }
    }

    @Test
    void failedDiskSyncFailsTheWholeGroupAndReleasesItsTransaction() throws Exception {
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var groups = new AtomicInteger();
        var map = new HashMapKeyValueMap<String, byte[]>() {
            @Override
            public void group(Runnable work) {
                int number = groups.incrementAndGet();
                if (number == 1) {
                    started.countDown();
                    try {
                        release.await();
                    } catch (InterruptedException e) {
                        throw new AssertionError(e);
                    }
                }
                work.run();
                if (number == 2) throw new DatabaseException("sync failed");
            }
        };
        var database = new DatabaseEngine(new StorageAdapter(map, new BinarySerializationEngine()));
        try (var service = new DatabaseCommandService(database);
             var first = service.openSession(); var second = service.openSession()) {
            var blocker = first.execute(CommandParser.parse("get a")).toCompletableFuture();
            assertTrue(started.await(3, TimeUnit.SECONDS));
            // These wait behind the first command, so they form one group.
            var results = Stream.of("put a int:1", "get a", "begin")
                    .map(text -> first.execute(CommandParser.parse(text)).toCompletableFuture()).toList();
            release.countDown();
            assertEquals(NOT_FOUND, blocker.get(3, TimeUnit.SECONDS).code());
            for (var result : results) {
                assertEquals(DATABASE_ERROR, result.get(3, TimeUnit.SECONDS).code());
            }
            assertEquals(2, groups.get());
            assertEquals(OK, execute(second, "begin").code());
            assertEquals(OK, execute(second, "commit").code());
        }
    }

    @Test
    void shutdownRollsBackBeforeDatabaseCloses() throws Exception {
        var database = new DatabaseEngine(new StorageAdapter(new HashMapKeyValueMap<>(), new BinarySerializationEngine()));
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
        var database = new DatabaseEngine(new StorageAdapter(new HashMapKeyValueMap<>(), new BinarySerializationEngine()));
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
