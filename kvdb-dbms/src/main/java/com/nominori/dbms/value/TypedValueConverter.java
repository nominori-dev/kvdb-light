package com.nominori.dbms.value;

import picocli.CommandLine.ITypeConverter;
import picocli.CommandLine.TypeConversionException;

public class TypedValueConverter implements ITypeConverter<TypedValue> {

    @Override
    public TypedValue convert(String input) {
        int colon = input.indexOf(':');
        if (colon <= 0) {
            throw new TypeConversionException(
                    "invalid value '" + input + "'. Expected <type>:<literal> where type is one of: "
                            + ValueType.supportedTypes());
        }

        String typeName = input.substring(0, colon);
        String literal = input.substring(colon + 1);

        ValueType type = ValueType.fromName(typeName);
        if (type == null) {
            throw new TypeConversionException(
                    "unknown type '" + typeName + "'. Expected one of: " + ValueType.supportedTypes());
        }

        try {
            return new TypedValue(type, type.parse(literal));
        } catch (IllegalArgumentException e) {
            throw new TypeConversionException(e.getMessage());
        }
    }
}
