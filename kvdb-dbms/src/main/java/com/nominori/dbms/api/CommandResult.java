package com.nominori.dbms.api;

import com.nominori.dbms.value.TypedValue;

/** A transport-independent result. Adapters decide how to present it. */
public record CommandResult(Code code, String key, TypedValue value, String message) {
    public enum Code {
        OK, VALUE, DELETED, HELP, NOT_FOUND, INVALID_COMMAND,
        TRANSACTION_ERROR, TRANSACTION_BUSY, DATABASE_ERROR, SESSION_CLOSED, INTERNAL_ERROR
    }

    public boolean success() {
        return switch (code) {
            case OK, VALUE, DELETED, HELP -> true;
            default -> false;
        };
    }

    public static CommandResult ok() {
        return new CommandResult(Code.OK, null, null, null);
    }

    public static CommandResult error(Code code, String message) {
        return new CommandResult(code, null, null, message);
    }
}
