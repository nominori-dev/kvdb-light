package com.nominori.dbms.api;

import java.util.List;
import java.util.concurrent.CompletionStage;

/** A client session. Closing it rolls back its active transaction. */
public interface CommandSession extends AutoCloseable {
    CompletionStage<CommandResult> execute(DbmsCommand command);

    /**
     * Runs data commands as one transaction, with no other session's commands in between. A missing key
     * or an invalid command does not stop the others.
     */
    CompletionStage<AtomicResult> executeAtomically(List<DbmsCommand> commands);

    CompletionStage<Void> closeAsync();

    @Override
    default void close() {
        closeAsync().toCompletableFuture().join();
    }
}
