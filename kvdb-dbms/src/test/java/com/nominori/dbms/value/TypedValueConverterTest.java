package com.nominori.dbms.value;

import com.nominori.dbms.cli.TypedValueConverter;

import org.junit.jupiter.api.Test;
import picocli.CommandLine.TypeConversionException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TypedValueConverterTest {

    private final TypedValueConverter converter = new TypedValueConverter();

    @Test
    void parsesString() {
        TypedValue value = converter.convert("str:hello");

        assertEquals(ValueType.STR, value.type());
        assertEquals("hello", value.value());
    }

    @Test
    void parsesStringWithSpaces() {
        TypedValue value = converter.convert("str:hello world");

        assertEquals("hello world", value.value());
    }

    @Test
    void parsesEmptyString() {
        TypedValue value = converter.convert("str:");

        assertEquals("", value.value());
    }

    @Test
    void parsesInteger() {
        TypedValue value = converter.convert("int:42");

        assertEquals(ValueType.INT, value.type());
        assertEquals(42, value.value());
    }

    @Test
    void parsesNegativeInteger() {
        TypedValue value = converter.convert("int:-7");

        assertEquals(-7, value.value());
    }

    @Test
    void parsesLong() {
        TypedValue value = converter.convert("long:9000000000");

        assertEquals(ValueType.LONG, value.type());
        assertEquals(9000000000L, value.value());
    }

    @Test
    void parsesDouble() {
        TypedValue value = converter.convert("double:3.14");

        assertEquals(ValueType.DOUBLE, value.type());
        assertEquals(3.14, value.value());
    }

    @Test
    void parsesDoubleScientificNotation() {
        TypedValue value = converter.convert("double:1e3");

        assertEquals(1000.0, value.value());
    }

    @Test
    void parsesBooleanTrue() {
        TypedValue value = converter.convert("bool:true");

        assertEquals(ValueType.BOOL, value.type());
        assertEquals(true, value.value());
    }

    @Test
    void parsesBooleanFalse() {
        TypedValue value = converter.convert("bool:false");

        assertEquals(false, value.value());
    }

    @Test
    void rejectsUnknownType() {
        assertThrows(TypeConversionException.class, () -> converter.convert("unknown:abc"));
    }

    @Test
    void rejectsMissingColon() {
        assertThrows(TypeConversionException.class, () -> converter.convert("hello"));
    }

    @Test
    void rejectsInvalidInteger() {
        assertThrows(TypeConversionException.class, () -> converter.convert("int:abc"));
    }

    @Test
    void rejectsIntegerOverflow() {
        assertThrows(TypeConversionException.class, () -> converter.convert("int:99999999999999999999"));
    }

    @Test
    void rejectsInvalidBoolean() {
        assertThrows(TypeConversionException.class, () -> converter.convert("bool:yes"));
    }

    @Test
    void errorMessageListsSupportedTypes() {
        TypeConversionException e = assertThrows(
                TypeConversionException.class, () -> converter.convert("foo:bar"));

        assertTrue(e.getMessage().contains("str"));
        assertTrue(e.getMessage().contains("int"));
        assertTrue(e.getMessage().contains("bool"));
    }
}
