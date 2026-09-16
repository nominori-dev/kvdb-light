package com.nominori.dbms.cli;

import com.nominori.exception.RecordNotFoundException;
import com.nominori.model.Entry;
import com.nominori.model.Key;
import picocli.CommandLine.Command;
import picocli.CommandLine.Parameters;

@Command(name = "get", description = "Retrieve a value by key.")
public class GetCommand extends BaseCommand {

    @Parameters(index = "0", paramLabel = "<key>", converter = KeyConverter.class, description = "Key name.")
    Key key;

    @Override
    public void run() {
        try {
            Entry<Object> entry = database.get(key);
            out(key.getName() + " = " + describe(entry.value()));
        } catch (RecordNotFoundException e) {
            err("Not found: " + key.getName());
        }
    }

    private static String describe(Object value) {
        if (value instanceof String) {
            return value + " (str)";
        }
        if (value instanceof Integer) {
            return value + " (int)";
        }
        if (value instanceof Long) {
            return value + " (long)";
        }
        if (value instanceof Double) {
            return value + " (double)";
        }
        if (value instanceof Boolean) {
            return value + " (bool)";
        }
        return String.valueOf(value);
    }
}
