package com.nominori.dbms.resp;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Incremental parser for commands sent as RESP arrays of bulk strings.
 *
 * <p>Redis also accepts plain text lines. They are refused here so that a web page cannot reach the
 * database by sending an HTTP request to this port.
 */
final class RespParser {
    static final int MAX_COMMAND_SIZE = 16 * 1024 * 1024;
    private static final int MAX_ARGUMENTS = 1024 * 1024;
    private static final int MAX_DIGITS = 10;

    static final class ProtocolException extends Exception {
        ProtocolException(String message) {
            super(message, null, false, false);
        }
    }

    private byte[] data = new byte[0];
    private int start;
    private int end;
    // Progress within the current command, so that a large one is not parsed again for each chunk.
    private int position;
    private int missing = -1;
    private List<byte[]> arguments;

    void add(byte[] chunk) {
        if (start == end) {
            position -= start;
            data = chunk;
            start = 0;
            end = chunk.length;
            return;
        }
        if (data.length - end < chunk.length) {
            int used = end - start;
            byte[] target = used + chunk.length <= data.length / 2 ? data
                    : new byte[Math.max(used + chunk.length, used * 2)];
            System.arraycopy(data, start, target, 0, used);
            data = target;
            position -= start;
            start = 0;
            end = used;
        }
        System.arraycopy(chunk, 0, data, end, chunk.length);
        end += chunk.length;
    }

    /** Returns the next complete command, or null if more data is needed. */
    List<byte[]> next() throws ProtocolException {
        while (true) {
            if (missing < 0) {
                int count = number('*', "multibulk", MAX_ARGUMENTS);
                if (count < 0) return null;
                missing = count;
                arguments = new ArrayList<>(Math.min(count, 16));
            }
            while (missing > 0) {
                int header = position;
                int length = number('$', "bulk", MAX_COMMAND_SIZE);
                if (length < 0) return null;
                if (position - start + (long) length + 2 > MAX_COMMAND_SIZE) {
                    throw new ProtocolException("command is too large");
                }
                if (end - position < length + 2) {
                    position = header;
                    return null;
                }
                if (data[position + length] != '\r' || data[position + length + 1] != '\n') {
                    throw new ProtocolException("expected CRLF after bulk string");
                }
                arguments.add(Arrays.copyOfRange(data, position, position + length));
                position += length + 2;
                missing--;
            }
            missing = -1;
            start = position;
            if (!arguments.isEmpty()) {
                return arguments;
            }
        }
    }

    /** Reads a line such as {@code $12\r\n}; -1 if it is incomplete. */
    private int number(char prefix, String name, int limit) throws ProtocolException {
        if (position == end) return -1;
        if (data[position] != prefix) {
            throw new ProtocolException("expected '" + prefix + "'");
        }
        int value = 0;
        for (int i = position + 1; i < end; i++) {
            byte c = data[i];
            if (c == '\r' && i > position + 1) {
                if (i + 1 == end) return -1;
                if (data[i + 1] != '\n') break;
                position = i + 2;
                return value;
            }
            if (c < '0' || c > '9') break;
            value = value * 10 + c - '0';
            if (value > limit || i - position > MAX_DIGITS) break;
            if (i + 1 == end) return -1;
        }
        if (position + 1 == end) return -1;
        throw new ProtocolException("invalid " + name + " length");
    }
}
