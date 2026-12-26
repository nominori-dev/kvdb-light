package com.nominori.dbms.command;

import com.nominori.api.Database;
import com.nominori.dbms.api.AtomicResult;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.function.Supplier;

/**
 * Executes all database operations on one persistent owner thread.
 *
 * <p>The thread takes every waiting command at once. Their writes share one disk sync, and no result is
 * released before it.
 */
@ApplicationScoped
public class DatabaseCommandService implements CommandPort, AutoCloseable {
    private static final Logger LOG = Logger.getLogger(DatabaseCommandService.class);

    /** Bounds how long the first command of a group waits for the others. */
    private static final int MAX_GROUP = 1024;

    private static final CommandResult BUSY = CommandResult.error(Code.TRANSACTION_BUSY,
            "Another session has an active transaction; retry later");
    private static final CommandResult CLOSED = CommandResult.error(Code.SESSION_CLOSED, "Session is closed");
    private static final CommandResult FAILED = CommandResult.error(Code.DATABASE_ERROR, "Database operation failed");

    private final Database database;
    private final BlockingQueue<Task<?>> queue = new LinkedBlockingQueue<>();
    private final Set<Session> sessions = ConcurrentHashMap.newKeySet();
    // Accessed only by the dispatcher. Core transactions retain a thread-owned lock.
    private Session transactionOwner;
    private boolean stopping;
    private final Task<?> stopMarker = new Task<>(() -> null, null);

    @Inject
    public DatabaseCommandService(Database database) {
        this.database = database;
        Thread.ofVirtual().name("kvdb-commands").start(this::dispatch);
    }

    private void dispatch() {
        List<Task<?>> group = new ArrayList<>();
        while (true) {
            try {
                group.add(queue.take());
            } catch (InterruptedException e) {
                continue; // Only close() ends this thread, so that every accepted command gets a result.
            }
            queue.drainTo(group, MAX_GROUP - 1);
            // close() queues the stop marker last.
            boolean stop = group.getLast() == stopMarker;
            if (stop) group.removeLast();
            runGroup(group);
            group.clear();
            if (stop) return;
        }
    }

    private void runGroup(List<Task<?>> group) {
        try {
            database.group(() -> group.forEach(Task::run));
        } catch (RuntimeException | Error e) {
            LOG.error("Writing a group of commands failed", e);
            // Its owner is told that begin failed, so the transaction must not stay open.
            abandonTransaction();
            group.forEach(Task::fail);
        }
        group.forEach(Task::complete);
    }

    private void abandonTransaction() {
        if (transactionOwner == null) return;
        transactionOwner = null;
        try {
            database.rollback();
        } catch (RuntimeException e) {
            LOG.warn("Rollback failed", e);
        }
    }

    /** Work for the dispatcher thread whose result is held back until its group is on disk. */
    private static final class Task<T> {
        private final Supplier<T> work;
        private final T failure;
        private final CompletableFuture<T> future = new CompletableFuture<>();
        private T result;

        Task(Supplier<T> work, T failure) {
            this.work = work;
            this.failure = failure;
        }

        void run() {
            try {
                result = work.get();
            } catch (RuntimeException | Error e) {
                LOG.error("Unexpected command failure", e);
                result = failure;
            }
        }

        void fail() {
            result = failure;
        }

        void complete() {
            future.complete(result);
        }
    }

    private <T> CompletableFuture<T> submit(Supplier<T> work, T failure) {
        Task<T> task = new Task<>(work, failure);
        queue.add(task);
        return task.future;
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
            return BUSY;
        }
        return apply(session, command);
    }

    private AtomicResult executeAtomically(Session session, List<DbmsCommand> commands) {
        if (transactionOwner != null) {
            return new AtomicResult(transactionOwner == session
                    ? CommandResult.error(Code.TRANSACTION_ERROR, "Nested transactions are not supported") : BUSY, null);
        }
        CommandResult begun = apply(session, new DbmsCommand.Begin());
        if (!begun.success()) {
            return new AtomicResult(begun, null);
        }
        List<CommandResult> results = new ArrayList<>(commands.size());
        for (DbmsCommand command : commands) {
            CommandResult result = apply(session, command);
            if (result.code() == Code.DATABASE_ERROR || result.code() == Code.INTERNAL_ERROR) {
                abandonTransaction();
                return new AtomicResult(result, null);
            }
            results.add(result);
        }
        CommandResult committed = apply(session, new DbmsCommand.Commit());
        return committed.success() ? new AtomicResult(null, results) : new AtomicResult(committed, null);
    }

    private CommandResult apply(Session session, DbmsCommand command) {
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
            return FAILED;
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
            queue.add(stopMarker);
        }
        CompletableFuture.allOf(closing).join();
    }

    private final class Session implements CommandSession {
        private CompletableFuture<Void> closing;

        @Override
        public synchronized CompletionStage<CommandResult> execute(DbmsCommand command) {
            if (closing != null) {
                return CompletableFuture.completedFuture(CLOSED);
            }
            return submit(() -> DatabaseCommandService.this.execute(this, command), FAILED);
        }

        @Override
        public synchronized CompletionStage<AtomicResult> executeAtomically(List<DbmsCommand> commands) {
            for (DbmsCommand command : commands) {
                switch (command) {
                    case DbmsCommand.Put ignored -> { }
                    case DbmsCommand.Get ignored -> { }
                    case DbmsCommand.Delete ignored -> { }
                    case DbmsCommand.Update ignored -> { }
                    default -> throw new IllegalArgumentException("Only data commands can run atomically");
                }
            }
            if (closing != null) {
                return CompletableFuture.completedFuture(new AtomicResult(CLOSED, null));
            }
            return submit(() -> DatabaseCommandService.this.executeAtomically(this, commands),
                    new AtomicResult(FAILED, null));
        }

        @Override
        public synchronized CompletionStage<Void> closeAsync() {
            if (closing != null) {
                return closing;
            }
            closing = submit(() -> {
                try {
                    if (transactionOwner == this) abandonTransaction();
                } finally {
                    sessions.remove(this);
                }
                return null;
            }, null);
            return closing;
        }
    }
}
