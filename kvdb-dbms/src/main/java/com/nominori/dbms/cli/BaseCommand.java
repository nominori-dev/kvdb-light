package com.nominori.dbms.cli;

import com.nominori.dbms.api.DbmsCommand;
import jakarta.inject.Inject;

public abstract class BaseCommand implements Runnable {
    @Inject
    protected CliAdapter adapter;

    protected void execute(DbmsCommand command) {
        var result = adapter.execute(command);
        switch (result.code()) {
            case OK -> out("OK");
            case VALUE -> out(result.key() + " = " + result.value());
            case DELETED -> out("Deleted: " + result.key());
            case HELP -> out(result.message());
            default -> err(result.message());
        }
    }

    protected void out(String message) { System.out.println(message); }
    protected void err(String message) { System.err.println(message); }
}
