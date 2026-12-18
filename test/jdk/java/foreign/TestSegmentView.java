/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * This code is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License version 2 only, as
 * published by the Free Software Foundation.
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

/*
 * @test
 * @summary Test interface views of memory segments
 * @run junit TestSegmentView
 */

import java.lang.classfile.ClassFile;
import java.lang.classfile.attribute.SignatureAttribute;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.lang.foreign.Arena;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemoryLayout.PathElement;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SegmentView;
import java.lang.foreign.ValueLayout;
import java.lang.reflect.MalformedParameterizedTypeException;
import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import static java.lang.foreign.MemoryLayout.PathElement.groupElement;
import static java.lang.foreign.MemoryLayout.PathElement.sequenceElement;
import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.invoke.VarHandle.AccessMode.*;
import static org.junit.jupiter.api.Assertions.*;

class TestSegmentView {
    @Test
    void releasePublishesPlainPayload() throws Exception {
        interface Message {
            int payload();
            void payload(int value);
            int ready();
            void ready(int value);
        }
        var layout = MemoryLayout.structLayout(JAVA_INT.withName("payload"), JAVA_INT.withName("ready"));
        var messages = SegmentView.builder(Message.class, layout)
                .withSetterMode("ready", SET_RELEASE)
                .withImplicitMappings()
                .withGetterMode("ready", GET_ACQUIRE)
                .build();
        try (var arena = Arena.ofShared()) {
            var message = messages.bind(arena.allocate(layout));
            var consumer = new FutureTask<>(() -> {
                while (message.ready() == 0) {
                    if (Thread.interrupted()) {
                        throw new InterruptedException();
                    }
                    Thread.onSpinWait();
                }
                return message.payload();
            });
            var thread = Thread.startVirtualThread(consumer);
            try {
                message.payload(42);
                message.ready(1);
                assertEquals(42, consumer.get(10, TimeUnit.SECONDS));
            } finally {
                consumer.cancel(true);
                thread.join();
            }
        }
    }

    @Test
    void modesAreIndependentOfPathsAndBuilderReuse() {
        var layout = MemoryLayout.structLayout(JAVA_INT.withName("value"), JAVA_INT.withName("other"));
        var builder = SegmentView.builder(Value.class, layout);
        assertSame(builder, builder.withGetterMode("value", GET_VOLATILE));
        assertSame(builder, builder.withSetterMode("value", SET_OPAQUE));
        assertThrows(IllegalArgumentException.class, builder::build);
        var first = builder.withImplicitMappings()
                .withAccessors("value", groupElement("other"))
                .withImplicitMappings().build();
        var second = builder.withGetterMode("value", GET_OPAQUE)
                .withSetterMode("value", SET_VOLATILE).build();
        var segment = MemorySegment.ofArray(new int[2]);
        first.bind(segment).value(17);
        assertEquals(17, second.bind(segment).value());
        second.bind(segment).value(42);
        assertEquals(42, first.bind(segment).value());
        assertEquals(42, segment.getAtIndex(JAVA_INT, 1));
        assertTrue(first.toString().contains("[GET_VOLATILE]"));
        assertTrue(first.toString().contains("[SET_OPAQUE]"));
        assertTrue(second.toString().contains("[GET_OPAQUE]"));
        assertTrue(second.toString().contains("[SET_VOLATILE]"));
    }

    @Test
    void addressAccessorsSupportAcquireRelease() {
        interface Pointer {
            MemorySegment address();
            void address(MemorySegment value);
        }
        var view = SegmentView.builder(Pointer.class, ADDRESS)
                .withAccessors("address")
                .withGetterMode("address", GET_ACQUIRE)
                .withSetterMode("address", SET_RELEASE).build();
        try (var arena = Arena.ofConfined()) {
            var pointer = view.bind(arena.allocate(ADDRESS));
            var target = arena.allocate(JAVA_INT);
            pointer.address(target);
            assertEquals(target.address(), pointer.address().address());
        }
    }

    @Test
    void modesApplyAcrossIndexCountsAndWidths() {
        interface Cells {
            int cell();
            void cell(int value);
            int cell(int row, long column);
            int cell(long row, int column);
            void cell(long row, long column, int value);
        }
        var layout = MemoryLayout.sequenceLayout(2, MemoryLayout.sequenceLayout(3, JAVA_INT));
        var view = SegmentView.builder(Cells.class, layout)
                .withAccessors("cell", sequenceElement(1), sequenceElement(2))
                .withGetterMode("cell", GET_ACQUIRE)
                .withAccessors("cell", sequenceElement(), sequenceElement())
                .withSetterMode("cell", SET_RELEASE).build();
        assertEquals(3, view.toString().split("GET_ACQUIRE", -1).length - 1);
        assertEquals(2, view.toString().split("SET_RELEASE", -1).length - 1);
        var cells = view.bind(MemorySegment.ofArray(new int[6]));
        cells.cell(17);
        assertEquals(17, cells.cell(1, 2L));
        cells.cell(1L, 2L, 42);
        assertEquals(42, cells.cell(1L, 2));
        assertEquals(42, cells.cell());
    }

    @Test
    void indexedModesLeaveSliceGetterUnchanged() {
        interface Matrix {
            MemorySegment cells();
            int cells(int row, long column);
            int cells(long row, int column);
            void cells(int row, int column, int value);
        }
        var rows = MemoryLayout.sequenceLayout(2, MemoryLayout.sequenceLayout(3, JAVA_INT));
        var layout = MemoryLayout.structLayout(rows.withName("cells"));
        var view = SegmentView.builder(Matrix.class, layout)
                .withGetterMode("cells", GET_ACQUIRE, 2)
                .withImplicitMappings()
                .withSetterMode("cells", SET_RELEASE, 2)
                .build();
        var matrix = view.bind(MemorySegment.ofArray(new int[6]));
        matrix.cells(1, 2, 42);
        assertEquals(42, matrix.cells(1, 2L));
        assertEquals(42, matrix.cells(1L, 2));
        assertEquals(42, matrix.cells().getAtIndex(JAVA_INT, 5));
        assertEquals(2, view.toString().split("GET_ACQUIRE", -1).length - 1);
    }

    @Test
    void specificModesOverrideDefaultsInEitherOrder() {
        interface Values {
            int value();
            void value(int value);
            int value(long index);
            void value(long index, int value);
        }
        var layout = MemoryLayout.structLayout(ValueLayout.JAVA_INT_UNALIGNED.withName("first"),
                MemoryLayout.sequenceLayout(2, JAVA_INT).withName("value"));
        var builder = SegmentView.builder(Values.class, layout)
                .withImplicitMappings()
                .withAccessors("value", groupElement("first"))
                .withGetterMode("value", GET, 0)
                .withSetterMode("value", SET_RELEASE)
                .withGetterMode("value", GET_ACQUIRE, new int[0])
                .withSetterMode("value", SET, 0);
        var first = builder.build();
        var second = builder.withGetterMode("value", GET_VOLATILE)
                .withSetterMode("value", SET_VOLATILE).build();
        assertTrue(first.toString().contains("[GET_ACQUIRE]"));
        assertTrue(first.toString().contains("[SET_RELEASE]"));
        assertTrue(second.toString().contains("[GET_VOLATILE]"));
        assertTrue(second.toString().contains("[SET_VOLATILE]"));
        var values = first.bind(MemorySegment.ofArray(new int[3]));
        values.value(17);
        values.value(1, 42);
        assertEquals(17, values.value());
        assertEquals(42, values.value(1L));
    }

    @Test
    void specificModesReplaceOnlySelectedCounts() {
        interface Values {
            int value();
            void value(int value);
            int value(long index);
            void value(int index, int value);
        }
        var layout = MemoryLayout.sequenceLayout(2, JAVA_INT);
        int[] counts = { 0, 1, 1 };
        var builder = SegmentView.builder(Values.class, layout)
                .withGetterMode("value", GET_OPAQUE, counts)
                .withSetterMode("value", SET_OPAQUE, counts)
                .withAccessors("value", sequenceElement(0))
                .withAccessors("value", sequenceElement());
        counts[0] = 3;
        var first = builder.build();
        assertEquals(2, first.toString().split("GET_OPAQUE", -1).length - 1);
        assertEquals(2, first.toString().split("SET_OPAQUE", -1).length - 1);
        var second = builder.withGetterMode("value", GET_ACQUIRE, 1)
                .withSetterMode("value", SET_RELEASE, 1).build();
        String text = second.toString();
        assertTrue(text.contains("value() -> sequenceElement(0) [GET_OPAQUE]"), text);
        assertTrue(text.contains("value(int) -> sequenceElement(0) [SET_OPAQUE]"), text);
        assertTrue(text.contains("value(long) -> sequenceElement() [GET_ACQUIRE]"), text);
        assertTrue(text.contains("value(int, int) -> sequenceElement() [SET_RELEASE]"), text);
    }

