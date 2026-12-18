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

package java.lang.foreign;

import java.lang.foreign.MemoryLayout.PathElement;
import java.lang.invoke.VarHandle;
import java.util.stream.Stream;

import jdk.internal.foreign.SegmentViewImpl;

/**
 * A reusable mapping between a view interface and a memory layout.
 * 
 * {@linkplain #bind(MemorySegment) Binding} a segment view to a memory
 * segment produces a <em>view instance</em> of the interface. Its accessors
 * operate directly on the backing memory.
 *
 * <h2 id="creating">Creating segment views</h2>
 * Use {@link #of(Class, MemoryLayout)} to infer all accessor bindings by name,
 * or {@link #builder(Class, MemoryLayout)} to configure individual bindings.
 * A segment view can be bound to different segments or to different
 * {@linkplain #bind(MemorySegment, long) byte offsets} in the same segment.
 *
 * <p>For frequently used mappings, build the segment view once and reuse
 * it across bindings. This avoids repeating accessor validation and layout
 * path resolution. The examples store the layout and segment view in
 * interface fields, which are implicitly {@code static final}. Keeping these
 * references in {@code static final} fields can also help the JIT compiler
 * optimize their use.
 *
 * <p>Map a point to a struct whose member names match the accessor names.
 * Writing through the view updates the backing segment directly.</p>
 * {@snippet :
 * interface Point {
 *     int x();
 *     void x(int value);
 *     int y();
 *     void y(int value);
 *
 *     StructLayout LAYOUT = MemoryLayout.structLayout(
 *             ValueLayout.JAVA_INT.withName("x"),
 *             ValueLayout.JAVA_INT.withName("y"));
 *
 *     SegmentView<Point> VIEW = SegmentView.of(Point.class, LAYOUT);
 * }
 *
 * try (var arena = Arena.ofConfined()) {
 *     var segment = arena.allocate(Point.LAYOUT);
 *     var point = Point.VIEW.bind(segment);
 *     point.x(3);
 *     point.y(4);
 *     System.out.println(segment.get(ValueLayout.JAVA_INT, 0)); // prints 3
 * }
 * }
 *
 * <p>Use {@link #stream(MemorySegment)} to traverse consecutive points
 * with the same mapping. Each pair of integers represents one point.</p>
 * {@snippet :
 * var points = MemorySegment.ofArray(new int[] { 3, 4, 5, 12 });
 * int sum = Point.VIEW.stream(points).mapToInt(Point::x).sum();
 * System.out.println(sum); // prints 8
 * }
 *
 * <h2 id="interfaces">View interfaces and accessor methods</h2>
 * The view interface must be a non-sealed, non-hidden interface. Each
 * abstract instance method is a getter or a setter, except for declarations
 * of {@link Object#equals(Object) equals}, {@link Object#hashCode() hashCode}
 * and {@link Object#toString() toString}. View instances use identity equality
 * and identity hashing. Their {@code toString()} returns a diagnostic string
 * whose format is unspecified. Default methods execute their interface
 * implementations. Static and private methods do not participate in binding.
 *
 * <p>A getter takes zero or more indices and returns a value, a segment
 * slice or a nested view instance. A setter takes zero or more indices
 * followed by the value to store and returns {@code void}. For a value
 * layout, the getter's most specific return type and the setter's final
 * parameter type must match the layout's {@link ValueLayout#carrier() carrier}
 * exactly.
 *
 * <p>An abstract getter whose declared return type contains a type variable
 * must be redeclared with a concrete return type in the view interface.
 * For example, if {@code Indexed<T>} declares {@code T get(long index)},
 * a view interface extending {@code Indexed<Point>} must redeclare
 * {@code Point get(long index)}. For each distinct parameter signature,
 * the most specific inherited getter return type after erasure must match
 * the type supplied by the binding. All declared
 * instance method return types must be accessible to the view implementation.
 *
 * <h2 id="bindings">Implicit and explicit bindings</h2>
 * A binding associates accessors with a layout path. The builder requires
 * explicit paths for all accessors unless {@link Builder#withImplicitMappings()}
 * is enabled. With implicit mapping, an accessor without an explicit path
 * is mapped by name as in {@link #of(Class, MemoryLayout)}. The method
 * name must match exactly one member of the root group layout. For each
 * index, the builder appends a {@link PathElement#sequenceElement() sequence
 * element} to that member's path. If multiple members have the same name,
 * use {@link PathElement#groupElement(long)} to select one by position.
 *
 * <p>An explicit path starts at the root layout. An empty path selects the
 * root itself. For instance, an accessor for a root sequence can select
 * a fixed element by position. Paths cannot contain dereference elements.
 *
 * <p>Bind both accessors to a fixed sequence index. A byte offset selects
 * the row the view is bound to, and the same segment view can be reused for each row.</p>
 * {@snippet :
 * interface Row {
 *     int second();
 *     void second(int value);
 *
 *     SequenceLayout LAYOUT = MemoryLayout.sequenceLayout(3, ValueLayout.JAVA_INT);
 *
 *     SegmentView<Row> VIEW = SegmentView.builder(Row.class, LAYOUT)
 *             .withAccessors("second", PathElement.sequenceElement(1))
 *             .build();
 * }
 *
 * try (var arena = Arena.ofConfined()) {
 *     var segment = arena.allocate(MemoryLayout.sequenceLayout(2, Row.LAYOUT));
 *     var firstRow = Row.VIEW.bind(segment);
 *     var secondRow = Row.VIEW.bind(segment, Row.LAYOUT.byteSize());
 *     firstRow.second(10);
 *     secondRow.second(20);
 *     System.out.println(firstRow.second());  // prints 10
 *     System.out.println(secondRow.second()); // prints 20
 * }
 * }
 *
 * <h2 id="indices">Indexed accessors</h2>
 * Each index is an {@code int} or {@code long} and corresponds to one
 * open sequence element in path order. An out-of-bounds index causes
 * {@link IndexOutOfBoundsException}. Accessors are grouped by method name,
 * getter or setter, and number of indices. Overloads differing only in the
 * width of each index share a binding.
 *
 * <p>Bind indexed accessors to a root sequence. The last argument of the
 * setter supplies the value stored at the given index.</p>
 * {@snippet :
 * interface IntArray {
 *     int value(long index);
 *     void value(long index, int value);
 *
 *     SequenceLayout LAYOUT = MemoryLayout.sequenceLayout(100, ValueLayout.JAVA_INT);
 *
 *     SegmentView<IntArray> VIEW = SegmentView.builder(IntArray.class, LAYOUT)
 *             .withAccessors("value", PathElement.sequenceElement())
 *             .build();
 * }
 *
 * try (var arena = Arena.ofConfined()) {
 *     var array = IntArray.VIEW.bind(arena.allocate(IntArray.LAYOUT));
 *     array.value(42, 100);
 *     System.out.println(array.value(42)); // prints 100
 * }
 * }
 *
 * <p>For a named sequence member, implicit mapping adds one open sequence
 * element per index. The zero-argument getter returns the entire matrix
 * as a slice, while the two-index accessors read and write individual cells.
 * Specifying an index count of two limits the acquire and release modes to
 * the cell accessors. Omitting the count for the getter would also select
 * the slice getter, which does not support access modes.</p>
 * {@snippet :
 * interface Matrix {
 *     MemorySegment cells();
 *     double cells(int row, long column);
 *     void cells(int row, long column, double value);
 *
 *     SequenceLayout ROW = MemoryLayout.sequenceLayout(5, ValueLayout.JAVA_DOUBLE);
 *     StructLayout LAYOUT = MemoryLayout.structLayout(
 *             MemoryLayout.sequenceLayout(3, ROW).withName("cells"));
 *
 *     SegmentView<Matrix> VIEW = SegmentView.builder(Matrix.class, LAYOUT)
 *             .withImplicitMappings()
 *             .withGetterMode("cells", VarHandle.AccessMode.GET_ACQUIRE, 2)
 *             .withSetterMode("cells", VarHandle.AccessMode.SET_RELEASE, 2)
 *             .build();
 * }
 *
 * try (var arena = Arena.ofConfined()) {
 *     var matrix = Matrix.VIEW.bind(arena.allocate(Matrix.LAYOUT));
 *     matrix.cells(1, 4, 2.5);
 *     System.out.println(matrix.cells(1, 4)); // prints 2.5
 *     System.out.println(matrix.cells().getAtIndex(ValueLayout.JAVA_DOUBLE, 9)); // prints 2.5
 * }
 * }
 *
 * <h2 id="nested">Nested views</h2>
 * Use {@link Builder#withView(SegmentView)} to register a child segment view
 * for getters returning its interface type. Enable {@link Builder#withImplicitMappings()}
 * to infer paths from getter names and indices, or use
 * {@link Builder#withGetter(String, PathElement...)} to specify a path. Use
 * {@link Builder#withView(String, SegmentView, PathElement...)} to specify
 * both the child and the path for a particular getter. Each invocation
 * returns a view instance backed by the selected region. Changes to that
 * region are visible through both the parent and child views.
 *
 * <p>Map a line with two point members, {@code begin} and {@code end}.
 * Both getters reuse the same point mapping and select different slices of
 * the line's backing segment.</p>
 * {@snippet :
 * interface Point {
 *     int x();
 *     void x(int value);
 *     int y();
 *     void y(int value);
 *
 *     StructLayout LAYOUT = MemoryLayout.structLayout(
 *             ValueLayout.JAVA_INT.withName("x"),
 *             ValueLayout.JAVA_INT.withName("y"));
 *
 *     SegmentView<Point> VIEW = SegmentView.of(Point.class, LAYOUT);
 * }
 *
 * interface Line {
 *     Point begin();
 *     Point end();
 *
 *     StructLayout LAYOUT = MemoryLayout.structLayout(
 *             Point.LAYOUT.withName("begin"),
 *             Point.LAYOUT.withName("end"));
 *
 *     SegmentView<Line> VIEW = SegmentView.builder(Line.class, LAYOUT)
 *             .withView(Point.VIEW)
 *             .withImplicitMappings()
 *             .build();
 * }
 *
 * try (var arena = Arena.ofConfined()) {
 *     var line = Line.VIEW.bind(arena.allocate(Line.LAYOUT));
 *     var begin = line.begin();
 *     var end = line.end();
 *     begin.x(1);
 *     begin.y(2);
 *     end.x(3);
 *     end.y(4);
 *     System.out.printf("(%d, %d) to (%d, %d)%n",
 *             begin.x(), begin.y(), end.x(), end.y()); // prints (1, 2) to (3, 4)
 * }
 * }
 *
 * <p>For a root sequence, supply an explicit path for the indexed getter.
 * The registered point view still determines how to interpret each element.</p>
 * {@snippet :
 * interface Point {
 *     int x();
 *     void x(int value);
 *     int y();
 *     void y(int value);
 *
 *     StructLayout LAYOUT = MemoryLayout.structLayout(
 *             ValueLayout.JAVA_INT.withName("x"),
 *             ValueLayout.JAVA_INT.withName("y"));
 *
 *     SegmentView<Point> VIEW = SegmentView.of(Point.class, LAYOUT);
 * }
 *
 * interface Polynom {
 *     Point point(int index);
 *
 *     SequenceLayout LAYOUT = MemoryLayout.sequenceLayout(8, Point.LAYOUT);
 *
 *     SegmentView<Polynom> VIEW = SegmentView.builder(Polynom.class, LAYOUT)
 *             .withView(Point.VIEW)
 *             .withGetter("point", PathElement.sequenceElement())
 *             .build();
 * }
 *
 * try (var arena = Arena.ofConfined()) {
 *     var polynom = Polynom.VIEW.bind(arena.allocate(Polynom.LAYOUT));
 *     var first = polynom.point(0);
 *     first.x(3);
 *     polynom.point(1).x(7);
 *     System.out.println(polynom.point(0).x()); // prints 3
 *     System.out.println(polynom.point(1).x()); // prints 7
 * }
 * }
 *
 * <p>Using the same point layout and mapping, map a grid of points. The
 * first open sequence element selects a row and the second selects a
 * column within that row.</p>
 * {@snippet :
 * interface Grid {
 *     Point point(int row, long column);
 *
 *     SequenceLayout LAYOUT = MemoryLayout.sequenceLayout(3,
 *             MemoryLayout.sequenceLayout(5, Point.LAYOUT));
 *
 *     SegmentView<Grid> VIEW = SegmentView.builder(Grid.class, LAYOUT)
 *             .withView("point", Point.VIEW,
 *                     PathElement.sequenceElement(), PathElement.sequenceElement())
 *             .build();
 * }
 *
 * try (var arena = Arena.ofConfined()) {
 *     var grid = Grid.VIEW.bind(arena.allocate(Grid.LAYOUT));
 *     grid.point(1, 4L).x(42);
 *     System.out.println(grid.point(1, 4L).x()); // prints 42
 * }
 * }
 *
 * <h2 id="access">Access characteristics</h2>
 * By default, value getters and setters have the semantics of plain
 * {@link java.lang.invoke.VarHandle#get(Object...) get} and
 * {@link java.lang.invoke.VarHandle#set(Object...) set} operations on the
 * {@linkplain MemoryLayout#varHandle(PathElement...) var handle} for the
 * bound path. They use the byte order of the selected value layout.
 * Use {@link Builder#withGetterMode(String, VarHandle.AccessMode, int...)} and
 * {@link Builder#withSetterMode(String, VarHandle.AccessMode, int...)} to configure
 * memory ordering independently of path selection. Modes other than plain
 * require a value layout whose alignment is at least its byte size.
 * Modes apply to individual values. They do not make a sequence of
 * accesses atomic or change the access modes of a nested view.
 *
 * <p>The memory ordering guarantees of a value accessor are those of the
 * corresponding {@link VarHandle} access mode. Sharing memory with external
 * devices or other processes may require additional platform-specific
 * synchronization.
 *
 * <h3 id="addresses">Addresses and inline slices</h3>
 * The selected layout determines what a {@link MemorySegment} getter returns.
 * <ul>
 * <li>For an {@link AddressLayout}, the getter reads the stored address and
 * returns a native segment with global scope. Its byte size is the size of
 * the {@linkplain AddressLayout#targetLayout() target layout}, or zero if
 * the address layout has no target layout. A setter stores the address of
 * the supplied native segment. Storing an address does not extend the
 * lifetime of the memory it points to.</li>
 * <li>For a {@link GroupLayout} or {@link SequenceLayout}, a zero-argument
 * getter returns a slice covering the inline member. It shares the backing
 * segment's scope and read-only state. Writes through the slice update
 * the member directly.</li>
 * </ul>
 *
 * <p>In the following example, {@code pointer()} reads an address, while
 * {@code bytes()} selects four bytes inside the same record.</p>
 * {@snippet :
 * interface RecordView {
 *     MemorySegment pointer();
 *     void pointer(MemorySegment value);
 *     MemorySegment bytes();
 *
 *     StructLayout LAYOUT = MemoryLayout.structLayout(
 *             ValueLayout.ADDRESS.withName("pointer"),
 *             MemoryLayout.sequenceLayout(4, ValueLayout.JAVA_BYTE).withName("bytes"));
 *
 *     SegmentView<RecordView> VIEW = SegmentView.of(RecordView.class, LAYOUT);
 * }
 *
 * try (var arena = Arena.ofConfined()) {
 *     var record = RecordView.VIEW.bind(arena.allocate(RecordView.LAYOUT));
 *     record.pointer(record.bytes());
 *     System.out.println(record.pointer().byteSize()); // prints 0
 *     System.out.println(record.bytes().byteSize());   // prints 4
 * }
 * }
 *
 * <h2 id="handoff">Publishing a message to another thread</h2>
 * <p>In this one-shot handoff, the shared arena allows both threads to access
 * the segment. The producer writes the payload before publishing it with a
 * release store to the initially zero flag. Once the consumer's acquire
 * load observes that store, it can read the payload with a plain getter.
 * The producer leaves the payload unchanged after publication. Reusing the
 * storage would require coordinating with the consumer.</p>
 * {@snippet :
 * interface Message {
 *     int payload();
 *     void payload(int value);
 *     int ready();
 *     void ready(int value);
 *
 *     StructLayout LAYOUT = MemoryLayout.structLayout(
 *             ValueLayout.JAVA_INT.withName("payload"),
 *             ValueLayout.JAVA_INT.withName("ready"));
 *
 *     SegmentView<Message> VIEW = SegmentView.builder(Message.class, LAYOUT)
 *             .withImplicitMappings()
 *             .withSetterMode("ready", VarHandle.AccessMode.SET_RELEASE)
 *             .withGetterMode("ready", VarHandle.AccessMode.GET_ACQUIRE)
 *             .build();
 * }
 *
 * try (var arena = Arena.ofShared()) {
 *     var message = Message.VIEW.bind(arena.allocate(Message.LAYOUT));
 *     var producer = Thread.ofPlatform().start(() -> {
 *         message.payload(42);
 *         message.ready(1);
 *     });
 *     while (message.ready() == 0) {
 *         Thread.onSpinWait();
 *     }
 *     System.out.println(message.payload()); // prints 42
 *     producer.join();
 * }
 * }
 *
 * <h2 id="lifetime">Lifetime and thread confinement</h2>
 * A segment view is immutable and thread-safe. Multiple threads can bind
 * the same segment view independently. Access through a view instance is
 * governed by its backing segment. Plain value accessors provide no
 * synchronization between threads.
 *
 * <p>Reading or writing a value, including an address, requires a
 * {@linkplain MemorySegment.Scope#isAlive() live scope} and a segment
 * {@linkplain MemorySegment#isAccessibleBy(Thread) accessible} to the
 * calling thread. Access after scope closure throws {@link IllegalStateException}.
 * Access from a thread that cannot access the segment throws
 * {@link WrongThreadException}. Writing to a
 * {@linkplain MemorySegment#isReadOnly() read-only segment} throws
 * {@link IllegalArgumentException}.
 *
 * <p>Binding a segment or obtaining an inline slice or nested view instance
 * does not access the contents of the segment. These operations can succeed
 * after scope closure. Subsequent memory access through the resulting slice
 * or view instance is subject to the same checks.
 *
 * @param <T> the view interface type
 * @since 29
 */
