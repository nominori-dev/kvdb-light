package com.nominori.dbms.cli;

import com.nominori.dbms.api.CommandPort;
import com.nominori.dbms.api.CommandResult;
import com.nominori.dbms.api.CommandSession;
import com.nominori.dbms.api.DbmsCommand;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/** Owns the console session; picocli commands only translate arguments and results. */
@ApplicationScoped
public class CliAdapter implements AutoCloseable {
    private final CommandPort port;
    private CommandSession session;

    @Inject
    public CliAdapter(CommandPort port) {
        this.port = port;
    }

    public CommandResult execute(DbmsCommand command) {
        return session().execute(command).toCompletableFuture().join();
    }

    private synchronized CommandSession session() {
        if (session == null) session = port.openSession();
        return session;
    }

    @Override
    public void close() {
        CommandSession current;
        synchronized (this) {
            current = session;
            session = null;
        }
        if (current != null) current.close();
    }
}