    @Test
    void overlappingModeCountsSurviveLaterDefault() {
        interface Grid {
            int cell();
            int cell(long column);
            int cell(int row, long column);
        }
        var layout = MemoryLayout.sequenceLayout(2, MemoryLayout.sequenceLayout(3, JAVA_INT));
        var view = SegmentView.builder(Grid.class, layout)
                .withGetter("cell", sequenceElement(0), sequenceElement(0))
                .withGetter("cell", sequenceElement(0), sequenceElement())
                .withGetter("cell", sequenceElement(), sequenceElement())
                .withGetterMode("cell", GET_OPAQUE, 0, 1)
                .withGetterMode("cell", GET_ACQUIRE, 1, 2)
                .withGetterMode("cell", GET_VOLATILE)
                .build();
        String text = view.toString();
        assertTrue(text.contains("cell() -> sequenceElement(0) / sequenceElement(0) [GET_OPAQUE]"), text);
        assertTrue(text.contains("cell(long) -> sequenceElement(0) / sequenceElement() [GET_ACQUIRE]"), text);
        assertTrue(text.contains("cell(int, long) -> sequenceElement() / sequenceElement() [GET_ACQUIRE]"), text);
    }

    @Test
    void explicitPlainModeCannotExcludeSliceFromDefault() {
        interface Array {
            MemorySegment cells();
            int cells(int index);
        }
        var layout = MemoryLayout.structLayout(MemoryLayout.sequenceLayout(2, JAVA_INT).withName("cells"));
        var builder = SegmentView.builder(Array.class, layout)
                .withImplicitMappings()
                .withGetterMode("cells", GET_ACQUIRE)
                .withGetterMode("cells", GET, 0);
        String message = assertThrows(IllegalArgumentException.class, builder::build).getMessage();
        assertTrue(message.contains("cells()"), message);
        assertTrue(message.contains("Access mode GET requires a value accessor"), message);
    }

    @Test
    void mixedWidthSettersShareCountSpecificMode() {
        interface Array {
            void cells(int index, int value);
            void cells(long index, int value);
        }
        var layout = MemoryLayout.structLayout(MemoryLayout.sequenceLayout(2, JAVA_INT).withName("cells"));
        var view = SegmentView.builder(Array.class, layout)
                .withImplicitMappings()
                .withSetterMode("cells", SET_OPAQUE)
                .withSetterMode("cells", SET_RELEASE, 1)
                .build();
        assertEquals(2, view.toString().split("SET_RELEASE", -1).length - 1);
        int[] data = new int[2];
        var array = view.bind(MemorySegment.ofArray(data));
        array.cells(0, 17);
        array.cells(1L, 42);
        assertArrayEquals(new int[] { 17, 42 }, data);
    }

    @Test
    void modeCountsAreValidatedBeforeRegistration() {
        var builder = SegmentView.builder(Value.class, ValueLayout.JAVA_INT_UNALIGNED)
                .withAccessors("value");
        assertThrows(NullPointerException.class, () -> builder.withGetterMode("value", GET, (int[]) null));
        assertThrows(NullPointerException.class, () -> builder.withSetterMode("value", SET, (int[]) null));
        assertThrows(IllegalArgumentException.class, () -> builder.withGetterMode("value", GET_ACQUIRE, 0, -1));
        assertThrows(IllegalArgumentException.class, () -> builder.withSetterMode("value", SET_RELEASE, 0, -1));
        // A partial registration would make this unaligned layout fail validation.
        builder.build();
    }

    @Test
    void eachModeCountMustMatchAtBuildTime() {
        interface Values {
            int value();
            int value(int row, int column);
            void value(long index, int value);
        }
        var getter = SegmentView.builder(Values.class, JAVA_INT)
                .withGetterMode("value", GET_ACQUIRE, 0, 1);
        var setter = SegmentView.builder(Values.class, JAVA_INT)
                .withSetterMode("value", SET_RELEASE, 1, 2);
        var read = assertThrows(IllegalArgumentException.class, getter::build).getMessage();
        var write = assertThrows(IllegalArgumentException.class, setter::build).getMessage();
        assertTrue(read.contains("getter") && read.contains("index count 1") && read.contains("GET_ACQUIRE"), read);
        assertTrue(read.contains("Available index counts: [0, 2]"), read);
        assertTrue(read.contains("value(int,int)"), read);
        assertTrue(write.contains("setter") && write.contains("index count 2") && write.contains("SET_RELEASE"), write);
        assertTrue(write.contains("Available index counts: [1]"), write);
        assertTrue(write.contains("value(long,int)"), write);
    }

    @Test
    void invalidModesAndMissingAccessors() {
        var builder = SegmentView.builder(Value.class, JAVA_INT).withAccessors("value");
        assertThrows(IllegalArgumentException.class, () -> builder.withGetterMode("value", SET_RELEASE));
        assertThrows(IllegalArgumentException.class, () -> builder.withSetterMode("value", GET_ACQUIRE));
        assertThrows(IllegalArgumentException.class, () -> builder.withGetterMode("value", GET_AND_ADD));
        assertThrows(IllegalArgumentException.class, () -> builder.withSetterMode("value", COMPARE_AND_SET));
        assertThrows(NullPointerException.class, () -> builder.withGetterMode(null, GET));
        assertThrows(NullPointerException.class, () -> builder.withSetterMode("value", null));
        assertThrows(IllegalArgumentException.class, () -> builder.withGetterMode("missing", GET).build());
        var readOnly = SegmentView.builder(ReadOnlyBar.class, JAVA_INT)
                .withGetter("value").withSetterMode("value", SET);
        String message = assertThrows(IllegalArgumentException.class, readOnly::build).getMessage();
        assertTrue(message.contains("Available index counts: []"), message);
        assertTrue(message.contains("value()"), message);
    }

    @Test
    void unalignedLayoutsRequirePlainModes() {
        var builder = SegmentView.builder(Value.class, ValueLayout.JAVA_INT_UNALIGNED)
                .withAccessors("value").withGetterMode("value", GET_ACQUIRE);
        var ex = assertThrows(IllegalArgumentException.class, builder::build);
        assertTrue(ex.getMessage().contains("GET_ACQUIRE"), ex.getMessage());
        builder.withGetterMode("value", GET).withSetterMode("value", SET_OPAQUE);
        assertThrows(IllegalArgumentException.class, builder::build);
        var value = builder.withSetterMode("value", SET).build().bind(MemorySegment.ofArray(new byte[4]));
        value.value(42);
        assertEquals(42, value.value());
    }

    @Test
    void modesRequireValueAccessors() {
        interface Array {
            MemorySegment cells();
            int cells(int index);
        }
        var layout = MemoryLayout.structLayout(MemoryLayout.sequenceLayout(2, JAVA_INT).withName("cells"));
        assertThrows(IllegalArgumentException.class, () -> SegmentView.builder(Array.class, layout)
                .withImplicitMappings().withGetterMode("cells", GET_ACQUIRE).build());
        var child = SegmentView.builder(Bar.class, JAVA_INT)
                .withAccessors("value").withGetterMode("value", GET_VOLATILE).build();
        var parent = SegmentView.builder(NarrowFoo.class, JAVA_INT).withView("child", child);
        assertEquals(42, parent.build().bind(MemorySegment.ofArray(new int[] {42})).child().value());
        assertThrows(IllegalArgumentException.class, () -> parent.withGetterMode("child", GET).build());
    }

    @Test
    void implicitFactoryAndBuilderOptIn() {
        var layout = MemoryLayout.structLayout(JAVA_INT.withName("value"));
        SegmentView<Value> implicit = SegmentView.of(Value.class, layout);
        SegmentView.Builder<Value> builder = SegmentView.builder(Value.class, layout);
        var segment = MemorySegment.ofArray(new int[1]);
        implicit.bind(segment).value(42);
        assertThrows(IllegalArgumentException.class, builder::build);
        assertSame(builder, builder.withImplicitMappings());
        assertEquals(42, builder.build().bind(segment, 0L).value());
    }

    @Test
    void explicitPathsTakePrecedenceInEitherOrder() {
        var layout = MemoryLayout.structLayout(JAVA_INT.withName("value"), JAVA_INT.withName("other"));
        var builder = SegmentView.builder(Value.class, layout).withGetter("value", groupElement("other"));
        var ex = assertThrows(IllegalArgumentException.class, builder::build);
        assertTrue(ex.getMessage().contains("setter"), ex.getMessage());
        assertTrue(ex.getMessage().contains("value(int)"), ex.getMessage());
        var first = builder.withImplicitMappings().withImplicitMappings().build();
        var second = SegmentView.builder(Value.class, layout)
                .withImplicitMappings()
                .withGetter("value", groupElement("other")).build();
        var interleaved = SegmentView.builder(Value.class, layout)
                .withImplicitMappings()
                .withGetter("value", groupElement("other"))
                .withImplicitMappings()
                .build();
        for (var view : List.of(first, second, interleaved)) {
            int[] data = { 0, 42 };
            var value = view.bind(MemorySegment.ofArray(data));
            value.value(17);
            assertEquals(17, data[0]);
            assertEquals(42, value.value());
        }
    }

