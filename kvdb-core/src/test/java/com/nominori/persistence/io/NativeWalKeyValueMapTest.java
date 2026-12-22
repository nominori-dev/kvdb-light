package com.nominori.persistence.io;

import org.junit.jupiter.api.condition.EnabledIf;

@EnabledIf("com.nominori.persistence.io.NativeTestSupport#available")
class NativeWalKeyValueMapTest extends WalKeyValueMapTest {
    @Override
    DiskStore open(IoConfig config) {
        return new NativeWalKeyValueMap(config);
    }
}
