/*
 * Copyright 2026 the java-zenoh-publisher-pure contributors.
 * Licensed under the Apache License, Version 2.0. See LICENSE.
 * Clean-room pure-Java implementation of the Eclipse Zenoh 1.x wire protocol.
 */
package io.mdudel.zenoh.purejava.wire;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * Hop-by-hop latency instrumentation timestamp stack introduced in Zenoh 1.10
 * ({@code commons/zenoh-protocol/src/network/timestamp_stack.rs}).
 *
 * <p>Carried on {@code PUSH}, {@code REQUEST}, and {@code RESPONSE} messages
 * as non-mandatory ZBuf extension {@code 0x07} ({@code TsStack}).</p>
 *
 * <p>Wire layout inside the extension's ZBuf body:</p>
 * <pre>
 *  7 6 5 4 3 2 1 0
 * +-+-+-+-+-+-+-+-+
 * |X|X|X|X|X|E|R|S|    conf_flags (non-zero bitmask: Send=0x01, Route=0x02, Receive=0x04)
 * +---------------+
 * ~  count: zint  ~    number of Interception records (0..255)
 * +---------------+
 * ~ [Interception]~    each: u8 flags (U=0x80 | point) + len-prefixed timestamp bytes
 * +---------------+
 * </pre>
 *
 * @param confFlags bitmask of activated interception points (must be in {@code 1..255})
 * @param records   ordered interception records collected along the message path
 */
public record TimestampStack(int confFlags, List<Interception> records) {

    /** Maximum number of interception records permitted by the Zenoh 1.10 codec. */
    public static final int MAX_STACK_SIZE = 255;

    /** Interception point bit: message leaving the publishing/replying node. */
    public static final int POINT_SEND = 0x01;

    /** Interception point bit: intermediate router or peer forwarding the message. */
    public static final int POINT_ROUTE = 0x02;

    /** Interception point bit: message delivered to the subscribing/querying node. */
    public static final int POINT_RECEIVE = 0x04;

    /** Mask covering the three defined interception point bits. */
    public static final int POINT_MASK = POINT_SEND | POINT_ROUTE | POINT_RECEIVE;

    /**
     * Bit 7 on {@link Interception#flags()}: set when the timestamp bytes come
     * from a user-defined callback rather than a standard Zenoh UHLC {@link Timestamp}.
     */
    public static final int FLAG_CUSTOM_TS = 0x80;

    public TimestampStack {
        if (confFlags <= 0 || confFlags > 0xFF) {
            throw new IllegalArgumentException(
                    "confFlags must be a non-zero u8 (1..255): " + confFlags);
        }
        Objects.requireNonNull(records, "records");
        if (records.size() > MAX_STACK_SIZE) {
            throw new IllegalArgumentException(
                    "records size exceeds MAX_STACK_SIZE (" + MAX_STACK_SIZE + "): " + records.size());
        }
        records = List.copyOf(records);
    }

    /** True if the send interception point is enabled in {@link #confFlags()}. */
    public boolean isSendEnabled() {
        return (confFlags & POINT_SEND) != 0;
    }

    /** True if the route interception point is enabled in {@link #confFlags()}. */
    public boolean isRouteEnabled() {
        return (confFlags & POINT_ROUTE) != 0;
    }

    /** True if the receive interception point is enabled in {@link #confFlags()}. */
    public boolean isReceiveEnabled() {
        return (confFlags & POINT_RECEIVE) != 0;
    }

    /**
     * Encode this {@code TimestampStack} into the supplied buffer.
     *
     * @param w target write buffer
     */
    public void encode(WBuf w) {
        w.u8(confFlags);
        w.varInt(records.size());
        for (Interception rec : records) {
            rec.encode(w);
        }
    }

    /**
     * Encode this {@code TimestampStack} to a standalone byte array (suitable
     * for wrapping in an {@link Extension#zbuf(int, boolean, byte[])}).
     *
     * @return encoded ZBuf payload bytes
     */
    public byte[] encode() {
        WBuf w = new WBuf(4 + records.size() * 20);
        encode(w);
        return w.toByteArray();
    }

