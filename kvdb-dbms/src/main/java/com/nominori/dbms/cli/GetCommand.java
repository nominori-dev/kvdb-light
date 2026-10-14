package com.nominori.dbms.cli;

import com.nominori.dbms.api.DbmsCommand;
import picocli.CommandLine.Command;
import picocli.CommandLine.Parameters;

@Command(name = "get", description = "Retrieve a value by key.")
public class GetCommand extends BaseCommand {
    @Parameters(index = "0", paramLabel = "<key>", converter = KeyConverter.class, description = "Key name.")
    String key;

    @Override
    public void run() {
        execute(new DbmsCommand.Get(key));
    }
}