public sealed interface SegmentView<T> permits SegmentViewImpl {
    /**
     * Returns a segment view with all accessor bindings inferred by name.
     * Equivalent to {@code SegmentView.builder(type, layout).withImplicitMappings().build()}.
     *
     * @param type the view interface
     * @param layout the layout of a view
     * @param <T> the view interface type
     * @return the segment view
     * @throws IllegalArgumentException if the type is not an interface, is
     *         sealed or hidden, or the inferred bindings fail validation
     * @see Builder#build()
     */
    static <T> SegmentView<T> of(Class<T> type, MemoryLayout layout) {
        return builder(type, layout).withImplicitMappings().build();
    }

    /**
     * Returns a builder for the given interface and layout.
     * By default, each accessor requires an explicit path. Use
     * {@link Builder#withImplicitMappings()} to infer missing paths by name.
     *
     * @param type the view interface
     * @param layout the layout of a view
     * @param <T> the view interface type
     * @return the builder
     * @throws IllegalArgumentException if the type is not an interface, or is
     *         sealed or hidden
     */
    static <T> Builder<T> builder(Class<T> type, MemoryLayout layout) {
        return SegmentViewImpl.builder(type, layout);
    }

    /**
     * {@return the interface implemented by view instances}
     */
    Class<T> type();

