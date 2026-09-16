package com.nominori.model;

import java.time.Instant;
import java.util.Objects;

public class Key implements java.io.Serializable {
    private String name;
    private Instant expirationTime; // during get operation expiration time is being checked

    public Key(String name, Instant expirationTime) {
        this.name = name;
        this.expirationTime = expirationTime;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public Instant getExpirationTime() {
        return expirationTime;
    }

    public void setExpirationTime(Instant expirationTime) {
        this.expirationTime = expirationTime;
    }

    @Override
    public boolean equals(Object o) {
        if (o == null || getClass() != o.getClass()) return false;
        Key key = (Key) o;
        return Objects.equals(name, key.name);
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(name);
    }
}