    @Test
    void bindUsesDeclaredTypeAndLayout() {
        var layout = MemoryLayout.structLayout(JAVA_INT.withName("field")).withName("record");
        var segmentView = SegmentView.builder(Value.class, layout)
                .withAccessors("value", groupElement("field")).build();
        assertSame(Value.class, segmentView.type());
        assertEquals(layout, segmentView.layout());
        try (Arena arena = Arena.ofConfined()) {
            var segment = arena.allocate(segmentView.layout(), 2);
            Value first = segmentView.bind(segment);
            Value second = segmentView.bind(segment, segmentView.layout().byteSize());
            first.value(42);
            second.value(17);
            assertEquals(42, segmentView.bind(segment, 0L).value());
            assertEquals(17, segment.getAtIndex(JAVA_INT, 1));
            assertThrows(IndexOutOfBoundsException.class, () -> segmentView.bind(segment.asSlice(0, 1)));
        }
    }

    @Test
    void streamTraversesWholeRowsInOrder() {
        interface Row {
            int cell(int index);
            void cell(int index, int value);
        }
        var layout = MemoryLayout.sequenceLayout(2, JAVA_INT);
        var view = SegmentView.builder(Row.class, layout)
                .withAccessors("cell", sequenceElement()).build();
        int[] data = { 1, 2, 3, 4 };
        var segment = MemorySegment.ofArray(data);
        var stream = view.stream(segment);
        assertFalse(stream.isParallel());
        var rows = stream.toList();
        assertEquals(2, rows.size());
        assertEquals(1, rows.getFirst().cell(0));
        assertEquals(3, rows.getLast().cell(0));
        rows.getFirst().cell(1, 17);
        assertArrayEquals(new int[] { 1, 17, 3, 4 }, data);
        data[3] = 42;
        assertEquals(42, rows.getLast().cell(1));
        assertThrows(IllegalArgumentException.class, () -> view.stream(segment.asSlice(JAVA_INT.byteSize())));
    }

    @Test
    void streamedViewsRetainSegmentRestrictions() throws Exception {
        var view = SegmentView.builder(Value.class, JAVA_INT).withAccessors("value").build();
        Value value;
        try (var arena = Arena.ofConfined()) {
            var segment = arena.allocateFrom(JAVA_INT, 17);
            try (var stream = view.stream(segment.asReadOnly())) {
                value = stream.findFirst().orElseThrow();
            }
            assertEquals(17, value.value());
            assertThrows(IllegalArgumentException.class, () -> value.value(42));
            var task = new FutureTask<>(() -> assertThrows(WrongThreadException.class, value::value));
            Thread.startVirtualThread(task);
            task.get();
        }
        assertThrows(IllegalStateException.class, value::value);
    }

    @Test
    void streamConsumedAfterArenaClosure() {
        var view = SegmentView.builder(Value.class, JAVA_INT).withAccessors("value").build();
        Stream<Value> views;
        IntStream values;
        try (var arena = Arena.ofConfined()) {
            var segment = arena.allocateFrom(JAVA_INT, 1, 2, 3);
            views = view.stream(segment);
            values = view.stream(segment).mapToInt(Value::value);
        }
        var collected = views.toList();
        assertEquals(3, collected.size());
        assertThrows(IllegalStateException.class, collected.getFirst()::value);
        assertThrows(IllegalStateException.class, values::sum);
    }

    @Test
    void parallelStreamOfConfinedSegmentOnAnotherThread() throws Exception {
        var view = SegmentView.builder(Value.class, JAVA_INT).withAccessors("value").build();
        try (var arena = Arena.ofConfined()) {
            var segment = arena.allocateFrom(JAVA_INT, 1, 2, 3);
            var values = view.stream(segment).parallel().mapToInt(Value::value);
            var task = new FutureTask<>(() -> {
                var views = view.stream(segment).parallel().toList();
                assertThrows(WrongThreadException.class, values::sum);
                return views;
            });
            Thread.startVirtualThread(task);
            var views = task.get();
            assertArrayEquals(new int[] { 1, 2, 3 }, views.stream().mapToInt(Value::value).toArray());
        }
    }

    @Test
    void parallelStreamReadsSharedSegment() {
        var layout = MemoryLayout.structLayout(JAVA_INT.withName("value"));
        var view = SegmentView.of(Value.class, layout);
        try (var arena = Arena.ofShared()) {
            var segment = arena.allocateFrom(JAVA_INT, 1, 2, 3, 4, 5);
            assertEquals(15, view.stream(segment).parallel().mapToInt(Value::value).sum());
        }
    }

    @Test
    void parallelStreamPreservesOrderInOddLengthSlice() {
        var view = SegmentView.builder(Value.class, JAVA_INT).withAccessors("value").build();
        int[] expected = IntStream.rangeClosed(1, 10_001).toArray();
        try (var arena = Arena.ofShared()) {
            var segment = arena.allocate(JAVA_INT, expected.length + 2);
            var slice = segment.asSlice(JAVA_INT.byteSize(), expected.length * JAVA_INT.byteSize());
            slice.copyFrom(MemorySegment.ofArray(expected));
            int[] actual = view.stream(slice).parallel().mapToInt(Value::value).toArray();
            assertArrayEquals(expected, actual);
        }
    }

    @Test
    void streamValidatesLayoutAndAlignment() {
        interface Empty {}
        var empty = SegmentView.of(Empty.class, MemoryLayout.structLayout());
        var overAligned = SegmentView.of(Empty.class, JAVA_INT.withByteAlignment(8));
        var view = SegmentView.builder(Value.class, JAVA_INT).withAccessors("value").build();
        try (var arena = Arena.ofConfined()) {
            var segment = arena.allocate(8, 8);
            assertEquals(0, view.stream(segment.asSlice(0, 0)).count());
            assertThrows(IllegalArgumentException.class, () -> empty.stream(segment));
            assertThrows(IllegalArgumentException.class, () -> overAligned.stream(segment));
            assertThrows(IllegalArgumentException.class, () -> view.stream(segment.asSlice(1, 4)));
            assertThrows(NullPointerException.class, () -> view.stream(null));
        }
    }

    @Test
    void inheritedAddressGettersResolvePerSignature() {
        interface Broad { Object ptr(int index); }
        interface Narrow { MemorySegment ptr(int index); }
        interface Both extends Broad, Narrow {
            MemorySegment ptr(long index);
            void ptr(int index, MemorySegment value);
        }
        interface Incomplete extends Broad {
            MemorySegment ptr(long index);
        }
        var layout = MemoryLayout.structLayout(MemoryLayout.sequenceLayout(2, ADDRESS).withName("ptr"));
        var segmentView = SegmentView.of(Both.class, layout);
        try (Arena arena = Arena.ofConfined()) {
            var view = segmentView.bind(arena.allocate(layout));
            var target = arena.allocate(JAVA_INT);
            view.ptr(1, target);
            Broad broad = view;
            Narrow narrow = view;
            assertEquals(target.address(), ((MemorySegment) broad.ptr(1)).address());
            assertEquals(target.address(), narrow.ptr(1).address());
            assertEquals(target.address(), view.ptr(1L).address());
        }
        assertThrows(IllegalArgumentException.class, () -> SegmentView.of(Incomplete.class, layout));
    }

    @Test
    void sameNameBindingsSelectByIndexCount() {
        interface Cells {
            MemorySegment cells();
            int cells(int index);
            void cells(long index, int value);
        }
        var layout = MemoryLayout.sequenceLayout(5, JAVA_INT);
        var segmentView = SegmentView.builder(Cells.class, layout)
                .withAccessors("cells", sequenceElement(4, -2))
                .withGetter("cells")
                .build();
        var cells = segmentView.bind(MemorySegment.ofArray(new int[5]));
        cells.cells(0, 42);
        assertEquals(42, cells.cells().getAtIndex(JAVA_INT, 4));
        cells.cells().setAtIndex(JAVA_INT, 2, 17);
        assertEquals(17, cells.cells(1));
        assertTrue(segmentView.toString().contains("cells() -> <root>"));
        assertTrue(segmentView.toString().contains("cells(int) -> sequenceElement(4, -2)"));
    }

    @Test
    void nestedViewsCanHaveFixedAndIndexedOverloads() {
        interface Bars {
            Bar bar();
            Bar bar(long index);
        }
        var element = MemoryLayout.structLayout(JAVA_INT.withName("value"));
        var child = SegmentView.of(Bar.class, element);
        var segmentView = SegmentView.builder(Bars.class, MemoryLayout.sequenceLayout(2, element))
                .withView("bar", child, sequenceElement(1))
                .withView("bar", child, sequenceElement())
                .build();
        var bars = segmentView.bind(MemorySegment.ofArray(new int[2]));
        bars.bar().value(42);
        assertEquals(0, bars.bar(0).value());
        assertEquals(42, bars.bar(1).value());
    }