    /**
     * {@return the memory layout of a view instance}
     */
    MemoryLayout layout();

    /**
     * Binds this segment view to the start of the given segment.
     * Equivalent to {@code bind(segment, 0L)}.
     *
     * @param segment the backing segment
     * @return the view instance
     * @throws IndexOutOfBoundsException if the segment is smaller than the layout
     * @throws IllegalArgumentException if the segment is incompatible with the
     *         layout's alignment or the view interface cannot be implemented
     * @see #bind(MemorySegment, long)
     */
    default T bind(MemorySegment segment) {
        return bind(segment, 0L);
    }

    /**
     * Binds this segment view to the slice given by
     * {@code segment.asSlice(offset, layout())}. The view instance shares
     * the segment's scope and read-only state.
     *
     * @param segment the backing segment
     * @param offset the byte offset of the view in the segment
     * @return the view instance
     * @throws IndexOutOfBoundsException if the view falls outside the segment
     * @throws IllegalArgumentException if the view's starting address is incompatible
     *         with the layout's alignment or the view interface cannot be implemented
     */
    T bind(MemorySegment segment, long offset);

    /**
     * Returns a sequential stream of view instances over disjoint slices of
     * the given segment, in order of increasing byte offset. Each slice
     * covers the entire {@linkplain #layout() layout}, even if it is a
     * sequence layout. This is equivalent to
     * {@code segment.elements(layout()).map(this::bind)}.
     * <p>
     * View instances are created lazily and share the segment's scope and
     * read-only state. Closing the stream does not close the segment's arena.
     * <p>
     * Creating or traversing the stream does not, in itself, access the
     * contents of the segment. Memory accesses through the resulting view
     * instances are subject to the backing segment's
     * <a href="#lifetime">lifetime and thread-confinement checks</a>.
     * If the stream is made {@linkplain Stream#parallel() parallel}, the
     * segment must be accessible to every thread that reads or writes its contents.
     *
     * @param segment the backing segment
     * @return a sequential, ordered stream of view instances
     * @throws IllegalArgumentException if the layout has zero size, its size
     *         is not a multiple of its alignment, the segment is incompatible
     *         with that alignment, or the segment's size is not a multiple
     *         of the layout's size
     * @see MemorySegment#elements(MemoryLayout)
     */
    Stream<T> stream(MemorySegment segment);

