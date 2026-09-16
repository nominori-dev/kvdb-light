package com.nominori.dbms.cli;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

class KvdbCommandTokenizerTest {

    @Test
    void splitsOnWhitespace() {
        assertArrayEquals(new String[]{"put", "k", "str:v"}, KvdbCommand.tokenize("put k str:v"));
    }

    @Test
    void ignoresQuotesForSingleWord() {
        assertArrayEquals(new String[]{"put", "k", "str:hello"}, KvdbCommand.tokenize("put k str:\"hello\""));
    }

    @Test
    void preservesSpacesInsideQuotes() {
        assertArrayEquals(new String[]{"put", "k", "str:hello world"}, KvdbCommand.tokenize("put k str:\"hello world\""));
    }

    @Test
    void preservesEmptyQuotedToken() {
        assertArrayEquals(new String[]{"put", "", "str:x"}, KvdbCommand.tokenize("put \"\" str:x"));
    }

    @Test
    void preservesEmptyQuotedStringValue() {
        assertArrayEquals(new String[]{"put", "k", "str:"}, KvdbCommand.tokenize("put k str:\"\""));
    }

    @Test
    void trimsLeadingWhitespace() {
        assertArrayEquals(new String[]{"get", "k"}, KvdbCommand.tokenize("   get k   "));
    }
}
