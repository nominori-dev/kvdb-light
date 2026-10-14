package com.nominori.dbms.api;

import java.util.concurrent.CompletionStage;

/** A client session. Closing it rolls back its active transaction. */
public interface CommandSession extends AutoCloseable {
    CompletionStage<CommandResult> execute(DbmsCommand command);

    CompletionStage<Void> closeAsync();

    @Override
    default void close() {
        closeAsync().toCompletableFuture().join();
    }
}
