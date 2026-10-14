package com.nominori.dbms.cli;

import com.nominori.dbms.api.DbmsCommand;
import picocli.CommandLine.Command;
import picocli.CommandLine.Parameters;

@Command(name = "delete", description = "Delete a key.")
public class DeleteCommand extends BaseCommand {
    @Parameters(index = "0", paramLabel = "<key>", converter = KeyConverter.class, description = "Key name.")
    String key;

    @Override
    public void run() {
        execute(new DbmsCommand.Delete(key));
    }
}
