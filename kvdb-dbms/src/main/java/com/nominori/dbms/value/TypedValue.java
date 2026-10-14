package com.nominori.dbms.value;

import java.util.Locale;

public record TypedValue(ValueType type, Object value) {
    public TypedValue {
        if (type == null || value == null) {
            throw new IllegalArgumentException("Value and type are required");
        }
        boolean valid = switch (type) {
            case STR -> value instanceof String;
            case INT -> value instanceof Integer;
            case LONG -> value instanceof Long;
            case DOUBLE -> value instanceof Double number && Double.isFinite(number);
            case BOOL -> value instanceof Boolean;
        };
        if (!valid) {
            throw new IllegalArgumentException("Value does not match type " + type);
        }
    }

    public static TypedValue parse(String input) {
        int colon = input == null ? -1 : input.indexOf(':');
        if (colon <= 0) throw new IllegalArgumentException("invalid value '" + input
                + "'. Expected <type>:<literal> where type is one of: " + ValueType.supportedTypes());
        String typeName = input.substring(0, colon);
        ValueType type = ValueType.fromName(typeName);
        if (type == null) throw new IllegalArgumentException("unknown type '" + typeName
                + "'. Expected one of: " + ValueType.supportedTypes());
        return new TypedValue(type, type.parse(input.substring(colon + 1)));
    }

    public static TypedValue of(Object value) {
        if (value instanceof String) {
            return new TypedValue(ValueType.STR, value);
        }
        if (value instanceof Integer) {
            return new TypedValue(ValueType.INT, value);
        }
        if (value instanceof Long) {
            return new TypedValue(ValueType.LONG, value);
        }
        if (value instanceof Double) {
            return new TypedValue(ValueType.DOUBLE, value);
        }
        if (value instanceof Boolean) {
            return new TypedValue(ValueType.BOOL, value);
        }
        throw new IllegalArgumentException("Unsupported stored value type");
    }

    @Override
    public String toString() {
        return value + " (" + type.name().toLowerCase(Locale.ROOT) + ")";
    }
}
