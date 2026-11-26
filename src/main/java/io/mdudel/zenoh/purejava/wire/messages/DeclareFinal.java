/*
 * Copyright 2026 the java-zenoh-publisher-pure contributors.
 * Licensed under the Apache License, Version 2.0. See LICENSE.
 * Clean-room pure-Java implementation of the Eclipse Zenoh 1.x wire protocol.
 */
package io.mdudel.zenoh.purejava.wire.messages;

import io.mdudel.zenoh.purejava.wire.Extension;
import io.mdudel.zenoh.purejava.wire.RBuf;
import io.mdudel.zenoh.purejava.wire.WBuf;

import java.util.List;

/**
 * The Zenoh {@code DeclareFinal} sub-message: sent by a peer or router
 * inside a {@link Declare} message to signal that the replay of current
 * declarations for a preceding {@link Interest} is complete.
 *
 * <p>Wire layout (from
 * {@code commons/zenoh-protocol/src/network/declare.rs}):</p>
 * <pre>
 *  7 6 5 4 3 2 1 0
 * +-+-+-+-+-+-+-+-+
 * |Z|X|X| D_FINAL |    header byte: id=0x1a (within DeclareBody) | Z
 * +---------------+
 * ~ [final_exts]  ~    if Z==1: extension chain
 * +---------------+
 * </pre>
 *
 * <p>Decoding {@code DeclareFinal} explicitly rather than treating it as an
 * opaque tail ensures that only its own bytes are consumed from the frame
 * cursor, preserving any subsequent network messages batched into the same
 * {@link Frame}.</p>
 *
 * @param extensions optional extension chain preserved on round-trip
 */
public record DeclareFinal(List<Extension> extensions) {

    /** Sub-message id within DeclareBody. */
    public static final int ID = 0x1A;

    /** Z flag: 1 = extension chain follows. */
    public static final int FLAG_Z = 0x80;

    /** Standard empty {@code DeclareFinal} with no extensions. */
    public static final DeclareFinal EMPTY = new DeclareFinal(List.of());

    public DeclareFinal {
        extensions = extensions == null ? List.of() : List.copyOf(extensions);
    }

    /** Convenience factory with no extensions. */
    public static DeclareFinal of() {
        return EMPTY;
    }

    /**
     * Encode this {@code DeclareFinal} into the supplied buffer.
     *
     * @param w target write buffer
     */
    public void encode(WBuf w) {
        boolean z = !extensions.isEmpty();
        int header = ID | (z ? FLAG_Z : 0);
        w.u8(header);
        if (z) {
            Extension.writeAll(extensions, w);
        }
    }

    /**
     * Decode a {@code DeclareFinal} from the supplied buffer, given the
     * header byte already read.
     *
     * @param header sub-message header byte
     * @param r      source read buffer positioned after {@code header}
     * @return decoded {@code DeclareFinal}
     */
    public static DeclareFinal decode(int header, RBuf r) {
        int id = header & 0x1F;
        if (id != ID) {
            throw new IllegalArgumentException(
                    "DeclareFinal.decode: expected id 0x" + Integer.toHexString(ID)
                            + " got 0x" + Integer.toHexString(id));
        }
        boolean hasZ = (header & FLAG_Z) != 0;
        List<Extension> exts = hasZ ? Extension.readAll(r) : List.of();
        return exts.isEmpty() ? EMPTY : new DeclareFinal(exts);
    }

    @Override
    public String toString() {
        return "DeclareFinal{extensions=" + extensions.size() + "}";
    }
}
