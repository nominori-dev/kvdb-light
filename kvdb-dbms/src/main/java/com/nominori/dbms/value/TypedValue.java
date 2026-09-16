package com.nominori.dbms.value;

public record TypedValue(ValueType type, Object value) {

    @Override
    public String toString() {
        return value + " (" + type.name().toLowerCase() + ")";
    }
}
