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
}
