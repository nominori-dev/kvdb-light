package com.nominori.serialization;

import com.nominori.exception.SerializationException;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;

/** Java object serialization. {@link BinarySerializationEngine} uses it for values it has no format for. */
public class JavaSerializationEngine implements SerializationEngine {

    @Override
    public byte[] serialize(Object object) {
        try (ByteArrayOutputStream bytes = new ByteArrayOutputStream();
             ObjectOutputStream objects = new ObjectOutputStream(bytes)) {
            objects.writeObject(object);
            objects.flush();
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new SerializationException("Serialization failed", e);
        }
    }

    @Override
    public Object deserialize(byte[] bytes) {
        try (ByteArrayInputStream in = new ByteArrayInputStream(bytes);
             ObjectInputStream objects = new ObjectInputStream(in)) {
            return objects.readObject();
        } catch (IOException | ClassNotFoundException e) {
            throw new SerializationException("Deserialization failed", e);
        }
    }
}
