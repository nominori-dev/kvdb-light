package com.nominori.dbms.websocket;

import com.nominori.dbms.api.DbmsCommand;
import com.nominori.dbms.api.CommandResult;
import com.nominori.dbms.cli.CliAdapter;
import com.nominori.dbms.value.TypedValue;
import jakarta.inject.Inject;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.vertx.core.json.JsonObject;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
class CommandWebSocketTest {
    @TestHTTPResource("/ws/cli")
    URI endpoint;

    @Inject
    CliAdapter console;

    @Test
    void roundTripsNativeTypesAndQuotedStrings() throws Exception {
        try (var client = connect()) {
            String[][] values = {{"str", "hello world:colon"}, {"int", "42"},
                    {"long", "9223372036854775807"}, {"double", "1.25"}, {"bool", "true"}};
            for (String[] value : values) {
                String key = "ws_" + value[0];
                assertEquals("OK", client.command("put " + key + " " + value[0] + ":\"" + value[1] + "\"").getString("code"));
                JsonObject result = client.command("get " + key);
                assertTrue(result.getBoolean("ok"));
                assertEquals("VALUE", result.getString("code"));
                assertEquals(value[0], result.getString("type"));
                assertEquals(key, result.getString("key"));
            }
            assertEquals("hello world:colon", client.command("get ws_str").getString("value"));
            assertEquals(42, client.command("get ws_int").getInteger("value"));
            assertEquals(Long.MAX_VALUE, client.command("get ws_long").getLong("value"));
            assertEquals(1.25, client.command("get ws_double").getDouble("value"));
            assertTrue(client.command("get ws_bool").getBoolean("value"));
            assertEquals("OK", client.command("update ws_int int:43").getString("code"));
            assertEquals(43, client.command("get ws_int").getInteger("value"));
            assertEquals("DELETED", client.command("delete ws_int").getString("code"));
            assertEquals("NOT_FOUND", client.command("get ws_int").getString("code"));
            assertEquals("OK", client.command("put ws_ttl int:1 ttl 0").getString("code"));
            assertEquals("NOT_FOUND", client.command("get ws_ttl").getString("code"));
        }
    }

    @Test
    void malformedCommandsReturnErrorsAndKeepConnectionUsable() throws Exception {
        try (var client = connect()) {
            for (String command : new String[]{"unknown", "get", "get too many", "get bad/key",
                    "put key foo:bar", "put key int:1 ttl -1", "put key int:1 ttl 9223372036854775807",
                    "put key str:\"unfinished"}) {
                JsonObject error = client.command(command);
                assertFalse(error.getBoolean("ok"), command);
                assertEquals("INVALID_COMMAND", error.getString("code"), command);
                assertNotNull(error.getString("message"));
            }
            assertEquals("TRANSACTION_ERROR", client.command("commit").getString("code"));
            assertEquals("NOT_FOUND", client.command("update ws_missing int:1").getString("code"));
            assertEquals("HELP", client.command("help").getString("code"));
            assertEquals("OK", client.command("put ws_after_error bool:true").getString("code"));
            assertTrue(client.command("get ws_after_error").getBoolean("value"));
        }
    }

    @Test
    void transactionCannotBeHijackedAndDisconnectRollsBack() throws Exception {
        try (var owner = connect(); var other = connect()) {
            assertEquals("OK", owner.command("put ws_isolated int:1").getString("code"));
            assertEquals("OK", owner.command("begin").getString("code"));
            assertEquals("OK", owner.command("update ws_isolated int:2").getString("code"));
            assertEquals(2, owner.command("get ws_isolated").getInteger("value"));
            assertEquals("TRANSACTION_BUSY", other.command("get ws_isolated").getString("code"));
            assertEquals("TRANSACTION_BUSY", other.command("put ws_isolated int:3").getString("code"));
            assertEquals("TRANSACTION_ERROR", other.command("commit").getString("code"));
            assertEquals("TRANSACTION_ERROR", other.command("rollback").getString("code"));
            owner.close();
            JsonObject result = awaitReleased(other, "get ws_isolated");
            assertEquals("VALUE", result.getString("code"));
            assertEquals(1, result.getInteger("value"));
            assertEquals("OK", other.command("begin").getString("code"));
            assertEquals("OK", other.command("rollback").getString("code"));
        }
    }

    @Test
    void pipelinedCommandsStayOrderedAndCommitIsVisibleToOtherConnections() throws Exception {
        try (var client = connect()) {
            client.send("begin");
            client.send("put ws_pipeline int:7");
            client.send("commit");
            client.send("get ws_pipeline");
            for (int i = 0; i < 3; i++) assertEquals("OK", client.receive().getString("code"));
            assertEquals(7, client.receive().getInteger("value"));
        }
        try (var other = connect()) {
            assertEquals(7, other.command("get ws_pipeline").getInteger("value"));
        }
    }

