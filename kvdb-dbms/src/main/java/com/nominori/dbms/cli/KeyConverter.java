package com.nominori.dbms.cli;

import com.nominori.dbms.command.CommandParser;
import picocli.CommandLine.ITypeConverter;
import picocli.CommandLine.TypeConversionException;

public class KeyConverter implements ITypeConverter<String> {
    @Override
    public String convert(String name) {
        try {
            CommandParser.validateKey(name);
            return name;
        } catch (IllegalArgumentException e) {
            throw new TypeConversionException(e.getMessage());
        }
    }
}