    /**
     * {@return a description of the interface type, root layout and resolved
     * accessor bindings in a stable order}
     */
    @Override
    String toString();

    /**
     * A mutable builder for a segment view. Builders are intended for use
     * by a single thread. Changes to a builder do not affect segment views
     * that it has already built.
     * <p>
     * The number of open sequence elements in an explicit path selects the
     * overloads with that many indices. A setter's final value parameter
     * does not count as an index. Bindings for other index counts are
     * resolved independently. A later registration for the same name,
     * accessor kind and index count replaces the earlier binding.
     *
     * @param <T> the view interface type
     * @since 29
     */
    sealed interface Builder<T> permits SegmentViewImpl.BuilderImpl {
        /**
         * Enables name-based mapping for accessors without an explicit path.
         * At {@linkplain #build() build time}, each such accessor must match
         * exactly one member of the root group layout by name. The builder
         * appends one open sequence element to the path for each index.
         * <p>
         * Explicit paths take precedence regardless of call order. Calling
         * this method more than once has the same effect as calling it once.
         *
         * @return this builder
         */
        Builder<T> withImplicitMappings();

        /**
         * Sets the read mode for getters named {@code name} with the specified
         * index counts. Zero selects getters without indices.
         * Duplicate counts have no additional effect. Each count must match
         * a getter at {@link #build() build time}.
         * <p>
         * An empty array sets the default for all getters of this name.
         * A mode for a specific count takes precedence over the default
         * regardless of call order. A later call replaces only the default
         * or the individual counts it specifies.
         * <p>
         * Each selected getter must read a value layout supporting its
         * effective mode. Getters returning an inline slice or a nested
         * view do not support any access mode, including an explicit
         * {@link VarHandle.AccessMode#GET GET}. If such getters share a
         * name with value getters, specify only the index counts of the
         * value getters instead of setting a default for that name.
         * <p>
         * Modes apply to explicit and inferred paths.
         * This method does not supply a path or enable implicit mapping.
         *
         * @param name the getter name
         * @param mode the read mode
         * @param indexCounts the index counts, or none to set the default
         * @return this builder
         * @see <a href="SegmentView.html#access">Access characteristics</a>
         * @throws IllegalArgumentException if any index count is negative or
         *         the mode is not one of
         *         {@link VarHandle.AccessMode#GET GET} (the default),
         *         {@link VarHandle.AccessMode#GET_OPAQUE GET_OPAQUE},
         *         {@link VarHandle.AccessMode#GET_ACQUIRE GET_ACQUIRE} or
         *         {@link VarHandle.AccessMode#GET_VOLATILE GET_VOLATILE}
         */
        Builder<T> withGetterMode(String name, VarHandle.AccessMode mode, int... indexCounts);

