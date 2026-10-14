package com.nominori.dbms.api;

/** Inbound application port shared by console, WebSocket, and future adapters. */
public interface CommandPort {
    CommandSession openSession();
}
