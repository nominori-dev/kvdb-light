package com.nominori.dbms.command;

import com.nominori.dbms.api.DbmsCommand;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CommandParserTest {
    @Test
    void preservesQuotedSpacesEmptyValuesAndColons() {
        var command = (DbmsCommand.Put) CommandParser.parse("put key str:\"hello world:a\" ttl 10");
        assertEquals("hello world:a", command.value().value());
        assertEquals(10L, command.ttlSeconds());
        assertEquals("", ((DbmsCommand.Put) CommandParser.parse("put key str:\"\"")).value().value());
    }

    @Test
    void rejectsMalformedSyntaxInsteadOfDroppingArguments() {
        for (String command : new String[]{"", "unknown", "get", "get key extra", "begin extra",
                "put key int:1 ttl", "put key int:1 other 10", "put key int:1 ttl nope",
                "put key foo:value", "put key str:\"unclosed"}) {
            assertThrows(IllegalArgumentException.class, () -> CommandParser.parse(command), command);
        }
    }
}
