package com.nominori.dbms.cli;

import io.quarkus.picocli.runtime.annotations.TopCommand;
import io.quarkus.runtime.QuarkusApplication;
import io.quarkus.runtime.annotations.QuarkusMain;
import jakarta.inject.Inject;
import picocli.CommandLine;
import picocli.CommandLine.Command;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;

@QuarkusMain
@TopCommand
@Command(name = "kvdb", mixinStandardHelpOptions = true, description = "kvdb-light in-memory key-value console.",
        subcommands = {PutCommand.class, GetCommand.class, DeleteCommand.class, UpdateCommand.class})
public class KvdbCommand implements QuarkusApplication {

    @Inject
    CommandLine.IFactory factory;

    @Override
    public int run(String... args) {
        CommandLine commandLine = new CommandLine(this, factory);
        if (args.length > 0) {
            if (args.length == 1 && "help".equalsIgnoreCase(args[0])) {
                commandLine.usage(System.out);
                return 0;
            }
            return commandLine.execute(args);
        }
        return interactive(commandLine);
    }

    private int interactive(CommandLine commandLine) {
        BufferedReader reader = new BufferedReader(new InputStreamReader(System.in));
        System.out.println("kvdb-light console (type 'help' for commands, 'exit' to quit)");
        while (true) {
            System.out.print("kvdb> ");
            String line;
            try {
                line = reader.readLine();
            } catch (IOException e) {
                break;
            }
            if (line == null) {
                System.out.println();
                break;
            }
            line = line.trim();
            if (line.isEmpty()) {
                continue;
            }
            if ("exit".equalsIgnoreCase(line) || "quit".equalsIgnoreCase(line)) {
                break;
            }
            if ("help".equalsIgnoreCase(line)) {
                commandLine.usage(System.out);
                continue;
            }
            String[] tokens = tokenize(line);
            if (tokens.length == 0) {
                continue;
            }
            commandLine.execute(tokens);
        }
        return 0;
    }

    static String[] tokenize(String line) {
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        boolean hasToken = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                inQuotes = !inQuotes;
                hasToken = true;
            } else if (Character.isWhitespace(c) && !inQuotes) {
                if (hasToken) {
                    tokens.add(current.toString());
                    current.setLength(0);
                    hasToken = false;
                }
            } else {
                current.append(c);
                hasToken = true;
            }
        }
        if (hasToken) {
            tokens.add(current.toString());
        }
        return tokens.toArray(new String[0]);
    }
}
