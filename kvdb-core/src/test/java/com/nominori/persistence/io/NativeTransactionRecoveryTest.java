package com.nominori.persistence.io;

import org.junit.jupiter.api.condition.EnabledIf;

@EnabledIf("com.nominori.persistence.io.NativeTestSupport#available")
class NativeTransactionRecoveryTest extends TransactionRecoveryTest {
    @Override
    DiskStore open(IoConfig config) {
        return new NativeWalKeyValueMap(config);
    }
}
