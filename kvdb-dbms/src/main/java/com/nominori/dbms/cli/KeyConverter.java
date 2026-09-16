package com.nominori.dbms.cli;

import com.nominori.model.Key;
import picocli.CommandLine.ITypeConverter;
import picocli.CommandLine.TypeConversionException;

import java.util.regex.Pattern;

public class KeyConverter implements ITypeConverter<Key> {

    private static final Pattern KEY_PATTERN = Pattern.compile("[A-Za-z0-9._-]+");

    @Override
    public Key convert(String name) {
        if (name == null || !KEY_PATTERN.matcher(name).matches()) {
            throw new TypeConversionException(
                    "invalid key '" + name + "'. Key must match [A-Za-z0-9._-]+");
        }
        return new Key(name, null);
    }
}