        /**
         * Sets the write mode for setters named {@code name} with the specified
         * index counts. Zero selects setters without indices. The final value parameter
         * does not count as an index.
         * Duplicate counts have no additional effect. Each count must match
         * a setter at {@link #build() build time}.
         * <p>
         * An empty array sets the default for all setters of this name.
         * A mode for a specific count takes precedence over the default
         * regardless of call order. A later call replaces only the default
         * or the individual counts it specifies.
         * <p>
         * Each selected setter must write a value layout supporting its
         * effective mode. Modes apply to explicit and inferred paths.
         * This method does not supply a path or enable implicit mapping.
         *
         * @param name the setter name
         * @param mode the write mode
         * @param indexCounts the index counts, or none to set the default
         * @return this builder
         * @see <a href="SegmentView.html#access">Access characteristics</a>
         * @throws IllegalArgumentException if any index count is negative or
         *         the mode is not one of
         *         {@link VarHandle.AccessMode#SET SET} (the default),
         *         {@link VarHandle.AccessMode#SET_OPAQUE SET_OPAQUE},
         *         {@link VarHandle.AccessMode#SET_RELEASE SET_RELEASE} or
         *         {@link VarHandle.AccessMode#SET_VOLATILE SET_VOLATILE}
         */
        Builder<T> withSetterMode(String name, VarHandle.AccessMode mode, int... indexCounts);

