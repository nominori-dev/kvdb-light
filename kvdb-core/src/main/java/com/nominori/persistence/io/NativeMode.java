package com.nominori.persistence.io;

/** Whether disk storage uses the Rust engine or the Java one. */
public enum NativeMode {
    /** Native if its library is bundled for this platform, otherwise Java. */
    AUTO,
    OFF,
    /** Fail to open instead of falling back to Java. */
    REQUIRED
}
