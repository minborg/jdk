/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * This code is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License version 2 only, as
 * published by the Free Software Foundation.  Oracle designates this
 * particular file as subject to the "Classpath" exception as provided
 * by Oracle in the LICENSE file that accompanied this code.
 *
 * This code is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE.  See the GNU General Public License
 * version 2 for more details (a copy is included in the LICENSE file that
 * accompanied this code).
 *
 * You should have received a copy of the GNU General Public License version
 * 2 along with this work; if not, write to the Free Software Foundation,
 * Inc., 51 Franklin St, Fifth Floor, Boston, MA 02110-1301 USA.
 *
 * Please contact Oracle, 500 Oracle Parkway, Redwood Shores, CA 94065 USA
 * or visit www.oracle.com if you need additional information or have any
 * questions.
 */

package java.lang.invoke;

import java.lang.foreign.BitAccess;
import java.lang.foreign.MemorySegment;

import jdk.internal.foreign.AbstractMemorySegmentImpl;
import jdk.internal.foreign.BitAccessImpl;
import jdk.internal.foreign.BitAccessImpl.IntField;
import jdk.internal.foreign.BitAccessImpl.LongField;

import static java.lang.invoke.VarHandle.AccessMode.*;

/** A logical view of a memory word. Each VarForm defines exactly its supported modes. */
final class BitAccessVarHandle extends VarHandle {
    private final BitAccess access;
    private final VarHandle word;
    private final long storageMask;
    private final boolean partialField;

    private BitAccessVarHandle(VarForm form, boolean exact, BitAccess access, VarHandle word,
                               long storageMask, boolean partialField) {
        super(form, exact);
        this.access = access;
        this.word = word;
        this.storageMask = storageMask;
        this.partialField = partialField;
    }

    static VarHandle of(BitAccess access) {
        VarHandle storage = access.layout().varHandle();
        int bits = Math.toIntExact(access.layout().byteSize() * Byte.SIZE);
        boolean isField = access instanceof IntField || access instanceof LongField;
        boolean partial = switch (access) {
            case IntField f -> f.field().width() < bits;
            case LongField f -> f.field().width() < bits;
            default -> false;
        };
        boolean exchange = storage.isAccessModeSupported(COMPARE_AND_EXCHANGE);
        VarForm form;
        if (!storage.isAccessModeSupported(GET_VOLATILE)) {
            form = Plain.FORM;
        } else if (isField && bits >= Integer.SIZE && exchange) {
            form = AtomicField.FORM;
        } else if (partial && !exchange) {
            form = OrderedReads.FORM;
        } else {
            form = OrderedWrites.FORM;
        }
        var handle = new BitAccessVarHandle(form, false, access, castCarrier(storage, long.class),
                -1L >>> (Long.SIZE - bits), partial);
        return access instanceof BitAccess.OfInt ? castCarrier(handle, int.class) : handle;
    }

    // Use one set of access-mode implementations for both logical types and all storage widths.
    private static VarHandle castCarrier(VarHandle target, Class<?> type) {
        Class<?> carrier = target.varType();
        if (carrier == type) {
            return target;
        }
        var toTarget = MethodHandles.explicitCastArguments(MethodHandles.identity(carrier),
                MethodType.methodType(carrier, type));
        var fromTarget = MethodHandles.explicitCastArguments(MethodHandles.identity(type),
                MethodType.methodType(type, carrier));
        return MethodHandles.filterValue(target, toTarget, fromTarget);
    }

    @Override
    MethodType accessModeTypeUncached(AccessType at) {
        return at.accessModeType(MemorySegment.class, long.class, long.class);
    }

    @Override
    public VarHandle withInvokeExactBehavior() {
        return exact ? this : new BitAccessVarHandle(vform, true, access, word, storageMask, partialField);
    }

    @Override
    public VarHandle withInvokeBehavior() {
        return exact ? new BitAccessVarHandle(vform, false, access, word, storageMask, partialField) : this;
    }

    private long decode(long raw) {
        return BitAccessImpl.decode(access, raw & storageMask);
    }

    private void write(MemorySegment segment, long offset, long value, AccessMode mode) {
        if (partialField && mode != SET) {
            // A release exchange also satisfies an opaque store.
            AccessMode exchange = mode == SET_VOLATILE ? COMPARE_AND_EXCHANGE : COMPARE_AND_EXCHANGE_RELEASE;
            update(segment, offset, false, 0, value, exchange);
            return;
        }
        long original = partialField ? (long) word.get(segment, offset) : 0;
        long replacement = BitAccessImpl.encode(access, original, value);
        switch (mode) {
            case SET -> word.set(segment, offset, replacement);
            case SET_OPAQUE -> word.setOpaque(segment, offset, replacement);
            case SET_RELEASE -> word.setRelease(segment, offset, replacement);
            case SET_VOLATILE -> word.setVolatile(segment, offset, replacement);
            default -> throw new AssertionError(mode);
        }
    }

