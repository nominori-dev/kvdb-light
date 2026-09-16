package com.nominori.model;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

public record Entry<V>(
        Key key,
        V value,
        Instant expirationTime
) implements java.io.Serializable {
    public Entry {
        Objects.requireNonNull(key, "key must not be null");
        Objects.requireNonNull(value, "value must not be null");
    }

    public static <V> Entry<V> of(Key key, V value) {
        return new Entry<>(key, value, null);
    }

    public static <V> Entry<V> of(Key key, V value, Duration ttl) {
        return new Entry<>(key, value, Instant.now().plus(ttl));
    }

    public boolean isExpired() {
        return expirationTime != null && !expirationTime.isAfter(Instant.now());
    }
}
