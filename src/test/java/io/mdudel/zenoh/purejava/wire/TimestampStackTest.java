/*
 * Copyright 2026 the java-zenoh-publisher-pure contributors.
 * Licensed under the Apache License, Version 2.0. See LICENSE.
 */
package io.mdudel.zenoh.purejava.wire;

import io.mdudel.zenoh.purejava.wire.messages.Push;
import io.mdudel.zenoh.purejava.wire.messages.Put;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TimestampStackTest {

    @Test void roundTripsUhlcAndCustomInterceptions() {
        ZenohId pubZid = ZenohId.random();
        ZenohId rtrZid = ZenohId.random();
        Timestamp tSend = Timestamp.fromInstant(Instant.parse("2026-11-26T15:00:00.001Z"), pubZid);
        Timestamp tRoute = Timestamp.fromInstant(Instant.parse("2026-11-26T15:00:00.004Z"), rtrZid);
        byte[] customBytes = new byte[] { 0x42, 0x10, 0x20, 0x30 };

        TimestampStack stack = new TimestampStack(
                TimestampStack.POINT_SEND | TimestampStack.POINT_ROUTE | TimestampStack.POINT_RECEIVE,
                List.of(
                        TimestampStack.Interception.ofUhlc(TimestampStack.POINT_SEND, tSend),
                        TimestampStack.Interception.ofUhlc(TimestampStack.POINT_ROUTE, tRoute),
                        TimestampStack.Interception.ofCustom(TimestampStack.POINT_RECEIVE, customBytes)));

        assertTrue(stack.isSendEnabled());
        assertTrue(stack.isRouteEnabled());
        assertTrue(stack.isReceiveEnabled());

        byte[] encoded = stack.encode();
        TimestampStack back = TimestampStack.decode(encoded);
        assertEquals(stack, back);
        assertArrayEquals(encoded, back.encode());

        assertEquals(3, back.records().size());
        assertTrue(back.records().get(0).isSend());
        assertFalse(back.records().get(0).isCustomTimestamp());
        assertEquals(tSend, back.records().get(0).asUhlcTimestamp());

        assertTrue(back.records().get(1).isRoute());
        assertEquals(tRoute, back.records().get(1).asUhlcTimestamp());

        assertTrue(back.records().get(2).isReceive());
        assertTrue(back.records().get(2).isCustomTimestamp());
        assertNull(back.records().get(2).asUhlcTimestamp());
        assertArrayEquals(customBytes, back.records().get(2).timestampBytes());
    }

    @Test void rejectsZeroConfFlagsAndOversizedStack() {
        assertThrows(IllegalArgumentException.class,
                () -> new TimestampStack(0, List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> TimestampStack.decode(new byte[] { 0x00, 0x00 }));

        WBuf oversized = new WBuf();
        oversized.u8(TimestampStack.POINT_SEND);
        oversized.varInt(TimestampStack.MAX_STACK_SIZE + 1);
        assertThrows(IllegalArgumentException.class,
                () -> TimestampStack.decode(oversized.toByteArray()));
    }

    @Test void pushCarriesTimestampStackAsExtension0x07() {
        ZenohId zid = ZenohId.random();
        Timestamp tSend = Timestamp.fromInstant(Instant.parse("2026-11-26T15:00:01Z"), zid);
        TimestampStack stack = new TimestampStack(
                TimestampStack.POINT_SEND | TimestampStack.POINT_ROUTE,
                List.of(TimestampStack.Interception.ofUhlc(TimestampStack.POINT_SEND, tSend)));

        Push push = Push.ofPut(
                "demo/latency",
                Put.ofString("ping"),
                Qos.of(Priority.REAL_TIME),
                tSend,
                99L,
                stack);

        Push decoded = Push.decode(push.encode());
        assertEquals(4, decoded.extensions().size());
        assertEquals(PushExts.EXT_ID_QOS,       decoded.extensions().get(0).id());
        assertEquals(PushExts.EXT_ID_TIMESTAMP, decoded.extensions().get(1).id());
        assertEquals(PushExts.EXT_ID_NODE_ID,   decoded.extensions().get(2).id());
        assertEquals(PushExts.EXT_ID_TS_STACK,  decoded.extensions().get(3).id());
        assertFalse(decoded.extensions().get(3).mandatory());

        TimestampStack extracted = PushExts.extractTimestampStack(decoded.extensions());
        assertNotNull(extracted);
        assertEquals(stack, extracted);
    }
}
