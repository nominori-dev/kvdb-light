package com.nominori.dbms.value;

import java.util.Arrays;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

public enum ValueType {
    STR(null),
    INT("-?\\d+"),
    LONG("-?\\d+"),
    DOUBLE("-?\\d+(\\.\\d+)?([eE][+-]?\\d+)?"),
    BOOL("true|false");

    private final Pattern pattern;

    ValueType(String regex) {
        this.pattern = regex == null ? null : Pattern.compile(regex);
    }

    public static ValueType fromName(String name) {
        for (ValueType type : values()) {
            if (type.name().equalsIgnoreCase(name)) {
                return type;
            }
        }
        return null;
    }

    public static String supportedTypes() {
        return Arrays.stream(values())
                .map(Enum::name)
                .map(String::toLowerCase)
                .collect(Collectors.joining(", "));
    }

    /** Searches for each character in turn, which is much faster than a regex on long text. */
    private static boolean hasLineTerminator(String text) {
        return text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0 || text.indexOf('\u0085') >= 0
                || text.indexOf('\u2028') >= 0 || text.indexOf('\u2029') >= 0;
    }

    public Object parse(String literal) {
        if (this == STR ? hasLineTerminator(literal) : !pattern.matcher(literal).matches()) {
            throw new IllegalArgumentException("invalid " + name().toLowerCase() + " literal: " + literal);
        }
        try {
            return switch (this) {
                case STR -> literal;
                case INT -> Integer.valueOf(literal);
                case LONG -> Long.valueOf(literal);
                case DOUBLE -> Double.valueOf(literal);
                case BOOL -> Boolean.valueOf(literal);
            };
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("invalid " + name().toLowerCase() + " literal: " + literal);
        }
    }
}