    @Test
    void diagnosticsIdentifyKindSignatureAndPath() {
        interface Data {
            int values(long index);
            void values(int index, int value);
        }
        var values = MemoryLayout.sequenceLayout(2, JAVA_INT).withName("values");
        var layout = MemoryLayout.structLayout(values, values);
        var partial = SegmentView.builder(Data.class, layout)
                .withImplicitMappings()
                .withGetter("values", groupElement(1), sequenceElement());
        String message = assertThrows(IllegalArgumentException.class, partial::build).getMessage();
        assertTrue(message.contains("setter"), message);
        assertTrue(message.contains("values(int,int)"), message);
        assertTrue(message.contains("groupElement(\"values\") / sequenceElement()"), message);

        var unmatched = SegmentView.builder(Data.class, values).withGetter("values", sequenceElement(0));
        String missing = assertThrows(IllegalArgumentException.class, unmatched::build).getMessage();
        assertTrue(missing.contains("getter"), missing);
        assertTrue(missing.contains("values(long)"), missing);
        assertTrue(missing.contains("sequenceElement(0)"), missing);
        assertTrue(missing.contains("Available index counts: [1]"), missing);
    }

    @Test
    void inferredSequenceAccessorsCoverAllCarriers() {
        interface Values {
            MemorySegment pointers(long index);
            void pointers(long index, MemorySegment value);
            long longs(int index);
            void longs(int index, long value);
            double doubles(int index);
            void doubles(int index, double value);
            int ints(int index);
            void ints(int index, int value);
            float floats(int index);
            void floats(int index, float value);
            short shorts(int index);
            void shorts(int index, short value);
            char chars(int index);
            void chars(int index, char value);
            boolean booleans(int index);
            void booleans(int index, boolean value);
            byte bytes(int index);
            void bytes(int index, byte value);
        }
        var layout = MemoryLayout.structLayout(
                MemoryLayout.sequenceLayout(2, ADDRESS).withName("pointers"),
                MemoryLayout.sequenceLayout(2, ValueLayout.JAVA_LONG).withName("longs"),
                MemoryLayout.sequenceLayout(2, ValueLayout.JAVA_DOUBLE).withName("doubles"),
                MemoryLayout.sequenceLayout(2, ValueLayout.JAVA_INT).withName("ints"),
                MemoryLayout.sequenceLayout(2, ValueLayout.JAVA_FLOAT).withName("floats"),
                MemoryLayout.sequenceLayout(2, ValueLayout.JAVA_SHORT).withName("shorts"),
                MemoryLayout.sequenceLayout(2, ValueLayout.JAVA_CHAR).withName("chars"),
                MemoryLayout.sequenceLayout(2, ValueLayout.JAVA_BOOLEAN).withName("booleans"),
                MemoryLayout.sequenceLayout(2, ValueLayout.JAVA_BYTE).withName("bytes"));
        var segmentView = SegmentView.of(Values.class, layout);
        try (Arena arena = Arena.ofConfined()) {
            var values = segmentView.bind(arena.allocate(layout));
            MemorySegment target = arena.allocate(JAVA_INT);
            values.pointers(1, target);
            values.longs(1, 1L << 42);
            values.doubles(1, -8.5);
            values.ints(1, 123456);
            values.floats(1, 1.25f);
            values.shorts(1, (short) 700);
            values.chars(1, 'λ');
            values.booleans(1, true);
            values.bytes(1, (byte) -12);

            assertEquals(target.address(), values.pointers(1).address());
            assertEquals(1L << 42, values.longs(1));
            assertEquals(-8.5, values.doubles(1));
            assertEquals(123456, values.ints(1));
            assertEquals(1.25f, values.floats(1));
            assertEquals((short) 700, values.shorts(1));
            assertEquals('λ', values.chars(1));
            assertTrue(values.booleans(1));
            assertEquals((byte) -12, values.bytes(1));
            assertEquals(0, values.ints(0));
            assertThrows(IndexOutOfBoundsException.class, () -> values.pointers(-1));
        }
    }

    @Test
    void indexedRootSequenceUsesTrailingValue() {
        interface IntArray {
            int value(long index);
            void value(int index, int value);
        }
        var layout = MemoryLayout.sequenceLayout(4, JAVA_INT);
        var segmentView = SegmentView.builder(IntArray.class, layout)
                .withAccessors("value", sequenceElement()).build();
        IntArray view;
        try (Arena arena = Arena.ofConfined()) {
            var segment = arena.allocate(layout);
            view = segmentView.bind(segment);
            view.value(2, 42);
            assertEquals(42, segment.getAtIndex(JAVA_INT, 2));
            segment.setAtIndex(JAVA_INT, 2, 99);
            assertEquals(99, view.value(2L));
        }
        assertThrows(IllegalStateException.class, () -> view.value(2));
        assertThrows(IllegalStateException.class, () -> view.value(2, 0));
    }

    @Test
    void inferredMatrixSupportsMixedWidthOverloads() {
        interface Matrix {
            MemorySegment cells();
            double cells(int row, long column);
            double cells(long row, long column);
            void cells(int row, int column, double value);
            void cells(long row, long column, double value);
        }
        var row = MemoryLayout.sequenceLayout(3, ValueLayout.JAVA_DOUBLE);
        var layout = MemoryLayout.structLayout(MemoryLayout.sequenceLayout(2, row).withName("cells"));
        var segmentView = SegmentView.of(Matrix.class, layout);
        try (Arena arena = Arena.ofConfined()) {
            var segment = arena.allocate(2 * layout.byteSize(), layout.byteAlignment());
            Matrix matrix = segmentView.bind(segment, layout.byteSize());
            matrix.cells(1, 2, 1.5);
            assertEquals(1.5, matrix.cells(1L, 2L));
            assertEquals(1.5, matrix.cells().getAtIndex(ValueLayout.JAVA_DOUBLE, 5));
            assertEquals(1.5, segment.getAtIndex(ValueLayout.JAVA_DOUBLE, 11));
            matrix.cells(0L, 1L, -2.5);
            assertEquals(-2.5, matrix.cells(0, 1L));
            assertThrows(IndexOutOfBoundsException.class, () -> matrix.cells(2, 0));
            assertThrows(IndexOutOfBoundsException.class, () -> matrix.cells(0, 3, 0));
            assertThrows(IndexOutOfBoundsException.class, () -> matrix.cells(1L << 32, 0, 0));
            var readOnly = segmentView.bind(segment.asReadOnly(), layout.byteSize());
            assertThrows(IllegalArgumentException.class, () -> readOnly.cells(0, 0, 1));
        }
    }

    @Test
    void explicitIndexedValuesAliasNestedViews() {
        interface Points {
            Bar point(long index);
            int read(int index);
            void write(long index, int value);
        }
        var point = MemoryLayout.structLayout(JAVA_INT.withName("value"));
        var layout = MemoryLayout.sequenceLayout(5, point);
        var segmentView = SegmentView.builder(Points.class, layout)
                .withView("point", SegmentView.of(Bar.class, point), sequenceElement())
                .withGetter("read", sequenceElement(4, -2), groupElement("value"))
                .withSetter("write", sequenceElement(4, -2), groupElement("value"))
                .build();
        try (Arena arena = Arena.ofConfined()) {
            var points = segmentView.bind(arena.allocate(layout));
            points.write(0, 17);
            assertEquals(17, points.point(4).value());
            points.point(2).value(23);
            assertEquals(23, points.read(1));
            assertThrows(IndexOutOfBoundsException.class, () -> points.write(3, 0));
        }
    }

    @Test
    void invalidIndexedValuesFailAtBuild() {
        interface WrongIndex { int value(short index); }
        interface WrongCarrier { void value(int index, long value); }
        interface MissingValue { void value(); }
        interface MixedArity { int value(); int value(int index); }
        interface MixedCarriers { void value(int index, int value); void value(long index, long value); }
        interface Array { int value(long index); void value(int index, int value); }
        var elements = MemoryLayout.sequenceLayout(3, JAVA_INT);
        var layout = MemoryLayout.structLayout(elements.withName("value"));
        for (Class<?> type : new Class<?>[] { WrongIndex.class, WrongCarrier.class, MissingValue.class,
                MixedArity.class, MixedCarriers.class }) {
            assertThrows(IllegalArgumentException.class, () -> SegmentView.of(type, layout));
        }
        assertThrows(IllegalArgumentException.class, () -> SegmentView.of(Array.class, elements));
        assertThrows(IllegalArgumentException.class, () -> SegmentView.builder(Array.class, elements)
                .withAccessors("value", sequenceElement(0)).build());
        assertThrows(IllegalArgumentException.class, () -> SegmentView.builder(Array.class, ADDRESS)
                .withAccessors("value", PathElement.dereferenceElement(), sequenceElement()).build());
    }

