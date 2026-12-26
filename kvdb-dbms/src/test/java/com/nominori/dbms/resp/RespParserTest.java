package com.nominori.dbms.resp;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RespParserTest {
    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static List<List<String>> parse(byte[] input, int chunk) throws Exception {
        RespParser parser = new RespParser();
        List<List<String>> commands = new ArrayList<>();
        for (int i = 0; i < input.length; i += chunk) {
            parser.add(Arrays.copyOfRange(input, i, Math.min(input.length, i + chunk)));
            List<byte[]> command;
            while ((command = parser.next()) != null) {
                commands.add(command.stream().map(b -> new String(b, StandardCharsets.UTF_8)).toList());
            }
        }
        return commands;
    }

    @Test
    void parsesCommandsHoweverTheyAreSplit() throws Exception {
        String large = "x\r\n$5".repeat(300);
        byte[] input = bytes("*1\r\n$4\r\nPING\r\n*0\r\n*3\r\n$3\r\nSET\r\n$1\r\nk\r\n$0\r\n\r\n"
                + "*2\r\n$4\r\nECHO\r\n$" + large.length() + "\r\n" + large + "\r\n*1\r\n$4\r\nQUIT\r\n");
        List<List<String>> expected = List.of(List.of("PING"), List.of("SET", "k", ""),
                List.of("ECHO", large), List.of("QUIT"));
        for (int chunk = 1; chunk <= input.length; chunk++) {
            assertEquals(expected, parse(input, chunk), "chunk size " + chunk);
        }
    }

    @Test
    void rejectsInvalidInputWithoutWaitingForMore() {
        for (String input : new String[]{"PING\r\n", "GET / HTTP/1.1\r\n", "*-1\r\n", "*\r\n", "*x\r\n", "*1\r\n:1\r\n",
                "*1\r\n$-1\r\n", "*1\r\n$3\r\nabcde", "*1\r\n$99999999\r\n", "*9999999\r\n", "*1\rX",
                "*" + "0".repeat(20)}) {
            assertThrows(RespParser.ProtocolException.class, () -> parse(bytes(input), input.length()), input);
        }
    }

    @Test
    void limitsTheWholeCommand() {
        byte[] part = bytes("$9000000\r\n" + "x".repeat(9_000_000) + "\r\n");
        RespParser parser = new RespParser();
        parser.add(bytes("*2\r\n"));
        parser.add(part);
        parser.add(part);
        assertThrows(RespParser.ProtocolException.class, parser::next);
    }
}
