package com.nominori.dbms.resp;

import com.nominori.dbms.api.CommandResult;
import com.nominori.dbms.api.DbmsCommand;
import com.nominori.dbms.cli.CliAdapter;
import com.nominori.dbms.value.TypedValue;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
@TestProfile(RespServerTest.Profile.class)
class RespServerTest {
    public static class Profile implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of("kvdb.resp-port", "0");
        }
    }

    @Inject
    RespServer server;

    @Inject
    CliAdapter console;

    @Test
    void storesReadsAndDeletesText() throws Exception {
        try (var client = new Client()) {
            client.check("+PONG\r\n", "ping");
            client.check("+OK\r\n", "SET", "resp:key", "héllo\r\n+OK");
            client.check("$11\r\nhéllo\r\n+OK\r\n", "GET", "resp:key");
            client.check("$-1\r\n", "GET", "resp:missing");
            client.check("+OK\r\n", "SET", "resp:ttl", "x", "ex", "100");
            client.check(":2\r\n", "DEL", "resp:key", "resp:missing", "resp:ttl");
            client.check(":0\r\n", "DEL", "resp:key");
        }
    }

    @Test
    void sharesDataWithOtherAdapters() throws Exception {
        try (var client = new Client()) {
            console.execute(new DbmsCommand.Put("resp:typed", TypedValue.parse("double:1.5"), null));
            client.check("$3\r\n1.5\r\n", "GET", "resp:typed");
            client.check("+OK\r\n", "SET", "resp:typed", "7");
            assertEquals("7", console.execute(new DbmsCommand.Get("resp:typed")).value().value());

            assertTrue(console.execute(new DbmsCommand.Begin()).success());
            client.check("-TRYAGAIN Another session has an active transaction; retry later\r\n", "GET", "resp:typed");
            client.check("+OK\r\n", "MULTI");
            client.check("+QUEUED\r\n", "SET", "resp:typed", "8");
            client.check("-TRYAGAIN Another session has an active transaction; retry later\r\n", "EXEC");
            assertTrue(console.execute(new DbmsCommand.Rollback()).success());
            client.check("$1\r\n7\r\n", "GET", "resp:typed");
        } finally {
            console.close();
        }
    }

    @Test
    void multiRunsQueuedCommandsTogether() throws Exception {
        try (var client = new Client(); var other = new Client()) {
            client.check("+OK\r\n", "MULTI");
            client.check("+QUEUED\r\n", "SET", "resp:a", "1");
            client.check("+QUEUED\r\n", "PING");
            client.check("+QUEUED\r\n", "SET", "bad key", "1");
            client.check("+QUEUED\r\n", "DEL", "resp:a", "resp:none");
            client.check("+QUEUED\r\n", "GET", "resp:a");
            client.check("+QUEUED\r\n", "SET", "resp:b", "2");
            other.check("$-1\r\n", "GET", "resp:b");
            client.check("*6\r\n+OK\r\n+PONG\r\n-ERR invalid key 'bad key'. Key must match [A-Za-z0-9._:-]+\r\n"
                    + ":1\r\n$-1\r\n+OK\r\n", "EXEC");
            other.check("$1\r\n2\r\n", "GET", "resp:b");

            client.check("+OK\r\n", "MULTI");
            client.check("*0\r\n", "EXEC");
            client.check("+OK\r\n", "MULTI");
            client.check("+QUEUED\r\n", "SET", "resp:b", "3");
            client.check("+OK\r\n", "DISCARD");
            client.check("+OK\r\n", "MULTI");
            client.check("+QUEUED\r\n", "SET", "resp:b", "3");
            client.check("-ERR unknown command 'NOPE'\r\n", "nope");
            client.check("-EXECABORT Transaction discarded because of previous errors.\r\n", "EXEC");
            client.check("$1\r\n2\r\n", "GET", "resp:b");
            client.check("-ERR EXEC without MULTI\r\n", "EXEC");
            client.check("-ERR DISCARD without MULTI\r\n", "DISCARD");
        }
    }

    @Test
    void errorsKeepTheConnectionUsableAndCannotForgeReplies() throws Exception {
        try (var client = new Client()) {
            client.check("-ERR wrong number of arguments for 'get' command\r\n", "GET");
            client.check("-ERR invalid key 'a  +OK'. Key must match [A-Za-z0-9._:-]+\r\n", "GET", "a\r\n+OK");
            client.check("-ERR syntax error, the only supported option is EX seconds\r\n", "SET", "k", "v", "NX");
            client.check("-ERR invalid expire time in 'set' command\r\n", "SET", "k", "v", "EX", "0");
            client.check("-ERR value is not an integer or out of range\r\n", "SET", "k", "v", "EX", "soon");
            client.check("-NOPROTO unsupported protocol version\r\n", "HELLO", "3");
            client.sendRaw("*2\r\n$3\r\nGET\r\n$2\r\n\u00ff\u00fe\r\n".getBytes(StandardCharsets.ISO_8859_1));
            client.expect("-ERR keys and values must be valid UTF-8\r\n");
            client.check("+PONG\r\n", "PING");
        }
    }

    @Test
    void protocolErrorsAndQuitCloseTheConnection() throws Exception {
        try (var client = new Client()) {
            client.sendRaw((command("PING") + "POST / HTTP/1.1\r\n" + command("SET", "resp:evil", "1"))
                    .getBytes(StandardCharsets.UTF_8));
            client.expect("+PONG\r\n-ERR Protocol error: expected '*'\r\n");
            assertEquals(-1, client.socket.getInputStream().read());
        }
        try (var client = new Client()) {
            client.check("$-1\r\n", "GET", "resp:evil");
            client.sendRaw((command("QUIT") + command("PING")).getBytes(StandardCharsets.UTF_8));
            client.expect("+OK\r\n");
            assertEquals(-1, client.socket.getInputStream().read());
        }
    }

    @Test
    void answersALargePipelineInOrder() throws Exception {
        int count = 20_000;
        try (var client = new Client()) {
            StringBuilder requests = new StringBuilder();
            StringBuilder expected = new StringBuilder();
            for (int i = 0; i < count; i++) {
                String value = Integer.toString(i);
                switch (i % 4) {
                    case 0 -> { requests.append(command("SET", "resp:p", value)); expected.append("+OK\r\n"); }
                    case 1 -> {
                        requests.append(command("GET", "resp:p"));
                        String previous = Integer.toString(i - 1);
                        expected.append("$").append(previous.length()).append("\r\n").append(previous).append("\r\n");
                    }
                    case 2 -> {
                        requests.append(command("ECHO", value));
                        expected.append("$").append(value.length()).append("\r\n").append(value).append("\r\n");
                    }
                    default -> { requests.append(command("NOPE")); expected.append("-ERR unknown command 'NOPE'\r\n"); }
                }
            }
            // The client does not read until everything is sent, so replies pile up at the server.
            Thread sender = Thread.startVirtualThread(() -> {
                try {
                    client.sendRaw(requests.toString().getBytes(StandardCharsets.UTF_8));
                } catch (IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            });
            Thread.sleep(200);
            client.expect(expected.toString());
            sender.join();
        }
    }

    private static String command(String... arguments) {
        StringBuilder out = new StringBuilder("*" + arguments.length + "\r\n");
        for (String argument : arguments) {
            out.append("$").append(argument.getBytes(StandardCharsets.UTF_8).length).append("\r\n")
                    .append(argument).append("\r\n");
        }
        return out.toString();
    }

    private final class Client implements AutoCloseable {
        private final Socket socket = new Socket("127.0.0.1", server.actualPort());

        Client() throws IOException {
            socket.setSoTimeout(10_000);
        }

        void sendRaw(byte[] data) throws IOException {
            socket.getOutputStream().write(data);
        }

        void expect(String reply) throws IOException {
            int length = reply.getBytes(StandardCharsets.UTF_8).length;
            assertEquals(reply, new String(socket.getInputStream().readNBytes(length), StandardCharsets.UTF_8));
        }

        void check(String reply, String... arguments) throws IOException {
            sendRaw(command(arguments).getBytes(StandardCharsets.UTF_8));
            expect(reply);
        }

        @Override
        public void close() throws IOException {
            socket.close();
        }
    }
}