    private static final MemoryLayout LAYOUT = MemoryLayout.structLayout(
            JAVA_INT.withName("x"),
            MemoryLayout.sequenceLayout(3, JAVA_INT).withName("values"),
            ADDRESS.withName("address"));

    interface HasX {
        int x();

        default int twiceX() {
            return x() * 2;
        }
    }

    interface Point extends HasX {
        void x(int value);
        int middle();
        void middle(int value);
        MemorySegment values();
        MemorySegment address();
        void address(MemorySegment value);
        boolean equals(Object other);
    }

    interface Value {
        int value();
        void value(int value);
    }

    interface AmbiguousSetter {
        void value(int value);
        void value(long value);
    }

    interface Foo {
        Bar left();
        Bar right();
    }

    interface ReadOnlyBar {
        int value();
    }

    interface Bar extends ReadOnlyBar {
        void value(int value);
    }

    interface BroadFoo {
        ReadOnlyBar child();
    }

    interface NarrowFoo {
        Bar child();
    }

    interface CovariantFoo extends BroadFoo, NarrowFoo {}

    @Test
    void boundedGenericGetterFailsBeforeBinding() {
        interface Container<T extends ReadOnlyBar> { T child(); }
        interface Unresolved extends Container<Bar> {}
        interface Concrete extends Container<Bar> {
            @Override Bar child();
        }
        var cell = MemoryLayout.structLayout(JAVA_INT.withName("value"));
        var layout = MemoryLayout.structLayout(cell.withName("child"));
        var broad = SegmentView.of(ReadOnlyBar.class, cell);
        var narrow = SegmentView.of(Bar.class, cell);
        var builder = SegmentView.builder(Unresolved.class, layout)
                .withImplicitMappings().withView(broad).withView(narrow);
        String message = assertThrows(IllegalArgumentException.class, builder::build).getMessage();
        assertTrue(message.contains("Unresolved return type"), message);
        assertTrue(message.contains("Redeclare"), message);
        assertThrows(IllegalArgumentException.class, () -> builder
                .withView("child", broad, groupElement("child")).build());

        var concrete = SegmentView.builder(Concrete.class, layout)
                .withImplicitMappings().withView(broad).withView(narrow).build();
        Container<Bar> result = concrete.bind(MemorySegment.ofArray(new int[] {42}));
        assertEquals(42, result.child().value());
    }

    interface Box<T> { int value(); }

    @Test
    void genericArgumentsMustBeResolved() {
        interface Container<T> { Box<T> child(); }
        interface MethodGeneric { <T extends Box<String>> T child(); }
        interface WildcardGeneric<T> { Box<? extends T> child(); }
        interface LowerBound<T> { Box<? super T> child(); }
        interface ArrayGeneric<T> { Box<T[]> child(); }
        interface Concrete { Box<String> child(); }
        interface ConcreteWildcard { Box<?> child(); }
        var cell = MemoryLayout.structLayout(JAVA_INT.withName("value"));
        var layout = MemoryLayout.structLayout(cell.withName("child"));
        var box = SegmentView.of(Box.class, cell);
        for (Class<?> type : List.of(Container.class, MethodGeneric.class, WildcardGeneric.class,
                LowerBound.class, ArrayGeneric.class)) {
            var ex = assertThrows(IllegalArgumentException.class, () -> SegmentView.builder(type, layout)
                    .withImplicitMappings()
                    .withView(box).build(), type.getName());
            assertTrue(ex.getMessage().contains("Unresolved return type"), ex.getMessage());
        }
        var concrete = SegmentView.builder(Concrete.class, layout)
                .withImplicitMappings().withView(box).build();
        var wildcard = SegmentView.builder(ConcreteWildcard.class, layout)
                .withImplicitMappings().withView(box).build();
        var segment = MemorySegment.ofArray(new int[] {42});
        assertEquals(42, concrete.bind(segment).child().value());
        assertEquals(42, wildcard.bind(segment).child().value());
    }

    @Test
    void parameterizedOverloadsShareErasedChildType() {
        interface Container {
            Box<String> child(int index);
            Box<Integer> child(long index);
        }
        var cell = MemoryLayout.structLayout(JAVA_INT.withName("value"));
        var layout = MemoryLayout.structLayout(MemoryLayout.sequenceLayout(2, cell).withName("child"));
        var view = SegmentView.builder(Container.class, layout)
                .withImplicitMappings()
                .withView(SegmentView.of(Box.class, cell)).build();
        var container = view.bind(MemorySegment.ofArray(new int[] {42, 17}));
        assertEquals(42, container.child(0).value());
        assertEquals(17, container.child(1L).value());
    }

    @Test
    void invalidGenericSignaturesReportBindingContext() {
        // Simulate a missing dependency and a change in the number of type parameters.
        checkInvalidSignature("()Ljava/util/List<Lmissing/Dependency;>;", TypeNotPresentException.class);
        checkInvalidSignature("()Ljava/util/List<Ljava/lang/String;Ljava/lang/Integer;>;",
                MalformedParameterizedTypeException.class);
    }

    private static void checkInvalidSignature(String signature, Class<? extends Exception> cause) {
        byte[] bytes = ClassFile.of().build(ClassDesc.of("InvalidContainer"), cb -> cb
                .withFlags(ClassFile.ACC_INTERFACE | ClassFile.ACC_ABSTRACT)
                .withMethod("child", MethodTypeDesc.of(ClassDesc.of("java.util.List")),
                        ClassFile.ACC_PUBLIC | ClassFile.ACC_ABSTRACT,
                        mb -> mb.with(SignatureAttribute.of(cb.constantPool().utf8Entry(signature)))));
        Class<?> type = new ClassLoader() {
            Class<?> define() {
                return defineClass(null, bytes, 0, bytes.length);
            }
        }.define();
        var layout = MemoryLayout.structLayout(JAVA_INT.withName("field"));
        var builder = SegmentView.builder(type, layout).withGetter("child", groupElement("field"));
        var ex = assertThrows(IllegalArgumentException.class, builder::build);
        assertTrue(ex.getMessage().contains("InvalidContainer.child"), ex.getMessage());
        assertTrue(ex.getMessage().contains("groupElement(\"field\")"), ex.getMessage());
        assertInstanceOf(cause, ex.getCause().getCause());
    }

    @Test
    void covariantIndexedRegistrationsAreOrderIndependent() {
        interface Broad { ReadOnlyBar cells(int index); }
        interface Narrow { Bar cells(int index); }
        interface Table extends Broad, Narrow { Bar cells(long index); }
        interface Incompatible extends Broad { Bar cells(long index); }
        var cell = MemoryLayout.structLayout(JAVA_INT.withName("value"));
        var layout = MemoryLayout.structLayout(MemoryLayout.sequenceLayout(2, cell).withName("cells"));
        var broad = SegmentView.of(ReadOnlyBar.class, cell);
        var narrow = SegmentView.of(Bar.class, cell);
        var first = SegmentView.builder(Table.class, layout)
                .withImplicitMappings().withView(broad).withView(narrow).build();
        var second = SegmentView.builder(Table.class, layout)
                .withImplicitMappings().withView(narrow).withView(broad).build();
        for (var mapping : List.of(first, second)) {
            Table table = mapping.bind(MemorySegment.ofArray(new int[2]));
            table.cells(1L).value(42);
            Broad parent = table;
            assertEquals(42, parent.cells(1).value());
        }
        var invalid = SegmentView.builder(Incompatible.class, layout)
                .withImplicitMappings().withView(broad).withView(narrow);
        String message = assertThrows(IllegalArgumentException.class, invalid::build).getMessage();
        assertTrue(message.contains("Getter overloads"), message);
    }

    @Test
    void getterReplacementUsesDefaultChildAndNewPath() {
        var pair = MemoryLayout.structLayout(JAVA_INT.withName("a"), JAVA_INT.withName("b"));
        var first = SegmentView.builder(Bar.class, pair).withAccessors("value", groupElement("a")).build();
        var second = SegmentView.builder(Bar.class, pair).withAccessors("value", groupElement("b")).build();
        var layout = MemoryLayout.structLayout(pair.withName("child"), pair.withName("child"));
        var builder = SegmentView.builder(NarrowFoo.class, layout).withView(first).withImplicitMappings();
        assertThrows(IllegalArgumentException.class, builder::build);
        var memory = MemorySegment.ofArray(new int[] {10, 20, 30, 40});
        var explicit = builder.withView("child", second, groupElement(0)).build();
        var replaced = builder.withGetter("child", groupElement(1)).build();
        assertEquals(20, explicit.bind(memory).child().value());
        assertEquals(30, replaced.bind(memory).child().value());
    }

