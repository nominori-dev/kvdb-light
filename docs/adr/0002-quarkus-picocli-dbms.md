# 2. Quarkus with picocli for the DBMS

Status: Accepted

## Context

The DBMS needs a long-running console interface now and a REST API later, while staying lightweight.

## Decision

Use Quarkus (3.33 LTS) with the `picocli` extension. The TUI is an interactive REPL; REST is deferred.

## Consequences

One runtime for TUI and future REST; shared CDI wiring; Quarkus fork doesn't pass stdin, so the TUI runs as `java -jar`, not `quarkus:run`.
