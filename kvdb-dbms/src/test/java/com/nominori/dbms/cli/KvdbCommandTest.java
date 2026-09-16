package com.nominori.dbms.cli;

import io.quarkus.test.junit.main.Launch;
import io.quarkus.test.junit.main.LaunchResult;
import io.quarkus.test.junit.main.QuarkusMainLauncher;
import io.quarkus.test.junit.main.QuarkusMainTest;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@QuarkusMainTest
class KvdbCommandTest {

    @Test
    @Launch({"put", "user_1", "str:alice"})
    void putSucceeds(LaunchResult result) {
        assertEquals(0, result.exitCode());
        assertTrue(result.getOutput().contains("OK"));
    }

    @Test
    @Launch({"get", "missing_key"})
    void getMissingKeyReportsNotFound(LaunchResult result) {
        assertEquals(0, result.exitCode());
        assertTrue(result.getErrorOutput().contains("Not found: missing_key"));
    }

    @Test
    @Launch({"update", "missing_key", "str:alice"})
    void updateMissingKeyReportsNotFound(LaunchResult result) {
        assertEquals(0, result.exitCode());
        assertTrue(result.getErrorOutput().contains("Not found: missing_key"));
    }

    @Test
    @Launch({"delete", "missing_key"})
    void deleteMissingKeyReportsNotFound(LaunchResult result) {
        assertEquals(0, result.exitCode());
        assertTrue(result.getErrorOutput().contains("Not found: missing_key"));
    }

    @Test
    void invalidValueTypeIsRejected(QuarkusMainLauncher launcher) {
        LaunchResult result = launcher.launch("put", "user_1", "foo:bar");

        assertEquals(2, result.exitCode());
        assertTrue(result.getErrorOutput().contains("unknown type 'foo'"));
    }

    @Test
    @Launch({"put", "user_1", "str:alice", "ttl", "9223372036854775807"})
    void ttlOverflowIsRejectedWithoutStacktrace(LaunchResult result) {
        assertEquals(0, result.exitCode());
        assertTrue(result.getErrorOutput().contains("Invalid TTL seconds"));
    }

    @Test
    @Launch({"help"})
    void helpPrintsUsage(LaunchResult result) {
        assertEquals(0, result.exitCode());
        assertTrue(result.getOutput().contains("Usage"));
        assertTrue(result.getOutput().contains("put"));
    }
}
