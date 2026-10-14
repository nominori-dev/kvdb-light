package com.nominori.dbms.command;

import com.nominori.api.Database;
import com.nominori.dbms.api.CommandPort;
import com.nominori.dbms.api.CommandResult;
import com.nominori.dbms.api.CommandResult.Code;
import com.nominori.dbms.api.CommandSession;
import com.nominori.dbms.api.DbmsCommand;
import com.nominori.dbms.value.TypedValue;
import com.nominori.exception.DatabaseException;
import com.nominori.exception.RecordNotFoundException;
import com.nominori.exception.TransactionException;
import com.nominori.model.Key;
import io.quarkus.runtime.Shutdown;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.jboss.logging.Logger;

import java.time.DateTimeException;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Executes all database operations on one persistent owner thread. */
@ApplicationScoped
public class DatabaseCommandService implements CommandPort, AutoCloseable {
    private static final Logger LOG = Logger.getLogger(DatabaseCommandService.class);

    private final Database database;
    private final ExecutorService dispatcher = Executors.newSingleThreadExecutor(
            Thread.ofVirtual().name("kvdb-commands").factory());
    private final Set<Session> sessions = ConcurrentHashMap.newKeySet();
    // Accessed only by the dispatcher. Core transactions retain a thread-owned lock.
    private Session transactionOwner;
    private boolean stopping;

    @Inject
    public DatabaseCommandService(Database database) {
        this.database = database;
    }

    @Override
    public synchronized CommandSession openSession() {
        if (stopping) {
            throw new IllegalStateException("DBMS is stopping");
        }
        Session session = new Session();
        sessions.add(session);
        return session;
    }

    private CommandResult execute(Session session, DbmsCommand command) {
        if (command == null) {
            return CommandResult.error(Code.INVALID_COMMAND, "Command is required");
        }
        if (command instanceof DbmsCommand.Help) {
            return new CommandResult(Code.HELP, null, null, CommandParser.HELP);
        }
        if (command instanceof DbmsCommand.Commit || command instanceof DbmsCommand.Rollback) {
            if (transactionOwner != session) {
                return CommandResult.error(Code.TRANSACTION_ERROR, "No transaction active in this session");
            }
        } else if (transactionOwner != null && transactionOwner != session) {
            return CommandResult.error(Code.TRANSACTION_BUSY, "Another session has an active transaction; retry later");
        }
        try {
            return switch (command) {
                case DbmsCommand.Put put -> {
                    Key key = key(put.key());
                    requireValue(put.value());
                    if (put.ttlSeconds() == null) database.put(key, put.value().value());
                    else database.put(key, put.value().value(), ttl(put.ttlSeconds()));
                    yield CommandResult.ok();
                }
                case DbmsCommand.Get get -> new CommandResult(Code.VALUE, get.key(),
                        TypedValue.of(database.get(key(get.key())).value()), null);
                case DbmsCommand.Delete delete -> database.delete(key(delete.key()))
                        ? new CommandResult(Code.DELETED, delete.key(), null, null) : notFound(delete.key());
                case DbmsCommand.Update update -> {
                    Key key = key(update.key());
                    requireValue(update.value());
                    database.update(key, update.value().value());
                    yield CommandResult.ok();
                }
                case DbmsCommand.Begin ignored -> {
                    if (transactionOwner == session) {
                        yield CommandResult.error(Code.TRANSACTION_ERROR, "Nested transactions are not supported");
                    }
                    database.begin();
                    transactionOwner = session;
                    yield CommandResult.ok();
                }
                case DbmsCommand.Commit ignored -> {
                    try {
                        database.commit();
                    } finally {
                        transactionOwner = null;
                    }
                    yield CommandResult.ok();
                }
                case DbmsCommand.Rollback ignored -> {
                    database.rollback();
                    transactionOwner = null;
                    yield CommandResult.ok();
                }
                case DbmsCommand.Help ignored -> throw new IllegalStateException("Help already handled");
            };
        } catch (RecordNotFoundException e) {
            String key = command instanceof DbmsCommand.Get get ? get.key() : ((DbmsCommand.Update) command).key();
            return notFound(key);
        } catch (TransactionException e) {
            return CommandResult.error(Code.TRANSACTION_ERROR, e.getMessage());
        } catch (DatabaseException e) {
            LOG.warn("Database command failed", e);
            return CommandResult.error(Code.DATABASE_ERROR, "Database operation failed");
        } catch (IllegalArgumentException e) {
            return CommandResult.error(Code.INVALID_COMMAND, e.getMessage());
        } catch (RuntimeException e) {
            LOG.error("Unexpected command failure", e);
            return CommandResult.error(Code.INTERNAL_ERROR, "Command failed");
        }
    }

    private static Key key(String name) {
        CommandParser.validateKey(name);
        return new Key(name, null);
    }

    private static void requireValue(TypedValue value) {
        if (value == null) {
            throw new IllegalArgumentException("Value is required");
        }
    }

    private static Duration ttl(long seconds) {
        if (seconds < 0) {
            throw new IllegalArgumentException("TTL seconds must be non-negative");
        }
        try {
            Duration duration = Duration.ofSeconds(seconds);
            java.time.Instant.now().plus(duration);
            return duration;
        } catch (ArithmeticException | DateTimeException e) {
            throw new IllegalArgumentException("Invalid TTL seconds: " + seconds);
        }
    }

    private static CommandResult notFound(String key) {
        return new CommandResult(Code.NOT_FOUND, key, null, "Not found: " + key);
    }

    @Override
    @Shutdown
    public void close() {
        CompletableFuture<?>[] closing;
        synchronized (this) {
            if (stopping) return;
            stopping = true;
            // Queue every cleanup before waiting; all run on the transaction owner thread.
            closing = sessions.stream().map(Session::closeAsync).map(CompletionStage::toCompletableFuture)
                    .toArray(CompletableFuture[]::new);
            dispatcher.shutdown();
        }
        CompletableFuture.allOf(closing).join();
    }

    private final class Session implements CommandSession {
        private CompletableFuture<Void> closing;

        @Override
        public synchronized CompletionStage<CommandResult> execute(DbmsCommand command) {
            if (closing != null) {
                return CompletableFuture.completedFuture(CommandResult.error(Code.SESSION_CLOSED, "Session is closed"));
            }
            return CompletableFuture.supplyAsync(() -> DatabaseCommandService.this.execute(this, command), dispatcher);
        }

        @Override
        public synchronized CompletionStage<Void> closeAsync() {
            if (closing != null) {
                return closing;
            }
            closing = CompletableFuture.runAsync(() -> {
                try {
                    if (transactionOwner == this) {
                        database.rollback();
                        transactionOwner = null;
                    }
                } finally {
                    sessions.remove(this);
                }
            }, dispatcher);
            return closing;
        }
    }
}
