package com.nominori.dbms.cli;

import com.nominori.dbms.api.DbmsCommand;
import picocli.CommandLine.Command;

@Command(name = "rollback", description = "Rollback the current transaction.")
public class RollbackCommand extends BaseCommand {
    @Override
    public void run() {
        execute(new DbmsCommand.Rollback());
    }
}
