package com.nominori.dbms.resp;

import com.nominori.dbms.api.AtomicResult;
import com.nominori.dbms.api.CommandResult;
import com.nominori.dbms.api.CommandSession;
import com.nominori.dbms.api.DbmsCommand;
import com.nominori.dbms.net.OrderedReplies;
import com.nominori.dbms.value.TypedValue;
import com.nominori.dbms.value.ValueType;
import io.vertx.core.Context;
import io.vertx.core.buffer.Buffer;
import io.vertx.core.net.NetSocket;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/** Translates one client's Redis commands to the command port. Runs on the connection's event loop. */
final class RespConnection {

    /** Database commands behind one Redis command, and how to write their results as its reply. */
    private record Operation(List<DbmsCommand> commands, Consumer<List<CommandResult>> reply) {
    }

    private static final class RespException extends Exception {
        RespException(String message) {
            super(message, null, false, false);
        }
    }

    private final NetSocket socket;
    private final CommandSession session;
    private final OrderedReplies replies;
    private final RespParser parser = new RespParser();
    private Buffer output = Buffer.buffer();
    /** Commands queued since MULTI, or null outside a transaction. */
    private List<Operation> queued;
    private boolean queueInvalid;
    private boolean closing;

    RespConnection(Context context, NetSocket socket, CommandSession session) {
        this.socket = socket;
        this.session = session;
        this.replies = new OrderedReplies(context, socket, socket, this::flush);
        socket.handler(this::receive);
        socket.exceptionHandler(ignored -> socket.close());
        socket.closeHandler(ignored -> {
            replies.close();
            session.closeAsync();
        });
    }

    private void receive(Buffer chunk) {
        if (closing) return;
        parser.add(chunk.getBytes());
        try {
            List<byte[]> arguments;
            while (!closing && (arguments = parser.next()) != null) {
                try {
                    handle(arguments);
                } catch (RespException e) {
                    queueInvalid |= queued != null;
                    reply(() -> error(e.getMessage()));
                }
            }
        } catch (RespParser.ProtocolException e) {
            reply(() -> error("ERR Protocol error: " + e.getMessage()));
            closeAfterReplies();
        }
    }

    private void handle(List<byte[]> arguments) throws RespException {
        String name = new String(arguments.getFirst(), StandardCharsets.ISO_8859_1).toUpperCase(Locale.ROOT);
        switch (name) {
            case "MULTI" -> {
                arity(arguments, name, 1, 1);
                if (queued != null) {
                    reply(() -> error("ERR MULTI calls can not be nested"));
                    return;
                }
                queued = new ArrayList<>();
                queueInvalid = false;
                reply(() -> line("+OK"));
            }
            case "DISCARD" -> {
                arity(arguments, name, 1, 1);
                if (queued == null) throw new RespException("ERR DISCARD without MULTI");
                queued = null;
                reply(() -> line("+OK"));
            }
            case "EXEC" -> {
                arity(arguments, name, 1, 1);
                if (queued == null) throw new RespException("ERR EXEC without MULTI");
                execute();
            }
            case "QUIT" -> {
                reply(() -> line("+OK"));
                closeAfterReplies();
            }
            default -> {
                Operation operation = operation(name, arguments);
                if (queued != null) {
                    queued.add(operation);
                    reply(() -> line("+QUEUED"));
                } else {
                    run(operation);
                }
            }
        }
    }

    private void run(Operation operation) {
        List<DbmsCommand> commands = operation.commands();
        if (commands.isEmpty()) {
            reply(() -> operation.reply().accept(List.of()));
        } else if (commands.size() == 1) {
            replies.add(session.execute(commands.getFirst()), result -> operation.reply().accept(List.of(result)));
        } else {
            List<CompletableFuture<CommandResult>> results = commands.stream()
                    .map(command -> session.execute(command).toCompletableFuture()).toList();
            replies.add(CompletableFuture.allOf(results.toArray(CompletableFuture[]::new)),
                    ignored -> operation.reply().accept(results.stream().map(CompletableFuture::join).toList()));
        }
    }

    private void execute() {
        List<Operation> operations = queued;
        queued = null;
        if (queueInvalid) {
            reply(() -> error("EXECABORT Transaction discarded because of previous errors."));
            return;
        }
        List<DbmsCommand> commands = operations.stream().flatMap(o -> o.commands().stream()).toList();
        replies.add(session.executeAtomically(commands), (AtomicResult result) -> {
            if (result.failure() != null) {
                failure(result.failure());
                return;
            }
            line("*" + operations.size());
            int next = 0;
            for (Operation operation : operations) {
                int size = operation.commands().size();
                operation.reply().accept(result.results().subList(next, next + size));
                next += size;
            }
        });
    }