    @Test
    void childRegistrationRequiresAPathByDefault() {
        var cell = MemoryLayout.structLayout(JAVA_INT.withName("value"));
        var layout = MemoryLayout.structLayout(cell.withName("child"));
        var builder = SegmentView.builder(NarrowFoo.class, layout).withView(SegmentView.of(Bar.class, cell));
        var ex = assertThrows(IllegalArgumentException.class, builder::build);
        assertTrue(ex.getMessage().contains("No explicit mapping for getter"), ex.getMessage());
        var view = builder.withGetter("child", groupElement("child")).build();
        assertEquals(42, view.bind(MemorySegment.ofArray(new int[] {42})).child().value());
    }

    @Test
    void rootChildMappingsComposeAcrossBuilders() {
        var cell = MemoryLayout.structLayout(JAVA_INT.withName("value"));
        var child = SegmentView.of(Bar.class, cell);
        var inferred = SegmentView.builder(NarrowFoo.class, cell).withView(child).withGetter("child").build();
        var explicit = SegmentView.builder(NarrowFoo.class, cell).withView("child", child).build();
        interface Outer { NarrowFoo inner(); }
        var layout = MemoryLayout.structLayout(cell.withName("inner"));
        var memory = MemorySegment.ofArray(new int[1]);
        var outer = SegmentView.builder(Outer.class, layout)
                .withImplicitMappings().withView(inferred).build();
        outer.bind(memory).inner().child().value(42);
        assertEquals(42, explicit.bind(memory).child().value());
    }

    @Test
    void childDiagnosticsIdentifyRegistrationAndLayouts() {
        var cell = MemoryLayout.structLayout(JAVA_INT.withName("value"));
        var selected = cell.withName("child");
        var layout = MemoryLayout.structLayout(selected);
        String missing = assertThrows(IllegalArgumentException.class,
                () -> SegmentView.of(NarrowFoo.class, layout)).getMessage();
        assertTrue(missing.contains(Bar.class.getTypeName()), missing);
        assertTrue(missing.contains("withView"), missing);
        var other = MemoryLayout.structLayout(JAVA_INT.withName("other"));
        var child = SegmentView.builder(Bar.class, other).withAccessors("value", groupElement(0)).build();
        var builder = SegmentView.builder(NarrowFoo.class, layout)
                .withImplicitMappings().withView(child);
        String mismatch = assertThrows(IllegalArgumentException.class, builder::build).getMessage();
        assertTrue(mismatch.contains(Bar.class.getTypeName()), mismatch);
        assertTrue(mismatch.contains(selected.toString()), mismatch);
        assertTrue(mismatch.contains(other.toString()), mismatch);
    }

    @Test
    void childRegistrationInfersNamedAndIndexedPaths() {
        interface Table {
            Bar first();
            Bar cells(int row, long column);
            Bar cells(long row, long column);
            MemorySegment cells();
        }
        var cell = MemoryLayout.structLayout(JAVA_INT.withName("value"));
        var rows = MemoryLayout.sequenceLayout(2, MemoryLayout.sequenceLayout(3, cell));
        var layout = MemoryLayout.structLayout(cell.withName("first"), rows.withName("cells"));
        var tableView = SegmentView.builder(Table.class, layout)
                .withImplicitMappings()
                .withView(SegmentView.of(Bar.class, cell))
                .withView(SegmentView.of(Value.class, cell))
                .build();
        assertFalse(tableView.toString().contains(Value.class.getTypeName()));
        try (Arena arena = Arena.ofConfined()) {
            var table = tableView.bind(arena.allocate(layout));
            table.first().value(17);
            table.cells(1, 2).value(42);
            assertEquals(42, table.cells(1L, 2L).value());
            assertEquals(42, table.cells().getAtIndex(JAVA_INT, 5));
            assertEquals(17, table.first().value());
            assertThrows(IndexOutOfBoundsException.class, () -> table.cells(0, 3));
        }
        assertThrows(IllegalArgumentException.class, () -> SegmentView.of(Table.class, layout));
    }

    @Test
    void childRegistrationUsesExactCovariantReturnType() {
        var cell = MemoryLayout.structLayout(JAVA_INT.withName("value"));
        var layout = MemoryLayout.structLayout(cell.withName("child"));
        var broad = SegmentView.of(ReadOnlyBar.class, cell);
        var narrow = SegmentView.of(Bar.class, cell);
        assertThrows(IllegalArgumentException.class, () -> SegmentView.builder(BroadFoo.class, layout)
                .withImplicitMappings()
                .withView(narrow).build());
        assertThrows(IllegalArgumentException.class, () -> SegmentView.builder(NarrowFoo.class, layout)
                .withImplicitMappings()
                .withView(broad).build());
        var view = SegmentView.builder(CovariantFoo.class, layout)
                .withImplicitMappings()
                .withView(narrow).withView(broad).build();
        var foo = view.bind(MemorySegment.ofArray(new int[1]));
        foo.child().value(42);
        assertEquals(42, ((BroadFoo) foo).child().value());
    }

    @Test
    void childOverridesAndReplacementAreResolvedAtBuild() {
        var pair = MemoryLayout.structLayout(JAVA_INT.withName("a"), JAVA_INT.withName("b"));
        var first = SegmentView.builder(Bar.class, pair).withAccessors("value", groupElement("a")).build();
        var second = SegmentView.builder(Bar.class, pair).withAccessors("value", groupElement("b")).build();
        var layout = MemoryLayout.structLayout(pair.withName("left"), pair.withName("other"));
        var memory = MemorySegment.ofArray(new int[] { 10, 20, 30, 40 });

        var builder = SegmentView.builder(Foo.class, layout)
                .withImplicitMappings()
                .withGetter("right", groupElement("other"))
                .withView(first);
        var original = builder.build();
        var replaced = builder.withView(second).build();
        assertEquals(10, original.bind(memory).left().value());
        assertEquals(30, original.bind(memory).right().value());
        assertEquals(20, replaced.bind(memory).left().value());
        assertEquals(40, replaced.bind(memory).right().value());

        var explicitLast = builder.withView("right", first, groupElement("other")).build();
        var explicitFirst = SegmentView.builder(Foo.class, layout)
                .withImplicitMappings()
                .withView("right", first, groupElement("other"))
                .withView(second).build();
        for (var view : List.of(explicitFirst, explicitLast)) {
            assertEquals(20, view.bind(memory).left().value());
            assertEquals(30, view.bind(memory).right().value());
        }
        var incompatible = SegmentView.of(Bar.class, MemoryLayout.structLayout(JAVA_INT.withName("value")));
        assertThrows(IllegalArgumentException.class, () -> builder.withView(incompatible).build());
        assertThrows(NullPointerException.class, () -> builder.withView(null));
    }

    public interface PublicParent {
        Bar child(int index);
    }

    public interface PublicChild {
        int value();
    }

    public interface PublicContainer {
        PublicChild child(int index);
    }

    @Test
    void viewReturnTypeAccessibility() {
        var cell = MemoryLayout.structLayout(JAVA_INT.withName("value"));
        var layout = MemoryLayout.sequenceLayout(1, cell);
        var hiddenChild = SegmentView.of(Bar.class, cell);
        var builder = SegmentView.builder(PublicParent.class, layout)
                .withView("child", hiddenChild, sequenceElement());
        var error = assertThrows(IllegalArgumentException.class, builder::build);
        assertTrue(error.getMessage().contains(Bar.class.getTypeName()));

        var child = SegmentView.of(PublicChild.class, cell);
        var segmentView = SegmentView.builder(PublicContainer.class, layout)
                .withView("child", child, sequenceElement()).build();
        assertEquals(42, segmentView.bind(MemorySegment.ofArray(new int[] {42})).child(0).value());
    }

    @Test
    void inheritedGenericGetterNeedsConcreteReturnType() {
        interface Indexed<T> {
            T get(long index);
        }
        interface Erased extends Indexed<Bar> {}
        interface Concrete extends Indexed<Bar> {
            @Override Bar get(long index);
        }
        var cell = MemoryLayout.structLayout(JAVA_INT.withName("value"));
        var layout = MemoryLayout.sequenceLayout(1, cell);
        var child = SegmentView.of(Bar.class, cell);
        assertThrows(IllegalArgumentException.class, () -> SegmentView.builder(Erased.class, layout)
                .withView("get", child, sequenceElement()).build());
        var segmentView = SegmentView.builder(Concrete.class, layout).withView("get", child, sequenceElement()).build();
        Indexed<Bar> view = segmentView.bind(MemorySegment.ofArray(new int[] {42}));
        assertEquals(42, view.get(0).value());
    }