        /**
         * Sets the layout path for a getter. An empty path selects the root layout.
         * This replaces any earlier explicit binding for the same getter name
         * and index count, including its explicit child view. The builder uses
         * the {@linkplain #withView(SegmentView) default child view} for the
         * getter's return type, if registered. To retain a specific child when
         * changing the path, use {@link #withView(String, SegmentView, PathElement...)}.
         *
         * @param name the getter's method name
         * @param path the layout path with one open sequence element per
         *        getter index and no dereference elements
         * @return this builder
         */
        Builder<T> withGetter(String name, PathElement... path);

        /**
         * Registers a default child view for getters whose most specific
         * return type after erasure is exactly {@code child.type()}. This
         * registration applies to both explicit and inferred paths. It does
         * not enable {@link #withImplicitMappings() implicit mapping}.
         * The selected layout must equal {@code child.layout()}
         * after removing the outer name from both layouts.
         * <p>
         * A registration replaces any previous default for the same type.
         * An explicit {@link #withView(String, SegmentView, PathElement...)
         * child binding} takes precedence regardless of registration order.
         * Registrations apply only to this builder. Unused registrations
         * are permitted.
         *
         * @param child the default child segment view for its interface type
         * @return this builder
         */
        Builder<T> withView(SegmentView<?> child);

