package com.nominori.api;

import com.nominori.model.Entry;
import com.nominori.model.Key;

import java.time.Duration;
import java.util.Optional;

public interface Database<V> {

    void put(Key key, V value);

    void put(Key key, V value, Duration ttl);

    Optional<Entry<V>> get(Key key);

    boolean delete(Key key);

    void update(Key key, V value);
}