    /**
     * Decode a {@code TimestampStack} from the supplied buffer.
     *
     * @param r source read buffer
     * @return decoded {@code TimestampStack}
     */
    public static TimestampStack decode(RBuf r) {
        int confFlags = r.u8();
        if (confFlags == 0) {
            throw new IllegalArgumentException("TimestampStack.decode: confFlags must be non-zero");
        }
        long count = r.varInt();
        if (count < 0 || count > MAX_STACK_SIZE) {
            throw new IllegalArgumentException(
                    "TimestampStack.decode: count out of range (0.." + MAX_STACK_SIZE + "): " + count);
        }
        List<Interception> list = new ArrayList<>((int) count);
        for (int i = 0; i < count; i++) {
            list.add(Interception.decode(r));
        }
        return new TimestampStack(confFlags, list);
    }

    /**
     * Decode a {@code TimestampStack} from raw ZBuf payload bytes.
     *
     * @param data raw extension body bytes
     * @return decoded {@code TimestampStack}
     */
    public static TimestampStack decode(byte[] data) {
        return decode(new RBuf(data));
    }

    /**
     * A single hop timestamp record inside a {@link TimestampStack}.
     *
     * @param flags          u8 bitfield combining an interception point ({@link #POINT_SEND},
     *                       {@link #POINT_ROUTE}, {@link #POINT_RECEIVE}) and optional
     *                       {@link #FLAG_CUSTOM_TS}
     * @param timestampBytes raw timestamp bytes (serialized {@link Timestamp} unless
     *                       {@link #isCustomTimestamp()} is true)
     */
    public record Interception(int flags, byte[] timestampBytes) {

        public Interception {
            if (flags < 0 || flags > 0xFF) {
                throw new IllegalArgumentException("flags must fit in u8: " + flags);
            }
            Objects.requireNonNull(timestampBytes, "timestampBytes");
            timestampBytes = timestampBytes.clone();
        }

        /** Build a standard UHLC {@link Timestamp} interception record. */
        public static Interception ofUhlc(int pointBit, Timestamp timestamp) {
            Objects.requireNonNull(timestamp, "timestamp");
            if ((pointBit & ~0x7F) != 0 || pointBit == 0) {
                throw new IllegalArgumentException("invalid interception point bit: " + pointBit);
            }
            WBuf w = new WBuf(24);
            timestamp.encode(w);
            return new Interception(pointBit, w.toByteArray());
        }

        /** Build a custom user-defined timestamp interception record. */
        public static Interception ofCustom(int pointBit, byte[] customBytes) {
            Objects.requireNonNull(customBytes, "customBytes");
            if ((pointBit & ~0x7F) != 0 || pointBit == 0) {
                throw new IllegalArgumentException("invalid interception point bit: " + pointBit);
            }
            return new Interception(pointBit | FLAG_CUSTOM_TS, customBytes);
        }

        /** Interception point bits (low 7 bits of {@link #flags()}). */
        public int pointBits() {
            return flags & 0x7F;
        }

        /** True if recorded at the {@link #POINT_SEND} point. */
        public boolean isSend() {
            return pointBits() == POINT_SEND;
        }

        /** True if recorded at the {@link #POINT_ROUTE} point. */
        public boolean isRoute() {
            return pointBits() == POINT_ROUTE;
        }

        /** True if recorded at the {@link #POINT_RECEIVE} point. */
        public boolean isReceive() {
            return pointBits() == POINT_RECEIVE;
        }

        /** True if {@link #timestampBytes()} uses a user-defined format rather than UHLC. */
        public boolean isCustomTimestamp() {
            return (flags & FLAG_CUSTOM_TS) != 0;
        }

        /**
         * Decode {@link #timestampBytes()} as a standard Zenoh UHLC {@link Timestamp},
         * or return {@code null} if {@link #isCustomTimestamp()} is true.
         *
         * @return decoded UHLC {@link Timestamp}, or {@code null} for custom timestamps
         */
        public Timestamp asUhlcTimestamp() {
            if (isCustomTimestamp()) {
                return null;
            }
            return Timestamp.decode(new RBuf(timestampBytes));
        }

        @Override
        public byte[] timestampBytes() {
            return timestampBytes.clone();
        }

        void encode(WBuf w) {
            w.u8(flags);
            w.lenBytes(timestampBytes);
        }

        static Interception decode(RBuf r) {
            int flags = r.u8();
            byte[] ts = r.lenBytes();
            return new Interception(flags, ts);
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Interception other)) return false;
            return flags == other.flags && Arrays.equals(timestampBytes, other.timestampBytes);
        }

        @Override
        public int hashCode() {
            return 31 * Integer.hashCode(flags) + Arrays.hashCode(timestampBytes);
        }

        @Override
        public String toString() {
            return "Interception{flags=0x" + Integer.toHexString(flags)
                    + ", bytes=" + timestampBytes.length + "B}";
        }
    }
}
