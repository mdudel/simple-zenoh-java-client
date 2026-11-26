/*
 * Copyright 2026 the java-zenoh-publisher-pure contributors.
 * Licensed under the Apache License, Version 2.0. See LICENSE.
 */
package io.mdudel.zenoh.purejava.wire;

import io.mdudel.zenoh.purejava.wire.messages.Push;
import io.mdudel.zenoh.purejava.wire.messages.Put;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VarIntTest {

    @Test void roundTripsFullUnsigned64BitRange() throws Exception {
        long[] values = {
                0L,
                1L,
                127L,
                128L,
                16_383L,
                16_384L,
                0xFFFF_FFFFL,
                Long.MAX_VALUE,            // 0x7FFF_FFFF_FFFF_FFFF
                Long.MIN_VALUE,            // 0x8000_0000_0000_0000 (bit 63 set)
                0xDEAD_BEEF_CAFE_BABEL,    // negative as signed long
                -2L,                       // 0xFFFF_FFFF_FFFF_FFFE
                -1L                        // 0xFFFF_FFFF_FFFF_FFFF (u64::MAX)
        };
        for (long v : values) {
            byte[] encoded = VarInt.encode(v);
            assertEquals(VarInt.sizeOf(v), encoded.length, "sizeOf mismatch for 0x" + Long.toHexString(v));

            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            int written = VarInt.encode(v, bos);
            assertEquals(encoded.length, written);
            assertArrayEquals(encoded, bos.toByteArray());

            VarInt.Decoded d = VarInt.decode(encoded, 0);
            assertEquals(v, d.value(), "array decode mismatch for 0x" + Long.toHexString(v));
            assertEquals(encoded.length, d.bytesRead());

            long fromStream = VarInt.decode(new ByteArrayInputStream(encoded));
            assertEquals(v, fromStream, "stream decode mismatch for 0x" + Long.toHexString(v));
        }
    }

    @Test void u64MaxEncodesToNine0xFFPlus0x01() {
        byte[] expected = {
                (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF,
                (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, 0x01
        };
        assertArrayEquals(expected, VarInt.encode(-1L));
        assertEquals(-1L, VarInt.decode(expected, 0).value());
    }

    @Test void rejectsTenthByteOverflowingU64() {
        // 10th byte has bit 1 set (0x02), which represents 2^64 (1 bit beyond u64).
        byte[] overflow = {
                (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF,
                (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, 0x02
        };
        assertThrows(IllegalArgumentException.class, () -> VarInt.decode(overflow, 0));
        assertThrows(IllegalArgumentException.class,
                () -> VarInt.decode(new ByteArrayInputStream(overflow)));
    }

    @Test void rejectsElevenByteVarintAndTruncatedStream() {
        byte[] eleven = new byte[11];
        for (int i = 0; i < 10; i++) eleven[i] = (byte) 0x80;
        eleven[10] = 0x01;
        assertThrows(IllegalArgumentException.class, () -> VarInt.decode(eleven, 0));
        assertThrows(IllegalArgumentException.class,
                () -> VarInt.decode(new ByteArrayInputStream(eleven)));

        byte[] truncated = { (byte) 0x80, (byte) 0x80 };
        assertThrows(IllegalArgumentException.class, () -> VarInt.decode(truncated, 0));
        assertThrows(EOFException.class,
                () -> VarInt.decode(new ByteArrayInputStream(truncated)));
    }

    @Test void currentWallClockTimestampRoundTripsThroughPutAndPush() {
        ZenohId zid = ZenohId.random();
        Timestamp now = Timestamp.fromInstant(Instant.parse("2026-11-26T15:30:00.123456Z"), zid);
        assertTrue(now.ntp64() < 0L, "2026 NTP64 timestamp has bit 63 set (negative signed long)");

        Put put = new Put(now, Encoding.EMPTY, java.util.List.of(), new byte[] { 1, 2, 3 });
        Put decodedPut = Put.decode(put.encode());
        assertEquals(now, decodedPut.timestamp());

        Push push = Push.ofPut("demo/ts", Put.ofString("ok"), null, now, 0L);
        Push decodedPush = Push.decode(push.encode());
        Timestamp extracted = PushExts.extractTimestamp(decodedPush.extensions());
        assertNotNull(extracted);
        assertEquals(now, extracted);
    }

    @Test void extensionZ64RoundTripsHighBitSetValue() {
        long unsignedHigh = 0xFEDC_BA98_7654_3210L;
        Extension ext = Extension.z64(0x05, false, unsignedHigh);
        WBuf w = new WBuf();
        Extension.writeAll(java.util.List.of(ext), w);
        Extension back = Extension.readAll(new RBuf(w.toByteArray())).get(0);
        assertEquals(unsignedHigh, back.asZ64());
    }
}