    @Test
    void covariantOverloadsWithReversedAndFixedDimensions() {
        interface Broad {
            ReadOnlyBar cell(long plane, int row, long column);
            Bar cell(int plane, int row, long column);
        }
        interface Narrow {
            Bar cell(long plane, int row, long column);
        }
        interface Cube extends Broad, Narrow {}
        var cell = MemoryLayout.structLayout(JAVA_INT.withName("value"));
        var row = MemoryLayout.sequenceLayout(4, cell);
        var plane = MemoryLayout.sequenceLayout(3, row);
        var layout = MemoryLayout.sequenceLayout(2, MemoryLayout.sequenceLayout(2, plane));
        var segmentView = SegmentView.builder(Cube.class, layout)
                .withView("cell", SegmentView.of(Bar.class, cell),
                        sequenceElement(), sequenceElement(1), sequenceElement(2, -1), sequenceElement())
                .build();
        try (var arena = Arena.ofConfined()) {
            var segment = arena.allocate(layout);
            Cube cube = segmentView.bind(segment);
            Broad broad = cube;
            Narrow narrow = cube;
            narrow.cell(1L, 0, 3L).value(42);
            assertEquals(42, broad.cell(1L, 0, 3L).value());
            assertEquals(42, cube.cell(1, 0, 3L).value());
            assertEquals(42, segment.getAtIndex(JAVA_INT, 47));
            assertEquals(0, broad.cell(1L, 2, 3L).value());
            assertThrows(IndexOutOfBoundsException.class, () -> cube.cell(0, 3, 0));
            assertThrows(IndexOutOfBoundsException.class, () -> cube.cell(Long.MIN_VALUE, 0, 0));
            assertThrows(IndexOutOfBoundsException.class, () -> cube.cell(0, 0, Long.MAX_VALUE));
        }
    }

    @Test
    void indexedViewRetainsThreadConfinement() throws Exception {
        interface Cells {
            Bar cell(int index);
        }
        var cell = MemoryLayout.structLayout(JAVA_INT.withName("value"));
        var layout = MemoryLayout.sequenceLayout(1, cell);
        var segmentView = SegmentView.builder(Cells.class, layout)
                .withView("cell", SegmentView.of(Bar.class, cell), sequenceElement()).build();
        try (Arena arena = Arena.ofConfined()) {
            Cells cells = segmentView.bind(arena.allocate(layout));
            var task = new FutureTask<>(() -> {
                Bar view = cells.cell(0);
                return assertThrows(WrongThreadException.class, view::value);
            });
            Thread.startVirtualThread(task);
            task.get();
        }
    }

    @Test
    void emptySequenceRejectsEveryIndex() {
        interface Cells {
            Bar cell(long index);
        }
        var cell = MemoryLayout.structLayout(JAVA_INT.withName("value"));
        var layout = MemoryLayout.sequenceLayout(0, cell);
        var segmentView = SegmentView.builder(Cells.class, layout)
                .withView("cell", SegmentView.of(Bar.class, cell), sequenceElement()).build();
        Cells cells = segmentView.bind(MemorySegment.ofArray(new int[0]));
        assertThrows(IndexOutOfBoundsException.class, () -> cells.cell(0));
    }

    interface Polynom {
        Point point(int index);
        Point point(long index);
    }

    @Test
    void indexedNestedViewsAliasSequenceElements() {
        var points = MemoryLayout.sequenceLayout(3, LAYOUT);
        var pointView = SegmentView.builder(Point.class, LAYOUT)
                .withImplicitMappings()
                .withAccessors("middle", groupElement("values"), sequenceElement(1))
                .build();
        var segmentView = SegmentView.builder(Polynom.class, points)
                .withView("point", pointView, sequenceElement())
                .build();

        try (Arena arena = Arena.ofConfined()) {
            long offset = points.byteSize();
            var segment = arena.allocate(2 * offset, points.byteAlignment());
            Polynom polynom = segmentView.bind(segment, offset);
            Point first = polynom.point(0);
            Point last = polynom.point(2L);
            first.x(3);
            last.x(7);
            assertEquals(3, segment.get(JAVA_INT, offset));
            assertEquals(7, segment.get(JAVA_INT, offset + 2 * LAYOUT.byteSize()));
            assertEquals(0, polynom.point(1).x());
            Point alias = polynom.point(0L);
            alias.x(9);
            assertEquals(9, first.x());
            assertEquals(7, last.x());
            assertThrows(IndexOutOfBoundsException.class, () -> polynom.point(-1));
            assertThrows(IndexOutOfBoundsException.class, () -> polynom.point(3));
            assertThrows(IndexOutOfBoundsException.class, () -> polynom.point(1L << 32));
        }

        assertThrows(IllegalArgumentException.class, () -> SegmentView.builder(Polynom.class, points)
                .withView("point", pointView, sequenceElement(0)).build());
        var grid = MemoryLayout.sequenceLayout(2, points);
        assertThrows(IllegalArgumentException.class, () -> SegmentView.builder(Polynom.class, grid)
                .withView("point", pointView, sequenceElement(), sequenceElement()).build());
    }

    @Test
    void multidimensionalViewsUseIndicesInPathOrder() {
        interface Grid {
            Bar cell(int row, long column);
            Bar cell(long row, long column);
        }
        var cell = MemoryLayout.structLayout(JAVA_INT.withName("value"));
        var row = MemoryLayout.sequenceLayout(5, cell);
        var layout = MemoryLayout.structLayout(MemoryLayout.sequenceLayout(3, row).withName("rows"));
        var segmentView = SegmentView.builder(Grid.class, layout)
                .withView("cell", SegmentView.of(Bar.class, cell),
                        groupElement("rows"), sequenceElement(), sequenceElement(0, 2))
                .build();
        assertTrue(segmentView.toString().contains("cell(int, long)"));
        assertTrue(segmentView.toString().contains("cell(long, long)"));
        try (Arena arena = Arena.ofConfined()) {
            var segment = arena.allocate(layout);
            Grid grid = segmentView.bind(segment);
            grid.cell(1, 2L).value(42);
            assertEquals(42, grid.cell(1L, 2L).value());
            assertEquals(42, segment.getAtIndex(JAVA_INT, 9));
            assertEquals(0, grid.cell(2, 1L).value());
            assertThrows(IndexOutOfBoundsException.class, () -> grid.cell(-1, 0));
            assertThrows(IndexOutOfBoundsException.class, () -> grid.cell(3L, 0));
            assertThrows(IndexOutOfBoundsException.class, () -> grid.cell(0, -1L));
            assertThrows(IndexOutOfBoundsException.class, () -> grid.cell(0, 3L));
        }
    }

    @Test
    void longIndexBeyondIntegerRange() {
        interface Empty {}
        interface Elements {
            Empty element(long index);
        }
        long count = (long) Integer.MAX_VALUE + 2;
        var empty = MemoryLayout.structLayout();
        var layout = MemoryLayout.sequenceLayout(count, empty);
        var segmentView = SegmentView.builder(Elements.class, layout)
                .withView("element", SegmentView.of(Empty.class, empty), sequenceElement())
                .build();
        Elements elements = segmentView.bind(MemorySegment.NULL);
        assertNotNull(elements.element(count - 1));
        assertThrows(IndexOutOfBoundsException.class, () -> elements.element(count));
    }

    @Test
    void incompatibleViewOverloadsFailAtBuild() {
        interface MixedArity {
            Bar cell();
            Bar cell(int index);
        }
        interface MixedReturn {
            Bar cell(int index);
            ReadOnlyBar cell(long index);
        }
        interface UnsupportedIndex {
            Bar cell(Integer index);
        }
        var cell = MemoryLayout.structLayout(JAVA_INT.withName("value"));
        var barView = SegmentView.of(Bar.class, cell);
        var layout = MemoryLayout.sequenceLayout(2, cell);
        for (Class<?> type : new Class<?>[] { MixedArity.class, MixedReturn.class, UnsupportedIndex.class }) {
            assertThrows(IllegalArgumentException.class, () -> SegmentView.builder(type, layout)
                    .withView("cell", barView, sequenceElement()).build());
        }
    }

