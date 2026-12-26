package com.nominori.dbms.cli;

import com.nominori.engine.DatabaseEngine;
import com.nominori.dbms.command.DatabaseCommandService;
import com.nominori.model.Key;
import com.nominori.persistence.HashMapKeyValueMap;
import com.nominori.persistence.StorageAdapter;
import com.nominori.serialization.BinarySerializationEngine;
import org.junit.jupiter.api.Test;
import picocli.CommandLine;
import static org.junit.jupiter.api.Assertions.assertEquals;

class TransactionCommandTest {
    @Test
    void commandsShareTransactionAcrossInteractiveInvocations() {
        var database = new DatabaseEngine(new StorageAdapter(new HashMapKeyValueMap<>(), new BinarySerializationEngine()));
        try (var service = new DatabaseCommandService(database); var adapter = new CliAdapter(service)) {
            CommandLine.IFactory factory = new CommandLine.IFactory() {
                @Override
                public <K> K create(Class<K> cls) throws Exception {
                    K command = CommandLine.defaultFactory().create(cls);
                    if (command instanceof BaseCommand base) base.adapter = adapter;
                    return command;
                }
            };
            var console = new CommandLine(new KvdbCommand(), factory);
            assertEquals(0, console.execute("begin"));
            assertEquals(0, console.execute("put", "key", "str:first"));
            assertEquals(0, console.execute("commit"));
            assertEquals("first", database.get(new Key("key", null)).value());
            assertEquals(0, console.execute("begin"));
            assertEquals(0, console.execute("update", "key", "str:second"));
            assertEquals(0, console.execute("rollback"));
            assertEquals("first", database.get(new Key("key", null)).value());

        }
    }
}
