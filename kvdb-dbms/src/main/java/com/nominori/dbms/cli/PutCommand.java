package com.nominori.dbms.cli;

import com.nominori.model.Key;
import com.nominori.dbms.value.TypedValue;
import com.nominori.dbms.value.TypedValueConverter;
import picocli.CommandLine.Command;
import picocli.CommandLine.Parameters;

import java.time.DateTimeException;
import java.time.Duration;

@Command(name = "put", description = "Store a value under a key, optionally with a TTL.")
public class PutCommand extends BaseCommand {

    @Parameters(index = "0", paramLabel = "<key>", converter = KeyConverter.class, description = "Key name.")
    Key key;

    @Parameters(index = "1", paramLabel = "<value>", converter = TypedValueConverter.class,
            description = "Value as <type>:<literal> (str, int, long, double, bool).")
    TypedValue value;

    @Parameters(index = "2", arity = "0..1", paramLabel = "ttl", description = "Optional TTL keyword.")
    String ttlKeyword;

    @Parameters(index = "3", arity = "0..1", paramLabel = "<seconds>", description = "TTL in seconds.")
    String ttlSeconds;

    @Override
    public void run() {
        if (ttlKeyword == null && ttlSeconds == null) {
            database.put(key, value.value());
            out("OK");
            return;
        }
        if (ttlKeyword == null || ttlSeconds == null || !"ttl".equalsIgnoreCase(ttlKeyword)) {
            err("Usage: put <key> <value> [ttl <seconds>]");
            return;
        }
        long seconds;
        try {
            seconds = Long.parseLong(ttlSeconds);
        } catch (NumberFormatException e) {
            err("Invalid TTL seconds: " + ttlSeconds);
            return;
        }
        if (seconds < 0) {
            err("TTL seconds must be non-negative");
            return;
        }
        try {
            database.put(key, value.value(), Duration.ofSeconds(seconds));
        } catch (ArithmeticException | DateTimeException e) {
            err("Invalid TTL seconds: " + ttlSeconds);
            return;
        }
        out("OK");
    }
}
