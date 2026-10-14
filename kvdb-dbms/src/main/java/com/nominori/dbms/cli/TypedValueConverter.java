package com.nominori.dbms.cli;

import com.nominori.dbms.value.TypedValue;

import picocli.CommandLine.ITypeConverter;
import picocli.CommandLine.TypeConversionException;

/** Picocli adapter for the shared typed-value parser. */
public class TypedValueConverter implements ITypeConverter<TypedValue> {
    @Override
    public TypedValue convert(String input) {
        try {
            return TypedValue.parse(input);
        } catch (IllegalArgumentException e) {
            throw new TypeConversionException(e.getMessage());
        }
    }
}
