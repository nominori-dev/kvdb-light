package com.nominori.dbms.cli;

import com.nominori.dbms.api.DbmsCommand;
import picocli.CommandLine.Command;

@Command(name = "commit", description = "Commit the current transaction.")
public class CommitCommand extends BaseCommand {
    @Override
    public void run() {
        execute(new DbmsCommand.Commit());
    }
}
