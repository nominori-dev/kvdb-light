package com.nominori.dbms.cli;

import com.nominori.dbms.api.DbmsCommand;
import com.nominori.dbms.value.TypedValue;
import picocli.CommandLine.Command;
import picocli.CommandLine.Parameters;

@Command(name = "update", description = "Replace an existing value.")
public class UpdateCommand extends BaseCommand {
    @Parameters(index = "0", paramLabel = "<key>", converter = KeyConverter.class, description = "Key name.")
    String key;

    @Parameters(index = "1", paramLabel = "<value>", converter = TypedValueConverter.class,
            description = "Value as <type>:<literal> (str, int, long, double, bool).")
    TypedValue value;

    @Override
    public void run() {
        execute(new DbmsCommand.Update(key, value));
    }
}
