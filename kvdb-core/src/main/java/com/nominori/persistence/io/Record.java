package com.nominori.persistence.io;

public record Record(byte op, String key, byte[] value) {
}
