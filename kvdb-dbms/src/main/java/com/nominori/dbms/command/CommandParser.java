package com.nominori.dbms.command;

import com.nominori.dbms.api.DbmsCommand;
import com.nominori.dbms.value.TypedValue;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** The text protocol grammar, independent of picocli and WebSockets. */
public final class CommandParser {
    public static final String HELP = "put <key> <type>:<literal> [ttl <seconds>]\n"
            + "get <key>\ndelete <key>\nupdate <key> <type>:<literal>\nbegin\ncommit\nrollback\nhelp";

    private CommandParser() { }

    public static DbmsCommand parse(String line) {
        List<String> tokens = tokenize(line);
        if (tokens.isEmpty()) {
            throw new IllegalArgumentException("Command must not be empty");
        }
        return switch (tokens.getFirst().toLowerCase(Locale.ROOT)) {
            case "put" -> {
                if (tokens.size() != 3 && tokens.size() != 5) {
                    throw new IllegalArgumentException("Usage: put <key> <value> [ttl <seconds>]");
                }
                Long ttl = null;
                if (tokens.size() == 5) {
                    if (!"ttl".equalsIgnoreCase(tokens.get(3))) {
                        throw new IllegalArgumentException("Usage: put <key> <value> [ttl <seconds>]");
                    }
                    try { ttl = Long.parseLong(tokens.get(4)); }
                    catch (NumberFormatException e) {
                        throw new IllegalArgumentException("Invalid TTL seconds: " + tokens.get(4));
                    }
                }
                yield new DbmsCommand.Put(tokens.get(1), TypedValue.parse(tokens.get(2)), ttl);
            }
            case "get" -> {
                requireArity(tokens, 2, "get <key>");
                yield new DbmsCommand.Get(tokens.get(1));
            }
            case "delete" -> {
                requireArity(tokens, 2, "delete <key>");
                yield new DbmsCommand.Delete(tokens.get(1));
            }
            case "update" -> {
                requireArity(tokens, 3, "update <key> <value>");
                yield new DbmsCommand.Update(tokens.get(1), TypedValue.parse(tokens.get(2)));
            }
            case "begin" -> { requireArity(tokens, 1, "begin"); yield new DbmsCommand.Begin(); }
            case "commit" -> { requireArity(tokens, 1, "commit"); yield new DbmsCommand.Commit(); }
            case "rollback" -> { requireArity(tokens, 1, "rollback"); yield new DbmsCommand.Rollback(); }
            case "help" -> { requireArity(tokens, 1, "help"); yield new DbmsCommand.Help(); }
            default -> throw new IllegalArgumentException("Unknown command: " + tokens.getFirst());
        };
    }

    private static void requireArity(List<String> tokens, int size, String usage) {
        if (tokens.size() != size) {
            throw new IllegalArgumentException("Usage: " + usage);
        }
    }

    public static void validateKey(String key) {
        boolean valid = key != null && !key.isEmpty();
        for (int i = 0; valid && i < key.length(); i++) {
            char c = key.charAt(i);
            valid = c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9'
                    || c == '.' || c == '_' || c == '-' || c == ':';
        }
        if (!valid) {
            throw new IllegalArgumentException("invalid key '" + key + "'. Key must match [A-Za-z0-9._:-]+");
        }
    }

    /** Splits at whitespace outside double quotes. The quotes are removed; adjacent parts form one token. */
    public static List<String> tokenize(String line) {
        if (line == null) {
            throw new IllegalArgumentException("Command must not be null");
        }
        List<String> tokens = new ArrayList<>(5);
        int length = line.length();
        int i = 0;
        while (i < length) {
            if (Character.isWhitespace(line.charAt(i))) {
                i++;
                continue;
            }
            String token = null;
            StringBuilder joined = null;
            while (i < length && !Character.isWhitespace(line.charAt(i))) {
                String part;
                if (line.charAt(i) == '"') {
                    int close = line.indexOf('"', i + 1);
                    if (close < 0) {
                        throw new IllegalArgumentException("Unterminated quoted value");
                    }
                    part = line.substring(i + 1, close);
                    i = close + 1;
                } else {
                    int end = i + 1;
                    while (end < length && isPlain(line.charAt(end))) end++;
                    part = line.substring(i, end);
                    i = end;
                }
                if (token == null) {
                    token = part;
                } else {
                    if (joined == null) joined = new StringBuilder(token);
                    joined.append(part);
                }
            }
            tokens.add(joined == null ? token : joined.toString());
        }
        return tokens;
    }

    private static boolean isPlain(char c) {
        return c != '"' && (c > ' ' && c < 128 || !Character.isWhitespace(c));
    }
}