    private Operation operation(String name, List<byte[]> arguments) throws RespException {
        return switch (name) {
            case "GET" -> {
                arity(arguments, name, 2, 2);
                yield new Operation(List.of(new DbmsCommand.Get(text(arguments.get(1)))), results -> {
                    CommandResult result = results.getFirst();
                    switch (result.code()) {
                        case VALUE -> bulk(result.value().value().toString().getBytes(StandardCharsets.UTF_8));
                        case NOT_FOUND -> line("$-1");
                        default -> failure(result);
                    }
                });
            }
            case "SET" -> {
                arity(arguments, name, 3, Integer.MAX_VALUE);
                var put = new DbmsCommand.Put(text(arguments.get(1)),
                        new TypedValue(ValueType.STR, text(arguments.get(2))), ttl(arguments));
                yield new Operation(List.of(put), results -> {
                    if (results.getFirst().success()) line("+OK");
                    else failure(results.getFirst());
                });
            }
            case "DEL" -> {
                arity(arguments, name, 2, Integer.MAX_VALUE);
                List<DbmsCommand> deletes = new ArrayList<>();
                for (byte[] key : arguments.subList(1, arguments.size())) {
                    deletes.add(new DbmsCommand.Delete(text(key)));
                }
                yield new Operation(deletes, results -> {
                    int deleted = 0;
                    for (CommandResult result : results) {
                        if (result.success()) deleted++;
                        else if (result.code() != CommandResult.Code.NOT_FOUND) {
                            failure(result);
                            return;
                        }
                    }
                    line(":" + deleted);
                });
            }
            case "PING" -> {
                arity(arguments, name, 1, 2);
                yield constant(arguments.size() == 1 ? () -> line("+PONG") : () -> bulk(arguments.get(1)));
            }
            case "ECHO" -> {
                arity(arguments, name, 2, 2);
                yield constant(() -> bulk(arguments.get(1)));
            }
            case "SELECT" -> {
                arity(arguments, name, 2, 2);
                if (!"0".equals(text(arguments.get(1)))) throw new RespException("ERR DB index is out of range");
                yield constant(() -> line("+OK"));
            }
            case "HELLO" -> {
                if (arguments.size() > 1 && !"2".equals(text(arguments.get(1)))) {
                    throw new RespException("NOPROTO unsupported protocol version");
                }
                if (arguments.size() > 2) throw new RespException("ERR HELLO options are not supported");
                yield constant(this::hello);
            }
            // Client libraries send these when they connect.
            case "CLIENT" -> {
                String action = arguments.size() < 2 ? "" : text(arguments.get(1)).toUpperCase(Locale.ROOT);
                if (!action.equals("SETINFO") && !action.equals("SETNAME")) {
                    throw new RespException("ERR unsupported CLIENT subcommand");
                }
                yield constant(() -> line("+OK"));
            }
            case "COMMAND" -> constant(() -> line("*0"));
            default -> throw new RespException("ERR unknown command '" + name + "'");
        };
    }

    private static Operation constant(Runnable reply) {
        return new Operation(List.of(), ignored -> reply.run());
    }

    private static Long ttl(List<byte[]> arguments) throws RespException {
        if (arguments.size() == 3) return null;
        if (arguments.size() != 5 || !"EX".equalsIgnoreCase(text(arguments.get(3)))) {
            throw new RespException("ERR syntax error, the only supported option is EX seconds");
        }
        try {
            long seconds = Long.parseLong(text(arguments.get(4)));
            if (seconds > 0) return seconds;
        } catch (NumberFormatException e) {
            throw new RespException("ERR value is not an integer or out of range");
        }
        throw new RespException("ERR invalid expire time in 'set' command");
    }

    private static void arity(List<byte[]> arguments, String name, int min, int max) throws RespException {
        if (arguments.size() < min || arguments.size() > max) {
            throw new RespException("ERR wrong number of arguments for '" + name.toLowerCase(Locale.ROOT) + "' command");
        }
    }

    /** The database stores text, so other bytes are refused rather than silently changed. */
    private static String text(byte[] bytes) throws RespException {
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            throw new RespException("ERR keys and values must be valid UTF-8");
        }
    }

    // --- Replies ---

    private void reply(Runnable writer) {
        replies.add(CompletableFuture.completedFuture(null), ignored -> writer.run());
    }

    private void closeAfterReplies() {
        closing = true;
        reply(() -> {
            flush();
            socket.close();
        });
    }

    private void flush() {
        if (output.length() > 0) {
            socket.write(output);
            output = Buffer.buffer();
        }
    }

    private void line(String text) {
        output.appendString(text).appendString("\r\n");
    }

    private void bulk(byte[] value) {
        line("$" + value.length);
        output.appendBytes(value).appendString("\r\n");
    }

    /** Messages may quote client input, which must not be able to end the line. */
    private void error(String message) {
        line("-" + message.replaceAll("\\p{Cntrl}", " "));
    }

    private void failure(CommandResult result) {
        error((result.code() == CommandResult.Code.TRANSACTION_BUSY ? "TRYAGAIN " : "ERR ") + result.message());
    }

    private void hello() {
        line("*6");
        bulk("server".getBytes(StandardCharsets.UTF_8));
        bulk("kvdb-light".getBytes(StandardCharsets.UTF_8));
        bulk("proto".getBytes(StandardCharsets.UTF_8));
        line(":2");
        bulk("mode".getBytes(StandardCharsets.UTF_8));
        bulk("standalone".getBytes(StandardCharsets.UTF_8));
    }
}