    @Test
    void offsetViewAliasesBackingMemory() {
        PathElement[] path = { groupElement("values"), sequenceElement(1) };
        var builder = SegmentView.builder(Point.class, LAYOUT)
                .withImplicitMappings()
                .withAccessors("middle", path);
        path[1] = sequenceElement(0);
        var segmentView = builder.build();
        builder.withGetter("middle", path);

        long offset = LAYOUT.byteSize();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment segment = arena.allocate(2 * offset, LAYOUT.byteAlignment());
            Point point = segmentView.bind(segment, offset);
            Point alias = segmentView.bind(segment, offset);
            point.x(7);
            assertEquals(14, point.twiceX());
            assertEquals(7, alias.x());
            assertEquals(0, segmentView.bind(segment).x());
            assertEquals(7, segment.get(JAVA_INT, offset));

            point.middle(29);
            assertEquals(29, alias.values().getAtIndex(JAVA_INT, 1));
            point.values().setAtIndex(JAVA_INT, 1, 31);
            assertEquals(31, point.middle());
            assertEquals(0, point.values().getAtIndex(JAVA_INT, 0));

            MemorySegment target = arena.allocate(JAVA_INT);
            point.address(target);
            assertEquals(target.address(), alias.address().address());

            assertEquals(point, point);
            assertNotEquals(point, segmentView.bind(segment));
            assertEquals(System.identityHashCode(point), point.hashCode());
            assertThrows(IndexOutOfBoundsException.class, () -> segmentView.bind(segment, offset + 1));
            assertThrows(IllegalArgumentException.class, () -> segmentView.bind(segment, 1));

            Point readOnly = segmentView.bind(segment.asReadOnly(), offset);
            assertEquals(7, readOnly.x());
            assertTrue(readOnly.values().isReadOnly());
            assertThrows(IllegalArgumentException.class, () -> readOnly.x(1));
        }
    }

    @Test
    void rootValueAccessAndLifetime() {
        var segmentView = SegmentView.builder(Value.class, JAVA_INT)
                .withGetter("value")
                .withSetter("value")
                .build();
        Value view;
        try (Arena arena = Arena.ofConfined()) {
            view = segmentView.bind(arena.allocate(JAVA_INT));
            view.value(42);
            assertEquals(42, view.value());
        }
        assertThrows(IllegalStateException.class, view::value);
    }

    @Test
    void aggregateGetterSharesClosedScope() {
        var segmentView = SegmentView.builder(Point.class, LAYOUT)
                .withImplicitMappings()
                .withAccessors("middle", groupElement("values"), sequenceElement(1))
                .build();
        Point view;
        MemorySegment segment;
        try (Arena arena = Arena.ofConfined()) {
            segment = arena.allocate(LAYOUT);
            view = segmentView.bind(segment);
        }
        MemorySegment slice = view.values();
        assertEquals(segment.scope(), slice.scope());
        assertFalse(slice.scope().isAlive());
        assertThrows(IllegalStateException.class, () -> slice.getAtIndex(JAVA_INT, 0));
    }

    @Test
    void duplicateMemberNamesRequireAnExplicitPath() {
        var layout = MemoryLayout.structLayout(JAVA_INT.withName("value"), JAVA_INT.withName("value"));
        assertThrows(IllegalArgumentException.class, () -> SegmentView.of(Value.class, layout));
        var segmentView = SegmentView.builder(Value.class, layout)
                .withAccessors("value", groupElement(1))
                .build();

        try (Arena arena = Arena.ofConfined()) {
            MemorySegment segment = arena.allocate(layout);
            Value view = segmentView.bind(segment);
            view.value(42);
            assertEquals(42, view.value());
            assertEquals(0, segment.getAtIndex(JAVA_INT, 0));
            assertEquals(42, segment.getAtIndex(JAVA_INT, 1));
        }
    }

    @Test
    void nestedViewsProjectDifferentRegions() {
        var barLayout = MemoryLayout.structLayout(JAVA_INT.withName("value")).withName("bar");
        var fooLayout = MemoryLayout.structLayout(barLayout.withName("left"), barLayout.withName("right"));
        var barView = SegmentView.of(Bar.class, barLayout);
        var fooView = SegmentView.builder(Foo.class, fooLayout)
                .withView("left", barView, groupElement("left"))
                .withView("right", barView, groupElement("right"))
                .build();

        long offset = fooLayout.byteSize();
        Foo foo;
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment segment = arena.allocate(2 * offset, fooLayout.byteAlignment());
            foo = fooView.bind(segment, offset);
            Bar left = foo.left();
            Bar right = foo.right();
            left.value(10);
            right.value(20);
            assertEquals(10, left.value());
            assertEquals(20, right.value());
            assertEquals(10, segment.get(JAVA_INT, offset));
            assertEquals(20, segment.get(JAVA_INT, offset + barLayout.byteSize()));
            assertEquals(0, fooView.bind(segment).left().value());

            segment.set(JAVA_INT, offset + barLayout.byteSize(), 30);
            Bar rightAlias = foo.right();
            assertEquals(30, right.value());
            assertEquals(30, rightAlias.value());
            Bar readOnly = fooView.bind(segment.asReadOnly(), offset).right();
            assertEquals(30, readOnly.value());
            assertThrows(IllegalArgumentException.class, () -> readOnly.value(40));
        }
        Bar closed = foo.right();
        assertThrows(IllegalStateException.class, closed::value);
    }

    @Test
    void nestedViewsValidateGetterTypeAndLayout() {
        var barLayout = MemoryLayout.structLayout(JAVA_INT.withName("value"));
        var fooLayout = MemoryLayout.structLayout(barLayout.withName("left"), barLayout.withName("right"));
        var barView = SegmentView.of(Bar.class, barLayout);
        var wrongType = SegmentView.of(Value.class, barLayout);
        var wrongLayout = SegmentView.builder(Bar.class, MemoryLayout.structLayout(JAVA_INT.withName("other")))
                .withAccessors("value", groupElement("other"))
                .build();

        assertThrows(IllegalArgumentException.class, () -> SegmentView.builder(Foo.class, fooLayout)
                .withView("left", wrongType, groupElement("left"))
                .withView("right", barView, groupElement("right"))
                .build());
        assertThrows(IllegalArgumentException.class, () -> SegmentView.builder(Foo.class, fooLayout)
                .withView("left", wrongLayout, groupElement("left"))
                .withView("right", barView, groupElement("right"))
                .build());
    }

    @Test
    void nestedViewBindsInheritedCovariantGetters() {
        var barLayout = MemoryLayout.structLayout(JAVA_INT.withName("value"));
        var fooLayout = MemoryLayout.structLayout(barLayout.withName("child"));
        var barView = SegmentView.of(Bar.class, barLayout);
        var segmentView = SegmentView.builder(CovariantFoo.class, fooLayout)
                .withView("child", barView, groupElement("child"))
                .build();

        try (Arena arena = Arena.ofConfined()) {
            CovariantFoo view = segmentView.bind(arena.allocate(fooLayout));
            BroadFoo broad = view;
            NarrowFoo narrow = view;
            narrow.child().value(42);
            assertEquals(42, broad.child().value());
            assertEquals(42, view.child().value());
        }

        var broadView = SegmentView.of(ReadOnlyBar.class, barLayout);
        assertThrows(IllegalArgumentException.class, () -> SegmentView.builder(CovariantFoo.class, fooLayout)
                .withView("child", broadView, groupElement("child"))
                .build());
        assertEquals("SegmentView[type=" + CovariantFoo.class.getTypeName() + ", layout=" + fooLayout +
                ", bindings={child() -> groupElement(\"child\") -> " + Bar.class.getTypeName() + "}]",
                segmentView.toString());
    }

    @Test
    void segmentViewToStringShowsResolvedBindingsInStableOrder() {
        var barLayout = MemoryLayout.structLayout(JAVA_INT.withName("value"));
        var fooLayout = MemoryLayout.structLayout(barLayout.withName("left"), barLayout.withName("right"));
        var barView = SegmentView.of(Bar.class, barLayout);
        var forward = SegmentView.builder(Foo.class, fooLayout)
                .withView("left", barView, groupElement("left"))
                .withView("right", barView, groupElement(1))
                .build();
        var reverse = SegmentView.builder(Foo.class, fooLayout)
                .withView("right", barView, groupElement(1))
                .withView("left", barView, groupElement("left"))
                .build();

        assertEquals("SegmentView[type=" + Foo.class.getTypeName() + ", layout=" + fooLayout +
                ", bindings={left() -> groupElement(\"left\") -> " + Bar.class.getTypeName() +
                ", right() -> groupElement(1) -> " + Bar.class.getTypeName() + "}]", forward.toString());
        assertEquals(forward.toString(), reverse.toString());
        assertEquals("SegmentView[type=" + Bar.class.getTypeName() + ", layout=" + barLayout +
                ", bindings={value() -> groupElement(\"value\"), value(int) -> groupElement(\"value\")}]",
                barView.toString());
    }

    @Test
    void invalidBindingsFailAtBuild() {
        assertThrows(IllegalArgumentException.class,
                () -> SegmentView.of(Value.class, LAYOUT));
        assertThrows(IllegalArgumentException.class, () -> SegmentView.builder(Value.class, LAYOUT)
                .withGetter("value", groupElement("values"), sequenceElement())
                .withSetter("value", groupElement("x"))
                .build());
        assertThrows(IllegalArgumentException.class, () -> SegmentView.builder(Value.class, LAYOUT)
                .withGetter("value", groupElement("address"))
                .withSetter("value", groupElement("x"))
                .build());
        assertThrows(IllegalArgumentException.class, () -> SegmentView.builder(AmbiguousSetter.class, LAYOUT)
                .withSetter("value", groupElement("x"))
                .build());
        assertThrows(IllegalArgumentException.class, () -> SegmentView.builder(Value.class, LAYOUT)
                .withGetter("missing", groupElement("x"))
                .build());
        assertThrows(IllegalArgumentException.class, () -> SegmentView.builder(HasX.class, LAYOUT)
                .withAccessors("x", groupElement("x"))
                .build());
    }
}
