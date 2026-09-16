package com.nominori.serialization;

public interface SerializationEngine {

    byte[] serialize(Object object);

    Object deserialize(byte[] bytes);
}
