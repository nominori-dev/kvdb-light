package com.nominori.dbms.websocket;

import com.nominori.dbms.api.CommandPort;
import com.nominori.dbms.api.CommandResult;
import com.nominori.dbms.api.CommandSession;
import com.nominori.dbms.command.CommandParser;
import io.quarkus.websockets.next.OnClose;
import io.quarkus.websockets.next.OnOpen;
import io.quarkus.websockets.next.OnTextMessage;
import io.quarkus.websockets.next.WebSocket;
import io.smallrye.mutiny.Uni;
import io.vertx.core.json.JsonObject;
import jakarta.enterprise.context.SessionScoped;
import jakarta.inject.Inject;

import java.io.Serializable;
import java.util.Locale;

/** One command session per connection; never executes the database on an event loop. */
@WebSocket(path = "/ws/cli")
@SessionScoped
public class CommandWebSocket implements Serializable {
    private static final long serialVersionUID = 1L;

    @Inject
    CommandPort port;

    private transient CommandSession session;

    @OnOpen
    public Uni<Void> open() {
        session = port.openSession();
        return Uni.createFrom().voidItem();
    }

    @OnTextMessage
    public Uni<JsonObject> command(String text) {
        try {
            return Uni.createFrom().completionStage(session.execute(CommandParser.parse(text)))
                    .map(CommandWebSocket::response);
        } catch (IllegalArgumentException e) {
            return Uni.createFrom().item(response(CommandResult.error(
                    CommandResult.Code.INVALID_COMMAND, e.getMessage())));
        }
    }

    @OnClose
    public Uni<Void> close() {
        return session == null ? Uni.createFrom().voidItem()
                : Uni.createFrom().completionStage(session.closeAsync());
    }

    private static JsonObject response(CommandResult result) {
        JsonObject json = new JsonObject().put("ok", result.success()).put("code", result.code().name());
        if (result.key() != null) json.put("key", result.key());
        if (result.value() != null) {
            json.put("type", result.value().type().name().toLowerCase(Locale.ROOT));
            json.put("value", result.value().value());
        }
        if (result.message() != null) json.put("message", result.message());
        return json;
    }
}
