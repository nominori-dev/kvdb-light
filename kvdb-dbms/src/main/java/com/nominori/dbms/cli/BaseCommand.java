package com.nominori.dbms.cli;

import com.nominori.api.Database;
import jakarta.inject.Inject;

public abstract class BaseCommand implements Runnable {

    @Inject
    protected Database database;

    protected void out(String message) {
        System.out.println(message);
    }

    protected void err(String message) {
        System.err.println(message);
    }
}
