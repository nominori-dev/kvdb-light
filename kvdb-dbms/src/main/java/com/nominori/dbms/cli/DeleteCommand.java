package com.nominori.dbms.cli;

import com.nominori.model.Key;
import picocli.CommandLine.Command;
import picocli.CommandLine.Parameters;

@Command(name = "delete", description = "Delete a key.")
public class DeleteCommand extends BaseCommand {

    @Parameters(index = "0", paramLabel = "<key>", converter = KeyConverter.class, description = "Key name.")
    Key key;

    @Override
    public void run() {
        if (database.delete(key)) {
            out("Deleted: " + key.getName());
        } else {
            err("Not found: " + key.getName());
        }
    }
}
