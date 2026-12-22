package com.nominori.persistence.io;

public final class NativeTestSupport {

    private NativeTestSupport() {
    }

    /** The "rust" Maven profile sets the property, so a broken library fails the build instead of skipping. */
    public static boolean available() {
        if (!NativeStore.isAvailable() && Boolean.getBoolean("kvdb.test.native-required")) {
            throw new IllegalStateException("Native library failed to load", NativeStore.loadFailure());
        }
        return NativeStore.isAvailable();
    }
}