    @Test
    void repliesStayInOrderWhenFastErrorsFollowSlowCommands() throws Exception {
        int count = 3000;
        try (var client = connect()) {
            for (int i = 0; i < count; i += 3) {
                client.send("put ws_order int:" + i);
                client.send("unknown");
                client.send("get ws_order");
            }
            for (int i = 0; i < count; i += 3) {
                assertEquals("OK", client.receive().getString("code"));
                assertEquals("INVALID_COMMAND", client.receive().getString("code"));
                assertEquals(i, client.receive().getInteger("value"));
            }
        }
    }

    @Test
    void jsonEscapesText() throws Exception {
        try (var client = connect()) {
            client.command("put ws_escape str:\"a\\b\t\u0001é🚀\"");
            assertEquals("a\\b\t\u0001é🚀", client.command("get ws_escape").getString("value"));
        }
    }

    @Test
    void plainHttpRequestIsRefused() throws Exception {
        try (var http = HttpClient.newHttpClient()) {
            var response = http.send(java.net.http.HttpRequest.newBuilder(endpoint).build(),
                    java.net.http.HttpResponse.BodyHandlers.discarding());
            assertEquals(426, response.statusCode());
        }
    }

    @Test
    void consoleAndWebSocketAdaptersUseTheSamePortAndDatabase() throws Exception {
        try (var client = connect()) {
            assertEquals("OK", client.command("put ws_console int:1").getString("code"));
            assertEquals(1, console.execute(new DbmsCommand.Get("ws_console")).value().value());
            assertEquals(CommandResult.Code.OK, console.execute(new DbmsCommand.Begin()).code());
            console.execute(new DbmsCommand.Update("ws_console", TypedValue.parse("int:2")));
            assertEquals("TRANSACTION_BUSY", client.command("get ws_console").getString("code"));
            assertEquals("TRANSACTION_ERROR", client.command("commit").getString("code"));
            assertEquals(CommandResult.Code.OK, console.execute(new DbmsCommand.Commit()).code());
            assertEquals(2, client.command("get ws_console").getInteger("value"));
        } finally {
            console.close();
        }
    }

    private JsonObject awaitReleased(Client client, String command) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        JsonObject result;
        do {
            result = client.command(command);
            if (!"TRANSACTION_BUSY".equals(result.getString("code"))) return result;
            Thread.sleep(10);
        } while (System.nanoTime() < deadline);
        fail("Disconnected client did not release its transaction");
        return result;
    }

    private Client connect() throws Exception {
        return new Client(URI.create(endpoint.toString().replaceFirst("^http", "ws")));
    }

    private static final class Client implements AutoCloseable, WebSocket.Listener {
        private final HttpClient http = HttpClient.newHttpClient();
        private final BlockingQueue<String> messages = new LinkedBlockingQueue<>();
        private final CountDownLatch disconnected = new CountDownLatch(1);
        private final StringBuilder fragments = new StringBuilder();
        private final WebSocket socket;
        private boolean closed;
        private volatile Throwable failure;

        Client(URI uri) throws Exception {
            socket = http.newWebSocketBuilder().buildAsync(uri, this).get(5, TimeUnit.SECONDS);
        }

        @Override
        public void onOpen(WebSocket socket) { socket.request(1); }

        @Override
        public CompletionStage<?> onText(WebSocket socket, CharSequence data, boolean last) {
            fragments.append(data);
            if (last) {
                messages.add(fragments.toString());
                fragments.setLength(0);
            }
            socket.request(1);
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public CompletionStage<?> onClose(WebSocket socket, int status, String reason) {
            disconnected.countDown();
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public void onError(WebSocket socket, Throwable error) {
            failure = error;
            disconnected.countDown();
        }

        void send(String command) throws Exception {
            socket.sendText(command, true).get(5, TimeUnit.SECONDS);
        }

        JsonObject receive() throws Exception {
            String message = messages.poll(5, TimeUnit.SECONDS);
            assertNotNull(message, "No response; client failure=" + failure);
            return new JsonObject(message);
        }

        JsonObject command(String command) throws Exception {
            send(command);
            return receive();
        }

        @Override
        public void close() throws Exception {
            if (closed) return;
            closed = true;
            try {
                socket.sendClose(WebSocket.NORMAL_CLOSURE, "done").get(5, TimeUnit.SECONDS);
                assertTrue(disconnected.await(5, TimeUnit.SECONDS));
            } finally {
                socket.abort();
                http.close();
            }
        }
    }
}
