package com.nominori.dbms.websocket;

import com.nominori.dbms.api.CommandPort;
import com.nominori.dbms.api.CommandResult;
import com.nominori.dbms.api.CommandSession;
import com.nominori.dbms.command.CommandParser;
import com.nominori.dbms.net.OrderedReplies;
import io.netty.handler.flush.FlushConsolidationHandler;
import io.vertx.core.Vertx;
import io.vertx.core.http.HttpHeaders;
import io.vertx.core.http.HttpServerRequest;
import io.vertx.core.http.ServerWebSocket;
import io.vertx.core.net.impl.ConnectionBase;
import io.vertx.ext.web.Router;
import io.vertx.ext.web.RoutingContext;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/**
 * One command session per connection; never executes the database on an event loop.
 *
 * <p>Uses the Vert.x WebSocket directly because Quarkus WebSockets Next cannot pause a client.
 */
@ApplicationScoped
public class CommandWebSocket {

    @Inject
    CommandPort port;

    void register(@Observes Router router) {
        router.route("/ws/cli").handler(this::upgrade);
    }

    private void upgrade(RoutingContext context) {
        HttpServerRequest request = context.request();
        if (!"websocket".equalsIgnoreCase(request.getHeader(HttpHeaders.UPGRADE))) {
            context.response().setStatusCode(426).putHeader(HttpHeaders.UPGRADE, "websocket").end();
            return;
        }
        if (request.connection() instanceof ConnectionBase connection) {
            // Vert.x flushes after every message; this turns a group of replies into one network write.
            connection.channel().pipeline().addFirst(new FlushConsolidationHandler(
                    FlushConsolidationHandler.DEFAULT_EXPLICIT_FLUSH_AFTER_FLUSHES, true));
        }
        request.toWebSocket().onSuccess(this::open);
    }

    private void open(ServerWebSocket socket) {
        CommandSession session;
        try {
            session = port.openSession();
        } catch (IllegalStateException e) {
            socket.close((short) 1001, "Server is stopping");
            return;
        }
        OrderedReplies replies = new OrderedReplies(Vertx.currentContext(), socket, socket, () -> { });
        socket.textMessageHandler(text -> replies.add(execute(session, text),
                result -> socket.writeTextMessage(JsonResponse.of(result))));
        socket.closeHandler(ignored -> {
            replies.close();
            session.closeAsync();
        });
        // A protocol error also closes the socket, which cleans up above.
        socket.exceptionHandler(ignored -> { });
    }

    private static CompletionStage<CommandResult> execute(CommandSession session, String text) {
        try {
            return session.execute(CommandParser.parse(text));
        } catch (IllegalArgumentException e) {
            return CompletableFuture.completedFuture(
                    CommandResult.error(CommandResult.Code.INVALID_COMMAND, e.getMessage()));
        }
    }
}
