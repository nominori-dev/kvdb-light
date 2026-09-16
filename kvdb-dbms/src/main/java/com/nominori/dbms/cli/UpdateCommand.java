package com.nominori.dbms.cli;

import com.nominori.exception.RecordNotFoundException;
import com.nominori.model.Key;
import com.nominori.dbms.value.TypedValue;
import com.nominori.dbms.value.TypedValueConverter;
import picocli.CommandLine.Command;
import picocli.CommandLine.Parameters;

@Command(name = "update", description = "Replace an existing value.")
public class UpdateCommand extends BaseCommand {

    @Parameters(index = "0", paramLabel = "<key>", converter = KeyConverter.class, description = "Key name.")
    Key key;

    @Parameters(index = "1", paramLabel = "<value>", converter = TypedValueConverter.class,
            description = "Value as <type>:<literal> (str, int, long, double, bool).")
    TypedValue value;

    @Override
    public void run() {
        try {
            database.update(key, value.value());
            out("OK");
        } catch (RecordNotFoundException e) {
            err("Not found: " + key.getName());
        }
    }
}