        /**
         * Binds a getter to a nested view instance backed by the slice selected
         * by the path. This binding takes precedence over a default child view
         * registered by type. An empty path selects the root layout. Repeated calls
         * selecting the same region may return the same instance or distinct
         * instances that share the same memory.
         * The getter takes one {@code int} or {@code long} parameter for each
         * open sequence element in the path, in path order. A fixed path
         * requires a getter with no parameters. The getter throws
         * {@link IndexOutOfBoundsException} if any index is outside the bounds
         * of its corresponding sequence selection.
         * <p>
         * Overloads that differ only in the choice of {@code int} or
         * {@code long} for each index share this binding. Getters with a
         * different number of indices can use a separate path and child segment view.
         * <p>
         * At build time, the getter's return type must match the child segment view's
         * interface type. For each overload with inherited covariant declarations,
         * the most specific return type must match.
         * A public view interface requires public child interfaces.
         * The selected layout must equal the child segment view's layout after
         * dropping the name of each of those two layouts.
         *
         * @param name the getter's method name
         * @param child the child segment view
         * @param path the layout path to the child, with no dereference elements
         * @return this builder
         */
        Builder<T> withView(String name, SegmentView<?> child, PathElement... path);

        /**
         * Sets the layout path for a setter. An empty path selects the root layout.
         *
         * @param name the setter's method name
         * @param path the path to a value layout with one open sequence element
         *        per parameter preceding the value and no dereference elements
         * @return this builder
         */
        Builder<T> withSetter(String name, PathElement... path);

        /**
         * Sets one layout path for a getter and a setter with the same method
         * name and index count. Both must be present. An empty path selects
         * the root layout.
         *
         * @param name the method name shared by the getter and setter
         * @param path the path to a value layout with one open sequence element
         *        per index and no dereference elements
         * @return this builder
         */
        Builder<T> withAccessors(String name, PathElement... path);

        /**
         * Validates the bindings and returns a segment view.
         *
         * @return the segment view
         * @throws IllegalArgumentException if an accessor lacks an explicit path and implicit
         *         mapping is disabled, an abstract getter's generic return
         *         type cannot be resolved or contains a type variable,
         *         an accessor has an unsupported signature
         *         or incompatible layout, an inferred binding has no unique layout
         *         member, an explicit binding has no matching accessor or
         *         has incompatible overloads, a mode registration has no matching
         *         accessor for the name or a specified index count, an accessor
         *         does not support its effective mode, or an
         *         instance method's return type is inaccessible to the view implementation
         */
        SegmentView<T> build();
    }
}
