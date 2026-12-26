package com.nominori.dbms.cli;

import org.junit.jupiter.api.Test;
import picocli.CommandLine.TypeConversionException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class KeyConverterTest {

    private final KeyConverter converter = new KeyConverter();

    @Test
    void acceptsAlphanumericKey() {
        String key = converter.convert("user1");

        assertEquals("user1", key);
    }

    @Test
    void acceptsKeyWithAllowedSymbols() {
        assertEquals("user_1.name-2", converter.convert("user_1.name-2"));
    }

    @Test
    void rejectsEmptyKey() {
        assertThrows(TypeConversionException.class, () -> converter.convert(""));
    }

    @Test
    void acceptsColon() {
        assertEquals("user:1", converter.convert("user:1"));
    }

    @Test
    void rejectsOtherSymbols() {
        assertThrows(TypeConversionException.class, () -> converter.convert("user/1"));
    }

    @Test
    void rejectsWhitespace() {
        assertThrows(TypeConversionException.class, () -> converter.convert("user 1"));
    }
}
