package com.nominori.api;

import com.nominori.model.Entry;
import com.nominori.model.Key;

import java.time.Duration;

public interface Database {

    void put(Key key, Object value);

    void put(Key key, Object value, Duration ttl);

    Entry<Object> get(Key key);

    boolean delete(Key key);

    void update(Key key, Object value);
    /** Begins a transaction owned by this thread. Other threads block until it ends. */
    void begin();

    /** Atomically commits the current thread's transaction. */
    void commit();

    /** Discards the current thread's transaction. */
    void rollback();

    /**
     * Runs {@code work} on this thread, syncing its writes to disk together before returning.
     * Other threads cannot see the writes until then.
     *
     * @throws com.nominori.exception.DatabaseException if the sync fails; none of the writes may then be
     *         reported as successful
     */
    void group(Runnable work);
}
