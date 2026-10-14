package com.nominori.dbms.cli;

import com.nominori.dbms.api.DbmsCommand;
import com.nominori.dbms.value.TypedValue;
import picocli.CommandLine.Command;
import picocli.CommandLine.Parameters;

@Command(name = "put", description = "Store a value under a key, optionally with a TTL.")
public class PutCommand extends BaseCommand {
    @Parameters(index = "0", paramLabel = "<key>", converter = KeyConverter.class, description = "Key name.")
    String key;

    @Parameters(index = "1", paramLabel = "<value>", converter = TypedValueConverter.class,
            description = "Value as <type>:<literal> (str, int, long, double, bool).")
    TypedValue value;

    @Parameters(index = "2", arity = "0..1", paramLabel = "ttl", description = "Optional TTL keyword.")
    String ttlKeyword;

    @Parameters(index = "3", arity = "0..1", paramLabel = "<seconds>", description = "TTL in seconds.")
    String ttlSeconds;

    @Override
    public void run() {
        Long seconds = null;
        if (ttlKeyword != null || ttlSeconds != null) {
            if (ttlKeyword == null || ttlSeconds == null || !"ttl".equalsIgnoreCase(ttlKeyword)) {
                err("Usage: put <key> <value> [ttl <seconds>]");
                return;
            }
            try {
                seconds = Long.parseLong(ttlSeconds);
            } catch (NumberFormatException e) {
                err("Invalid TTL seconds: " + ttlSeconds);
                return;
            }
        }
        execute(new DbmsCommand.Put(key, value, seconds));
    }
}
