package com.nominori.dbms.resp;

import com.nominori.dbms.KvdbConfig;
import com.nominori.dbms.api.CommandPort;
import com.nominori.dbms.api.CommandSession;
import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.runtime.StartupEvent;
import io.vertx.core.Vertx;
import io.vertx.core.net.NetServer;
import io.vertx.core.net.NetServerOptions;
import io.vertx.core.net.NetSocket;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

/** Optional listener for Redis clients, enabled by {@code kvdb.resp-port}. */
@ApplicationScoped
public class RespServer {
    private static final Logger LOG = Logger.getLogger(RespServer.class);

    @Inject
    Vertx vertx;

    @Inject
    CommandPort port;

    @Inject
    KvdbConfig config;

    @ConfigProperty(name = "quarkus.http.host")
    String host;

    private NetServer server;

    void start(@Observes StartupEvent event) {
        if (config.respPort().isEmpty()) return;
        server = vertx.createNetServer(new NetServerOptions().setTcpNoDelay(true)).connectHandler(this::connect);
        server.listen(config.respPort().getAsInt(), host).toCompletionStage().toCompletableFuture().join();
        LOG.infof("Listening for Redis clients on %s:%d", host, server.actualPort());
    }

    private void connect(NetSocket socket) {
        CommandSession session;
        try {
            session = port.openSession();
        } catch (IllegalStateException e) {
            socket.close();
            return;
        }
        new RespConnection(vertx.getOrCreateContext(), socket, session);
    }

    void stop(@Observes ShutdownEvent event) {
        if (server != null) server.close();
    }

    /** The bound port, which differs from the configured one if that is 0. */
    int actualPort() {
        return server.actualPort();
    }
}
