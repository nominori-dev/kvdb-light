package com.nominori.serialization;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;

// TODO: temporary solution, will be replaced with a custom serialization engine
public class JavaSerializationEngine implements SerializationEngine {

    @Override
    public byte[] serialize(Object object) {
        try (ByteArrayOutputStream bytes = new ByteArrayOutputStream();
             ObjectOutputStream objects = new ObjectOutputStream(bytes)) {
            objects.writeObject(object);
            objects.flush();
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("Serialization failed", e);
        }
    }

    @Override
    public Object deserialize(byte[] bytes) {
        try (ByteArrayInputStream in = new ByteArrayInputStream(bytes);
             ObjectInputStream objects = new ObjectInputStream(in)) {
            return objects.readObject();
        } catch (IOException | ClassNotFoundException e) {
            throw new IllegalStateException("Deserialization failed", e);
        }
    }
}