    private long update(MemorySegment segment, long offset, boolean conditional, long expected, long value,
                        AccessMode exchange) {
        // Even a comparison that fails before the exchange is a write access.
        ((AbstractMemorySegmentImpl) segment).checkReadOnly(false);
        long original = switch (exchange) {
            case COMPARE_AND_EXCHANGE -> (long) word.getVolatile(segment, offset);
            case COMPARE_AND_EXCHANGE_ACQUIRE -> (long) word.getAcquire(segment, offset);
            case COMPARE_AND_EXCHANGE_RELEASE -> (long) word.getOpaque(segment, offset);
            default -> throw new AssertionError(exchange);
        };
        for (;;) {
            long seen = decode(original);
            if (conditional && seen != expected) {
                return seen;
            }
            long replacement = BitAccessImpl.encode(access, original, value);
            long witness = switch (exchange) {
                case COMPARE_AND_EXCHANGE -> (long) word.compareAndExchange(segment, offset, original, replacement);
                case COMPARE_AND_EXCHANGE_ACQUIRE ->
                        (long) word.compareAndExchangeAcquire(segment, offset, original, replacement);
                case COMPARE_AND_EXCHANGE_RELEASE ->
                        (long) word.compareAndExchangeRelease(segment, offset, original, replacement);
                default -> throw new AssertionError(exchange);
            };
            if (witness == original) {
                return seen;
            }
            // Include any intervening update to a neighbouring field in the next attempt.
            original = witness;
        }
    }

    private static class Plain {
        static final VarForm FORM = new VarForm(Plain.class, MemorySegment.class, long.class, long.class);

        static long get(VarHandle vh, Object segment, long offset) {
            var h = (BitAccessVarHandle) vh;
            return h.decode((long) h.word.get((MemorySegment) segment, offset));
        }

        static void set(VarHandle vh, Object segment, long offset, long value) {
            ((BitAccessVarHandle) vh).write((MemorySegment) segment, offset, value, SET);
        }
    }

    private static class OrderedReads extends Plain {
        static final VarForm FORM = new VarForm(OrderedReads.class, Plain.FORM);

        static long getOpaque(VarHandle vh, Object segment, long offset) {
            var h = (BitAccessVarHandle) vh;
            return h.decode((long) h.word.getOpaque((MemorySegment) segment, offset));
        }

        static long getAcquire(VarHandle vh, Object segment, long offset) {
            var h = (BitAccessVarHandle) vh;
            return h.decode((long) h.word.getAcquire((MemorySegment) segment, offset));
        }

        static long getVolatile(VarHandle vh, Object segment, long offset) {
            var h = (BitAccessVarHandle) vh;
            return h.decode((long) h.word.getVolatile((MemorySegment) segment, offset));
        }
    }

    private static class OrderedWrites extends OrderedReads {
        static final VarForm FORM = new VarForm(OrderedWrites.class, Plain.FORM);

        static void setOpaque(VarHandle vh, Object segment, long offset, long value) {
            ((BitAccessVarHandle) vh).write((MemorySegment) segment, offset, value, SET_OPAQUE);
        }

        static void setRelease(VarHandle vh, Object segment, long offset, long value) {
            ((BitAccessVarHandle) vh).write((MemorySegment) segment, offset, value, SET_RELEASE);
        }

        static void setVolatile(VarHandle vh, Object segment, long offset, long value) {
            ((BitAccessVarHandle) vh).write((MemorySegment) segment, offset, value, SET_VOLATILE);
        }
    }

    private static final class AtomicField extends OrderedWrites {
        static final VarForm FORM = new VarForm(AtomicField.class, Plain.FORM);

        static long compareAndExchange(VarHandle vh, Object segment, long offset, long expected, long value) {
            return ((BitAccessVarHandle) vh).update((MemorySegment) segment, offset, true, expected, value,
                    COMPARE_AND_EXCHANGE);
        }

        static long compareAndExchangeAcquire(VarHandle vh, Object segment, long offset, long expected, long value) {
            return ((BitAccessVarHandle) vh).update((MemorySegment) segment, offset, true, expected, value,
                    COMPARE_AND_EXCHANGE_ACQUIRE);
        }

        static long compareAndExchangeRelease(VarHandle vh, Object segment, long offset, long expected, long value) {
            return ((BitAccessVarHandle) vh).update((MemorySegment) segment, offset, true, expected, value,
                    COMPARE_AND_EXCHANGE_RELEASE);
        }

        static boolean compareAndSet(VarHandle vh, Object segment, long offset, long expected, long value) {
            return compareAndExchange(vh, segment, offset, expected, value) == expected;
        }

        static boolean weakCompareAndSetPlain(VarHandle vh, Object segment, long offset, long expected, long value) {
            return compareAndExchange(vh, segment, offset, expected, value) == expected;
        }

        static boolean weakCompareAndSet(VarHandle vh, Object segment, long offset, long expected, long value) {
            return compareAndExchange(vh, segment, offset, expected, value) == expected;
        }

        static boolean weakCompareAndSetAcquire(VarHandle vh, Object segment, long offset, long expected, long value) {
            return compareAndExchangeAcquire(vh, segment, offset, expected, value) == expected;
        }

        static boolean weakCompareAndSetRelease(VarHandle vh, Object segment, long offset, long expected, long value) {
            return compareAndExchangeRelease(vh, segment, offset, expected, value) == expected;
        }
    }
}
