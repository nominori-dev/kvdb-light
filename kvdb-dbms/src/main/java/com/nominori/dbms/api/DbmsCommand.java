package com.nominori.dbms.api;

import com.nominori.dbms.value.TypedValue;

/** Transport-independent commands accepted by the DBMS application port. */
public sealed interface DbmsCommand {
    record Put(String key, TypedValue value, Long ttlSeconds) implements DbmsCommand { }
    record Get(String key) implements DbmsCommand { }
    record Delete(String key) implements DbmsCommand { }
    record Update(String key, TypedValue value) implements DbmsCommand { }
    record Begin() implements DbmsCommand { }
    record Commit() implements DbmsCommand { }
    record Rollback() implements DbmsCommand { }
    record Help() implements DbmsCommand { }
}
