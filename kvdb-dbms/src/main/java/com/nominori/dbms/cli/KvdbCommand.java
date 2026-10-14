package com.nominori.dbms.cli;

import com.nominori.dbms.command.CommandParser;

import io.quarkus.picocli.runtime.annotations.TopCommand;
import io.quarkus.runtime.QuarkusApplication;
import io.quarkus.runtime.annotations.QuarkusMain;
import jakarta.inject.Inject;
import picocli.CommandLine;
import picocli.CommandLine.Command;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;

@QuarkusMain
@TopCommand
@Command(name = "kvdb", mixinStandardHelpOptions = true, description = "kvdb-light console and WebSocket DBMS.",
        subcommands = {PutCommand.class, GetCommand.class, DeleteCommand.class, UpdateCommand.class,
                BeginCommand.class, CommitCommand.class, RollbackCommand.class, ServeCommand.class})
public class KvdbCommand implements QuarkusApplication {

    @Inject
    CommandLine.IFactory factory;

    @Inject
    CliAdapter adapter;

    @Override
    public int run(String... args) {
        CommandLine commandLine = new CommandLine(this, factory);
        try {
            if (args.length > 0) {
                if (args.length == 1 && "help".equalsIgnoreCase(args[0])) {
                    commandLine.usage(System.out);
                    return 0;
                }
                return commandLine.execute(args);
            }
            return interactive(commandLine);
        } finally {
            adapter.close();
        }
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
            String[] tokens;
            try {
                tokens = tokenize(line);
            } catch (IllegalArgumentException e) {
                System.err.println(e.getMessage());
                continue;
            }
            if (tokens.length == 0) {
                continue;
            }
            commandLine.execute(tokens);
        }
        return 0;
    }

    static String[] tokenize(String line) {
        return CommandParser.tokenize(line).toArray(String[]::new);
    }
}
