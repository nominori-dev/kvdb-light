package com.nominori.dbms.cli;

import com.nominori.dbms.api.DbmsCommand;
import picocli.CommandLine.Command;

@Command(name = "begin", description = "Begin the current transaction.")
public class BeginCommand extends BaseCommand {
    @Override
    public void run() {
        execute(new DbmsCommand.Begin());
    }
}
