package com.nominori.exception;

public class TransactionException extends DatabaseException {
    public TransactionException(String message) {
        super(message);
    }
}
