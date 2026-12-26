package com.nominori.dbms.net;

import io.vertx.core.Context;
import io.vertx.core.streams.ReadStream;
import io.vertx.core.streams.WriteStream;

import java.util.ArrayDeque;
import java.util.Queue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Lets one connection have many commands in flight while its replies stay in request order.
 * Replies that are ready together are written together.
 *
 * <p>Input is paused while too many replies are pending, and replies wait while the client is not
 * reading, so a fast sender or a slow reader cannot fill the memory. Use only on the connection's event loop.
 */
public final class OrderedReplies {
    static final int PAUSE_AT = 1024;
    static final int RESUME_AT = 256;

    private record Pending<T>(CompletableFuture<T> result, Consumer<T> writer) {
        void write() {
            writer.accept(result.join());
        }
    }

    private final Context context;
    private final ReadStream<?> input;
    private final WriteStream<?> output;
    private final Runnable flush;
    private final Queue<Pending<?>> pending = new ArrayDeque<>();
    private final AtomicBoolean scheduled = new AtomicBoolean();
    private boolean paused;
    private boolean closed;

    /** @param flush runs after each group of replies has been passed to its writers */
    public OrderedReplies(Context context, ReadStream<?> input, WriteStream<?> output, Runnable flush) {
        this.context = context;
        this.input = input;
        this.output = output;
        this.flush = flush;
        output.drainHandler(ignored -> schedule());
    }

    /** Calls {@code writer} with the result once it is ready and every earlier reply has been written. */
    public <T> void add(CompletionStage<T> result, Consumer<T> writer) {
        if (closed) return;
        CompletableFuture<T> future = result.toCompletableFuture();
        pending.add(new Pending<>(future, writer));
        future.whenComplete((value, error) -> schedule());
        if (!paused && pending.size() >= PAUSE_AT) {
            paused = true;
            input.pause();
        }
    }

    /** Drops all replies that have not been written. */
    public void close() {
        closed = true;
        pending.clear();
    }

    private void schedule() {
        if (scheduled.compareAndSet(false, true)) {
            context.runOnContext(ignored -> drain());
        }
    }

    private void drain() {
        // Cleared first: a result completed from here on schedules another drain.
        scheduled.set(false);
        if (closed || output.writeQueueFull()) {
            return;
        }
        boolean wrote = false;
        while (!pending.isEmpty() && pending.peek().result().isDone()) {
            pending.remove().write();
            wrote = true;
        }
        if (wrote) {
            flush.run();
        }
        if (paused && pending.size() <= RESUME_AT) {
            paused = false;
            input.resume();
        }
    }
}
