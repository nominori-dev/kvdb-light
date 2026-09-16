package com.nominori.persistence.io;

import java.util.zip.CRC32;

public final class Checksum {

    private Checksum() {
    }

    public static int of(byte[] data) {
        return of(data, 0, data.length);
    }

    public static int of(byte[] data, int offset, int length) {
        CRC32 crc = new CRC32();
        crc.update(data, offset, length);
        return (int) crc.getValue();
    }

    public static CRC32 newStream() {
        return new CRC32();
    }

    public static void updateInt(CRC32 crc, int value) {
        crc.update((value >>> 24) & 0xFF);
        crc.update((value >>> 16) & 0xFF);
        crc.update((value >>> 8) & 0xFF);
        crc.update(value & 0xFF);
    }
}
