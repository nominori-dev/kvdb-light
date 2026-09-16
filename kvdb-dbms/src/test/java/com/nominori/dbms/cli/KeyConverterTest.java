package com.nominori.dbms.cli;

import com.nominori.model.Key;
import org.junit.jupiter.api.Test;
import picocli.CommandLine.TypeConversionException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class KeyConverterTest {

    private final KeyConverter converter = new KeyConverter();

    @Test
    void acceptsAlphanumericKey() {
        Key key = converter.convert("user1");

        assertEquals("user1", key.getName());
        assertNull(key.getExpirationTime());
    }

    @Test
    void acceptsKeyWithAllowedSymbols() {
        assertEquals("user_1.name-2", converter.convert("user_1.name-2").getName());
    }

    @Test
    void rejectsEmptyKey() {
        assertThrows(TypeConversionException.class, () -> converter.convert(""));
    }

    @Test
    void rejectsColon() {
        assertThrows(TypeConversionException.class, () -> converter.convert("user:1"));
    }

    @Test
    void rejectsWhitespace() {
        assertThrows(TypeConversionException.class, () -> converter.convert("user 1"));
    }
}
