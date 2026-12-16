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

package java.util;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.ReflectiveAccessOnly;
import java.lang.invoke.VarHandle;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.Predicate;
import java.util.function.Supplier;

import jdk.internal.foreign.Utils;
import jdk.internal.javac.PreviewFeature;
import jdk.internal.reflect.CallerSensitive;
import jdk.internal.reflect.CallerSensitiveAdapter;
import jdk.internal.reflect.Reflection;
import jdk.internal.util.lazy.LazyFieldInitializerImpl;

/**
 * Factory methods for lazy suppliers, unmodifiable collections, and field initializers.
 * <p>
 * Creating a {@linkplain ##suppliers-and-collections lazy supplier or collection}
 * or a {@linkplain ##fields field initializer} does not invoke its computing function.
 * Instead, results are computed on demand.
 *
 * <h2 id="suppliers-and-collections">Suppliers and collections</h2>
 * Each returned supplier or collection manages its own storage.
 * <ul>
 * <li>A {@linkplain #ofSupplier(Supplier) lazy supplier} caches one result.</li>
 * <li>A {@linkplain #ofList(int, IntFunction) lazy list} caches one element per index.</li>
 * <li>A {@linkplain #ofMap(Set, Function) lazy map} caches one value per key.</li>
 * <li>A {@linkplain #ofSet(Set, Predicate) lazy set} caches one membership decision
 *     per candidate.</li>
 * </ul>
 * The <a href="doc-files/coll-reference.html#lazy-collections">collection reference</a>
 * describes how lazy collections and their views share cached results.
 * <p>
 * Here is an example where each {@code Component} caches its {@code Foo} in a lazy
 * supplier between calls:
 * {@snippet lang = java:
 * class Component {
 *
 *     private final Supplier<Foo> fooSupplier = Lazy.ofSupplier(Foo::new);
 *
 *     Foo foo() {
 *         return fooSupplier.get();
 *     }
 * }
 * }
 *
 * <h2 id="fields">Field initializers</h2>
 * A field initializer returned by {@link #ofField(Class, Class, String, Function)
 * ofField} reads a caller-owned field through its {@link FieldInitializer#get(Object)
 * get(receiver)} method, invoking the computing function on that receiver if necessary.
 * <p>
 * Each {@code Component} can instead cache its {@code Foo} directly in an
 * instance field. All instances share a single field initializer.
 * {@snippet lang = java:
 * class Component {
 *
 *     private static final Lazy.FieldInitializer<Component, Foo> FOO =
 *             Lazy.ofField(
 *                     Component.class, // Receiver type
 *                     Foo.class,       // Result type
 *                     "foo",           // Field name
 *                     _ -> new Foo()); // Computing function
 *
 *     @ReflectiveAccessOnly
 *     private Foo foo;
 *
 *     Foo foo() {
 *         return FOO.get(this);
 *     }
 * }
 * }
 * <p>
 * The field initializer examples show how to
 * {@linkplain FieldInitializer##field-composition follow one field to another},
 * {@linkplain FieldInitializer##field-array publish a fully initialized array}, and
 * {@linkplain FieldInitializer##field-matrix initialize matrix rows and cells on demand}.
 * <p>
 * For field access, publication, and synchronization rules, see
 * {@linkplain ##field-details Field initialization details}.
 *
 * <h2 id="policies">Computation modes</h2>
 * Each factory has an overload that accepts a computation {@linkplain Mode mode}.
 * By default, suppliers and collections use {@link Mode#INITIALIZATION} and
 * field initializers use {@link Mode#PUBLICATION}. In the examples above,
 * the supplier invokes the {@code Foo} constructor at most once per component.
 * With the field initializer, concurrent calls may construct several candidates
 * for the same component, but only the first one installed is cached.
 * <p>
 * Once a result is installed, all normally returning accesses requiring that
 * result use its installed value. In {@link Mode#NONE}, this guarantee relies
 * on the caller observing the {@linkplain ##thread-safety single-threaded access
 * requirement}.
 * <p>
 * The modes offer progressively stronger guarantees for each result.
 * {@link Mode#NONE} provides caching for single-threaded use.
 * {@link Mode#PUBLICATION} adds atomic installation and safe publication across
 * threads. {@link Mode#EXECUTION} also limits computation in that mode to one
 * thread at a time per result. {@link Mode#INITIALIZATION} additionally detects
 * recursive access and makes failure terminal, so the function is invoked at most once.
 * <table class="striped">
 * <caption>Mode behavior for a single cached result</caption>
 * <thead>
 * <tr><th scope="col">Mode</th>
 *     <th scope="col">Atomic installation</th>
 *     <th scope="col">Safe publication</th>
 *     <th scope="col">Serialized computation</th>
 *     <th scope="col">{@linkplain ##failures Permanent failures}</th>
 *     <th scope="col">{@linkplain ##recursion Recursion detection}</th>
 *     <th scope="col"><a href="#fields">Supports {@code ofField}</a></th></tr>
 * </thead>
 * <tbody>
 * <tr><th scope="row">{@link Mode#NONE NONE}</th>
 *     <td>No</td>
 *     <td>No</td>
 *     <td>No</td>
 *     <td>No</td>
 *     <td>No</td>
 *     <td>Yes</td></tr>
 * <tr><th scope="row">{@link Mode#PUBLICATION PUBLICATION}</th>
 *     <td>Yes</td>
 *     <td>Yes</td>
 *     <td>No</td>
 *     <td>No</td>
 *     <td>No</td>
 *     <td>Yes</td></tr>
 * <tr><th scope="row">{@link Mode#EXECUTION EXECUTION}</th>
 *     <td>Yes</td>
 *     <td>Yes</td>
 *     <td>Yes</td>
 *     <td>No</td>
 *     <td>No</td>
 *     <td>Yes</td></tr>
 * <tr><th scope="row">{@link Mode#INITIALIZATION INITIALIZATION}</th>
 *     <td>Yes</td>
 *     <td>Yes</td>
 *     <td>Yes</td>
 *     <td>Yes</td>
 *     <td>Yes</td>
 *     <td>No</td></tr>
 * </tbody>
 * </table>
 * <ul>
 * <li>With {@link Mode#NONE}, accesses use plain reads and writes of the cached
 *     result. If a nested computation installs a value, a normally returning
 *     outer access uses that value.</li>
 * <li>With {@link Mode#PUBLICATION}, computations for the same result
 *     may overlap. Installation is atomic, and the first value installed wins.
 *     The computing function must tolerate repeated and concurrent execution
 *     and discarded candidates.
 *     A failed computation leaves the result available for retry unless another
 *     computation has installed a value.</li>
 * <li>With {@link Mode#EXECUTION}, the computing thread may recursively access
 *     the same result. Other threads using this mode wait to compute it.
 *     After a failure, a waiting or later access may retry while the result
 *     remains uninitialized.</li>
 * <li>With {@link Mode#INITIALIZATION}, the computing function is invoked
 *     at most once per result. Competing accesses wait for that computation and
 *     observe its installed value or recorded failure.</li>
 * </ul>
 *
 * <h2 id="thread-safety">Thread safety and memory effects</h2>
 * The computing function runs on the thread accessing the result.
 * With {@link Mode#NONE}, the caller must confine access to a supplier, or to
 * a collection and all its views, to a single thread. For a field, this
 * requirement applies to all accesses to that field on the same receiver,
 * including accesses through other initializers. Thread ownership is unchecked,
 * and this mode provides no cross-thread publication guarantee.
 * <p>
 * In the other modes, computations for different collection inputs may proceed
 * concurrently. In every mode a field initializer can be used concurrently
 * on distinct receivers. The computing function must support such calls.
 * <p>
 * In {@link Mode#PUBLICATION}, {@link Mode#EXECUTION}, and
 * {@link Mode#INITIALIZATION}, an installed value or recorded failure is
 * published with release effects and observed with acquire effects.
 * Actions in the publishing thread before it installs the outcome
 * {@linkplain java.util.concurrent##MemoryVisibility happen-before} actions in
 * another thread following an access that observes that outcome. This includes
 * an access that throws {@link NoSuchElementException} upon observing a recorded failure.
 * These guarantees apply separately to each result and do not impose a total order
 * on accesses to different results. Losing an installation race does not itself
 * publish the actions of the losing computation. Publishing a reference does not
 * make later mutations of the referenced object thread-safe.
 * <p>
 * The lazy computation machinery does not cancel computation, clear interruption
 * status, or throw {@link InterruptedException}. The computing function may itself
 * respond to interruption. With {@code INITIALIZATION} or {@code EXECUTION}, an indefinitely blocked
 * computation can indefinitely block competing accesses requiring the same result.
 * No timeout or cancellation operation is provided.
 *
 * <h2 id="failures">Failures</h2>
 * Suppliers, list elements, map values, and fields cannot have {@code null} as their computed
 * result. A {@code null} result is treated as a computation failure caused by
 * {@link NullPointerException}. A non-null holder such as {@link Optional} can
 * represent a logical {@code null}. Both {@code true} and {@code false} are valid
 * cached set-membership decisions.
 * <p>
 * With {@link Mode#INITIALIZATION}, the access whose computation fails
 * records the failure and throws {@link NoSuchElementException} with the original
 * throwable as its cause. Every other access observing that failure throws
 * {@code NoSuchElementException} with no cause and a message containing the
 * original throwable's class name.
 * <p>
 * With {@link Mode#NONE}, {@link Mode#PUBLICATION}, or {@link Mode#EXECUTION},
 * a throwable from the computing function propagates unchanged, and a
 * {@code null} result throws {@code NullPointerException} directly.
 * The failure is not cached. The failing
 * access still fails if another computation installs a value for the same result.
 * A normally returning access uses the installed value for that result. A field
 * initializer checks that value against its result type even if another initializer
 * installs it while the computing function is running.
 * While the result remains uninitialized, another access may retry. The
 * <a href="doc-files/coll-reference.html#lazy-collections-failures">collection
 * reference</a> describes how iterators and spliterators resume after a failed
 * computation.
 * <p>
 * For a supplier, list, or map, the computing function can return a value
 * representing either a successful result or a failure with a domain-specific
 * message. Returning such a failure value completes the computation normally,
 * so it can be cached in any mode.
 *
 * <h2 id="recursion">Recursive access</h2>
 * In {@link Mode#INITIALIZATION}, accessing an uninitialized result throws
 * {@link IllegalStateException} if the same thread is already computing that
 * result. For example, a list element may depend on
 * another element, but accessing the original element again, even through a view,
 * throws the exception. The computing function can catch the exception and return
 * a value. If it escapes, the failure is recorded.
 * <p>
 * With {@link Mode#NONE}, {@link Mode#PUBLICATION}, or {@link Mode#EXECUTION},
 * recursive access is unchecked and may recurse without bound. If a nested
 * computation installs a value, a normally returning outer access uses that
 * value. If the outer computation subsequently fails, its failure propagates
 * and the installed value remains available.
 *
 * <h2 id="dependencies">Dependencies</h2>
 * A computing function can depend on other lazy suppliers or collections, or return
 * a lazy collection to defer both its construction and computation of its contents.
 * Cyclic dependencies can cause recursive access or deadlock between threads waiting
 * for one another. Use during static initialization also follows the class
 * initialization rules in section {@jls 12.4} of <cite>The Java Language
 * Specification</cite>; cycles can cause initialization errors or deadlock.
 *
 * <h2 id="field-details">Field initialization details</h2>
 * A field initializer retains its computing function and can serve any number of
 * receivers. Callers must safely publish shared receivers and any preexisting values,
 * and access the managed field only through field initializers. The initializer
 * uses its own access semantics whether or not the field is declared {@code volatile}.
 * <p>
 * Initializers that select the same field declaration share its installed value
 * on each receiver, including when they select an inherited field through different
 * receiver types. Each initializer checks that value against its own result type.
 * In {@link Mode#EXECUTION} mode, computing threads synchronize on the receiver,
 * even when initializing different fields. An initializer using {@link Mode#PUBLICATION}
 * can race with an initializer using {@link Mode#EXECUTION} to install a value
 * in the same field. An {@code EXECUTION} initializer that observes an installed
 * value checks its type and returns it without computing.
 * The receiver's monitor is reentrant, so the computing thread can initialize
 * the same field through the same initializer or another initializer.
 *
 * <h2 id="performance">Performance</h2>
 * Only results cached by a lazy supplier, list, set, or map are eligible for
 * constant folding on account of their lazy initialization. For example, a JVM
 * implementation may fold a read from a {@code static final} lazy list at a
 * constant index once the element is installed. Such optimizations preserve the
 * {@linkplain ##thread-safety memory effects} of the access.
 * <p>
 * An initializer returned by {@link #ofField(Mode, Class, Class, String, Function)
 * ofField} reads the caller-owned field as an ordinary non-final field with the
 * access semantics of its mode, even when a {@code static final} field holds
 * the receiver. Callers that manage initialization and publication themselves
 * can use {@link VarHandle#getStableAcquire(Object...) getStableAcquire}
 * to enable constant folding of caller-owned fields that satisfy the
 * stable-read contract.
 *
 * <h2 id="miscellaneous">Miscellaneous</h2>
 * Each factory method in this class throws {@link NullPointerException} if any
 * of its reference arguments is {@code null}.
 *
 * @implSpec <p id="computing-function-retention">Each lazy supplier or collection
 *           returned by {@code ofSupplier}, {@code ofList}, {@code ofMap}, or
 *           {@code ofSet} strongly references its computing function
 *           until every result has either an installed value or a recorded failure.
 *           It then releases that reference. The function and captured objects may
 *           then be garbage collected if they are not otherwise strongly reachable.
 *           A lazy field initializer returned by {@code ofField} always references its
 *           computing function.</p>
 *
 * @see Supplier
 * @see List
 * @see Set
 * @see Map
 * @since 29
 */
@PreviewFeature(feature = PreviewFeature.Feature.LAZY_CONSTANTS)
public final class Lazy {

    // Suppresses default constructor, ensuring non-instantiability.
    private Lazy() { }

    /**
     * How a lazy supplier, collection, or field initializer coordinates computation and handles
     * failure for each independently cached result.
     *
     * @see Lazy##policies Computation modes
     * @see Lazy##failures Failures
     * @see Lazy##recursion Recursive access
     * @since 29
     */
    public enum Mode {

        /**
         * Cache the result using plain reads and writes for
         * {@linkplain Lazy##thread-safety single-threaded use}.
         * A failed computation propagates its exception and may be retried.
         * Recursive access is unchecked.
         */
        NONE,

        /**
         * Allow computations to race to install a value. Successful accesses
         * use the first value installed. A failed computation propagates its
         * exception and may be retried. Recursive access is unchecked.
         */
        PUBLICATION,

        /**
         * Allow one thread at a time to compute a given result in this mode.
         * Recursive access by the computing thread is unchecked. A failed
         * computation propagates its exception and may be retried while the
         * result remains uninitialized.
         */
        EXECUTION,

        /**
         * For suppliers and collections, invoke the computing function at most
         * once per result. Install the value or record the failure. A recursive
         * access to the same result by the computing thread throws
         * {@link IllegalStateException}.
         */
        INITIALIZATION

    }

    /**
     * {@return a new lazy supplier using {@link Mode#INITIALIZATION}}
     * Equivalent to {@link #ofSupplier(Mode, Supplier)
     * ofSupplier(Mode.INITIALIZATION, computingFunction)}.
     *
     * @param computingFunction the function computing a non-null result
     * @param <T> the result type
     * @since 29
     */
    public static <T> Supplier<T> ofSupplier(Supplier<? extends T> computingFunction) {
        return ofSupplier(Mode.INITIALIZATION, computingFunction);
    }

    /**
     * {@return a new supplier that lazily computes and caches a non-null result}
     * The returned supplier uses the specified {@linkplain ##policies computation mode} and follows
     * the shared {@linkplain ##failures failure} and
     * {@linkplain ##thread-safety thread-safety} contracts. Its {@link Supplier#get()}
     * method returns the installed result, computing it if necessary.
     * This method returns a new supplier even if {@code computingFunction} is itself
     * a supplier returned by an earlier invocation of a factory in this class.
     * With {@link Mode#INITIALIZATION} or {@link Mode#EXECUTION}, computation is coordinated
     * independently of the returned supplier's monitor. Holding that monitor
     * when calling {@code get()} does not by itself constitute recursive access.
     * <p>
     * A lazy supplier can defer creation of a component until it is first needed:
     * {@snippet lang = java:
     * import java.util.Lazy;
     * import java.util.function.Supplier;
     *
     * class Component {
     *
     *     private final Supplier<System.Logger> logger = Lazy.ofSupplier(
     *             () -> System.getLogger(Component.class.getName()));
     *
     *     void process() {
     *         logger.get().log(System.Logger.Level.INFO, "Process started");
     *     }
     * }
     * }
     *
     * @param mode the computation mode for the supplied result
     * @param computingFunction the function computing a non-null result
     * @param <T> the result type
     * @since 29
     */
    public static <T> Supplier<T> ofSupplier(Mode mode,
                                             Supplier<? extends T> computingFunction) {

        Objects.requireNonNull(mode);
        Objects.requireNonNull(computingFunction);
        if (mode == Mode.INITIALIZATION) {
            return new AtMostOnceSupplier<>(computingFunction);
        }
        var result = LazyCollections.ofLazyList(mode, 1, _ -> computingFunction.get());
        return () -> result.get(0);
    }

    /**
     * {@return a new lazily computed list of the provided {@code size} using
     * {@link Mode#INITIALIZATION}}
     * Equivalent to {@link #ofList(Mode, int, IntFunction)
     * ofList(Mode.INITIALIZATION, size, computingFunction)}.
     *
     * @param size the size of the returned list
     * @param computingFunction the function computing a non-null element for an index
     * @param <E> the element type
     * @throws IllegalArgumentException if {@code size} is negative
     * @since 29
     */
    public static <E> List<E> ofList(int size,
                                     IntFunction<? extends E> computingFunction) {
        return ofList(Mode.INITIALIZATION, size, computingFunction);
    }

    /**
     * {@return a new lazily computed list of the provided {@code size}}
     * The returned list is {@linkplain Collection##unmodifiable unmodifiable}.
     * Accessing an element, for example through {@link List#get(int)}, computes it
     * if necessary using the specified {@linkplain ##policies computation mode}.
     * Each index has its own independently computed and cached
     * non-null element.
     * <p>
     * The list follows the <a href="doc-files/coll-reference.html#lazy-collections">
     * shared specification for lazy collections</a>.
     * <p>
     * The elements of its {@link List#subList(int, int) subList} and
     * {@link List#reversed() reversed} views are also lazily computed and share the
     * corresponding cached results. The list and these views implement
     * {@link RandomAccess}. The list strongly references its initialized elements.
     * A logical {@code null} element can be represented by an {@link Optional} holder.
     * <p>
     * For example, this list creates at most three controllers, on demand:
     * {@snippet lang = java:
     * import java.util.Lazy;
     * import java.util.List;
     *
     * class Application {
     *     static final class OrderController { }
     *     private static final List<OrderController> ORDERS =
     *             Lazy.ofList(3, _ -> new OrderController());
     *
     *     static OrderController orders() {
     *         return ORDERS.get((int) (Thread.currentThread().threadId() % ORDERS.size()));
     *     }
     * }
     * }
     *
     * @param mode the computation mode for the list and its element computations
     * @param size the size of the returned list
     * @param computingFunction the function computing a non-null element for an index
     * @param <E> the element type
     * @throws IllegalArgumentException if {@code size} is negative
     * @since 29
     */
    public static <E> List<E> ofList(Mode mode,
                                     int size,
                                     IntFunction<? extends E> computingFunction) {

        Objects.requireNonNull(mode);
        Utils.checkNonNegativeArgument(size, "size");
        Objects.requireNonNull(computingFunction);
        return LazyCollections.ofLazyList(mode, size, computingFunction);
    }

    /**
     * {@return a new lazily computed map with the provided {@code keys} using
     * {@link Mode#INITIALIZATION}}
     * Equivalent to {@link #ofMap(Mode, Set, Function)
     * ofMap(Mode.INITIALIZATION, keys, computingFunction)}.
     *
     * @param keys the non-null keys of the returned map
     * @param computingFunction the function computing a non-null value for a key
     * @param <K> the key type
     * @param <V> the value type
     * @throws NullPointerException if {@code keys} contains a null element
     * @since 29
     */
    public static <K, V> Map<K, V> ofMap(Set<? extends K> keys,
                                         Function<? super K, ? extends V> computingFunction) {
        return ofMap(Mode.INITIALIZATION, keys, computingFunction);
    }

    /**
     * {@return a new lazily computed map with the provided {@code keys}}
     * The returned map is {@linkplain Collection##unmodifiable unmodifiable}.
     * The map computes and caches
     * a non-null value independently for each key. Accessing a value, for example
     * through {@link Map#get(Object)}, computes it if necessary. The computing function
     * receives the key stored at construction, even when a distinct but equal
     * object is used for lookup.
     * <p>
     * The map follows the <a href="doc-files/coll-reference.html#lazy-collections">
     * shared specification for lazy collections</a>.
     * <p>
     * The values exposed by its {@link Map#values() values} and
     * {@link Map#entrySet() entrySet} views are also lazily computed and share the
     * corresponding cached results. The map strongly references its initialized
     * values. A logical {@code null} value can be represented by an {@link Optional} holder.
     * <p>
     * The keys are copied at construction; subsequent modifications to {@code keys}
     * are not reflected in the returned map. The supplied set must use
     * {@link Object#equals(Object) equals} as its equivalence relation, or a comparison
     * consistent with {@code equals}; otherwise the behavior is unspecified.
     * <p>
     * For example, two threads can compute the same square root independently.
     * Both use the value that reaches the cache first:
     * {@snippet lang = java:
     * import java.util.Lazy;
     * import java.util.Map;
     * import java.util.Optional;
     * import java.util.Set;
     *
     * class Application {
     *
     *     private static final Map<Integer, Double> CACHE =
     *             Lazy.ofMap(Lazy.Mode.PUBLICATION, Set.of(0, 1, 3, 42, 97),
     *                     input -> Math.sqrt(input));
     *
     *     static Optional<Double> cachedSquareRoot(int input) {
     *         return Optional.ofNullable(CACHE.get(input));
     *     }
     * }
     * }
     *
     * @param mode the computation mode for the map and its value computations
     * @param keys the non-null keys of the returned map
     * @param computingFunction the function computing a non-null value for a key
     * @param <K> the key type
     * @param <V> the value type
     * @throws NullPointerException if {@code keys} contains a null element
     * @since 29
     */
    public static <K, V> Map<K, V> ofMap(Mode mode,
                                         Set<? extends K> keys,
                                         Function<? super K, ? extends V> computingFunction) {

        Objects.requireNonNull(mode);
        // Protect against TOC-TOU attacks; also checks keys and their elements for null.
        final Set<K> keyCopies = Set.copyOf(keys);
        Objects.requireNonNull(computingFunction);
        // Test the original set to retain the enum-key specialization.
        if (keys instanceof EnumSet<?> && !keyCopies.isEmpty()) {
            return LazyCollections.ofLazyMapWithEnumKeys(mode, keyCopies, computingFunction);
        } else {
            // A computed map is not Serializable, even when empty.
            return LazyCollections.ofLazyMap(mode, keyCopies, computingFunction);
        }
    }

    /**
     * {@return a new lazily computed set drawn from {@code elementCandidates}
     * using {@link Mode#INITIALIZATION}}
     * Equivalent to {@link #ofSet(Mode, Set, Predicate)
     * ofSet(Mode.INITIALIZATION, elementCandidates, computingFunction)}.
     *
     * @param elementCandidates the non-null candidates for membership
     * @param computingFunction the predicate computing a candidate's membership
     * @param <E> the element type
     * @throws NullPointerException if {@code elementCandidates} contains a null element
     * @since 29
     */
    public static <E> Set<E> ofSet(Set<? extends E> elementCandidates,
                                   Predicate<? super E> computingFunction) {
        return ofSet(Mode.INITIALIZATION, elementCandidates, computingFunction);
    }

    /**
     * {@return a new lazily computed set drawn from {@code elementCandidates}}
     * The returned set is {@linkplain Collection##unmodifiable unmodifiable}.
     * The set computes and caches a
     * membership decision independently for each candidate. Testing a candidate
     * with {@link Set#contains(Object)} computes its membership if necessary.
     * The predicate receives the candidate stored at construction, even when
     * a distinct but equal object is used to test membership.
     * A cached decision of {@code true} includes the candidate in the set,
     * while {@code false} excludes it. The decision remains cached for the
     * lifetime of the set.
     * <p>
     * The set follows the <a href="doc-files/coll-reference.html#lazy-collections">
     * shared specification for lazy collections</a>.
     * <p>
     * The candidates are copied at construction; subsequent modifications to
     * {@code elementCandidates} are not reflected in the returned set. The supplied
     * set must use {@link Object#equals(Object) equals} as its equivalence relation,
     * or a comparison consistent with {@code equals}; otherwise the behavior is unspecified.
     * <p>
     * For example, this set evaluates each option at most once:
     * {@snippet lang = java:
     * import java.util.EnumSet;
     * import java.util.Lazy;
     * import java.util.Locale;
     * import java.util.Set;
     *
     * class Application {
     *
     *     enum Option { VERBOSE, DRY_RUN, STRICT }
     *
     *     static final Set<Option> OPTIONS =
     *             Lazy.ofSet(EnumSet.allOf(Option.class),
     *                     option -> Boolean.getBoolean(option.name().toLowerCase(Locale.ROOT)));
     *
     *     static boolean dryRun() {
     *         return OPTIONS.contains(Option.DRY_RUN);
     *     }
     * }
     * }
     *
     * @param mode the computation mode for the set and its membership computations
     * @param elementCandidates the non-null candidates for membership
     * @param computingFunction the predicate computing a candidate's membership
     * @param <E> the element type
     * @throws NullPointerException if {@code elementCandidates} contains a null element
     * @since 29
     */
    public static <E> Set<E> ofSet(Mode mode,
                                   Set<? extends E> elementCandidates,
                                   Predicate<? super E> computingFunction) {

        Objects.requireNonNull(mode);
        Objects.requireNonNull(elementCandidates);
        Objects.requireNonNull(computingFunction);
        return LazyCollections.ofLazySet(mode, elementCandidates, computingFunction);
    }

    /**
     * {@return an initializer that lazily computes and installs the value of
     *          an instance field using {@link Mode#PUBLICATION}}
     * Equivalent to {@link #ofField(Mode, Class, Class, String, Function)
     * ofField(Mode.PUBLICATION, owner, resultType, fieldName, compute)}.
     * The caller must have access to the field and the receiver type, as
     * described in the explicit-mode overload.
     * The computing function must tolerate repeated and concurrent execution
     * and discarded candidates.
     *
     * @param owner the receiver type through which the field is selected
     * @param resultType the type token used to check successful results
     * @param fieldName the simple name of the field
     * @param compute the function that computes a candidate from the receiver
     * @param <T> the receiver type
     * @param <R> the result type
     * @throws IllegalCallerException if there is no caller frame
     * @throws IllegalArgumentException if the field is missing, inaccessible,
     *         static, final, null-restricted, improperly annotated, or incompatible
     *         with the result token, or if the name is invalid
     * @since 29
     */
    @CallerSensitive
    public static <T, R> FieldInitializer<T, R> ofField(Class<T> owner, Class<? super R> resultType,
                                                       String fieldName, Function<? super T, ? extends R> compute) {
        return ofField(owner, resultType, fieldName, compute, Reflection.getCallerClass());
    }

    /**
     * {@return an initializer that lazily computes and installs the value of
     *          an instance field}
     * The supported modes are {@link Mode#NONE}, {@link Mode#PUBLICATION}, and
     * {@link Mode#EXECUTION}.
     * The field's simple name and the receiver type select the nearest declaration
     * in that class or its superclasses. The field must be non-final and annotated
     * with {@link ReflectiveAccessOnly} to reserve its declaration. The immediate
     * caller must have access to the field and the receiver type. If access is
     * through a protected declaration in a different runtime package, the receiver
     * must also be an instance of the caller class or a subclass.
     * <p>
     * In {@link Mode#EXECUTION} mode, the initializer invokes the computing
     * function while holding the receiver's monitor. The computing function must
     * not call any overload of {@link Object#wait() Object.wait} on the receiver.
     * If it does, the behavior of that initialization is unspecified.
     * Field initialization itself does not signal completion on the receiver.
     * <p>
     * For a nullable reference field, {@code resultType} must be a reference type
     * assignable to or from the declared field type. For example, an {@code Object}
     * field can store an {@code Integer} result using {@code Integer.class}.
     * A parameterized result such as {@code Set<String>} can use {@code Set.class};
     * the token checks the erased type. A non-null candidate incompatible with
     * either the result type or the declared field type causes {@link ClassCastException}
     * before installation. If another initializer installs a value incompatible
     * with this initializer's token, {@link FieldInitializer#get(Object) get}
     * throws {@code ClassCastException} and leaves the installed value in place.
     * If the token represents a supertype of {@code R}, the caller must ensure
     * that every value this initializer can observe is usable as {@code R}.
     * <p>
     * In {@code PUBLICATION} or {@code EXECUTION} mode, if the initializer
     * fills an array before publishing it and its elements
     * are never written again after initialization, a reader that acquires the
     * array can use {@link VarHandle#getStable getStable} on its elements, as in
     * the {@linkplain FieldInitializer##field-array code-point array example}.
     * If an element is installed later by a successful {@link VarHandle#compareAndExchange
     * compareAndExchange}, a reader relying on that exchange for publication
     * can use {@link VarHandle#getStableAcquire getStableAcquire} on that element,
     * as in the {@linkplain FieldInitializer##field-matrix matrix example}.
     * <p>
     * For a primitive field, {@code resultType} must be the declared field type
     * or its wrapper class. The computing function must return an instance of
     * that wrapper class. A non-null result of any other type causes
     * {@link ClassCastException} before installation.
     * <p>
     * The field's default value denotes uninitialized storage. For a reference
     * field this is {@code null}. For a primitive field the reserved value is
     * {@code false} for {@code boolean}, zero for {@code byte}, {@code short},
     * {@code char}, {@code int}, and {@code long}, and positive zero for
     * {@code float} and {@code double}. Negative floating-point zero is a valid
     * result. If the computing function returns {@code null}, {@code get} throws
     * {@link NullPointerException}. If it returns the reserved value for a
     * primitive field, {@code get} throws {@link IllegalArgumentException}.
     * Computation and candidate validation failures propagate to the caller.
     * A subsequent access may retry while the field is uninitialized.
     * <p>
     * The returned initializer's {@code get} method throws {@link NullPointerException}
     * for a null receiver and {@link ClassCastException} for an incompatible receiver.
     * <p>
     * Here is an example where an initializer caches a successfully parsed integer in
     * each instance:
     * {@snippet lang = java:
     * import java.lang.invoke.ReflectiveAccessOnly;
     * import java.util.Lazy;
     *
     * class ParsedNumber {
     *
     *     private final String text;
     *
     *     @ReflectiveAccessOnly
     *     private Integer value;
     *
     *     private static final Lazy.FieldInitializer<ParsedNumber, Integer> VALUE =
     *             Lazy.ofField(
     *                     Lazy.Mode.PUBLICATION,         // Computation mode
     *                     ParsedNumber.class,            // Receiver type
     *                     Integer.class,                 // Result type
     *                     "value",                       // Field name
     *                     n -> Integer.valueOf(n.text)); // Computing function
     *
     *     ParsedNumber(String text) { this.text = text; }
     *
     *     int value() { return VALUE.get(this); }
     * }
     * }
     *
     * @param mode the computation mode for this initializer
     * @param owner the receiver type through which the field is selected
     * @param resultType the type token used to check successful results
     * @param fieldName the simple name of the field
     * @param compute the function that computes a candidate from the receiver
     * @param <T> the receiver type
     * @param <R> the result type
     * @throws IllegalCallerException if there is no caller frame
     * @throws IllegalArgumentException if the field is missing, inaccessible,
     *         static, final, null-restricted, improperly annotated, or incompatible
     *         with the result token; if the name is invalid; or if {@code mode} is
     *         {@link Mode#INITIALIZATION}
     * @see VarHandle#getStable(Object...)
     * @see VarHandle#getStableAcquire(Object...)
     * @since 29
     */
    @CallerSensitive
    public static <T, R> FieldInitializer<T, R> ofField(Mode mode, Class<T> owner,
                                                       Class<? super R> resultType, String fieldName,
                                                       Function<? super T, ? extends R> compute) {
        return ofField(mode, owner, resultType, fieldName, compute, Reflection.getCallerClass());
    }

    // Reflection and method handles look for a matching adapter for each overload
    // in the declaring class to pass the exact caller for protected access checks.
    @CallerSensitiveAdapter
    private static <T, R> FieldInitializer<T, R> ofField(Class<T> owner, Class<? super R> resultType,
                                                        String fieldName, Function<? super T, ? extends R> compute,
                                                        Class<?> caller) {
        return ofField(Mode.PUBLICATION, owner, resultType, fieldName, compute, caller);
    }

    @CallerSensitiveAdapter
    private static <T, R> FieldInitializer<T, R> ofField(Mode mode, Class<T> owner,
                                                        Class<? super R> resultType, String fieldName,
                                                        Function<? super T, ? extends R> compute, Class<?> caller) {
        return LazyFieldInitializerImpl.of(caller, mode, owner, resultType, fieldName, compute);
    }


    /**
     * Provides lazy access to a field on a receiver. Initializers returned by
     * {@link Lazy#ofField(Mode, Class, Class, String, Function) Lazy.ofField}
     * compute and install the field's value when needed. Reads through these
     * initializers have the {@linkplain Lazy##performance constant-folding
     * eligibility} of ordinary reads of the field with the same access semantics.
     * <p>
     * The functional method is {@link #get(Object) get}. A method reference
     * such as {@code initializer::get} can be used where a {@link Function} is expected.
     *
     * <h2 id="field-composition">Composing field initializers</h2>
     * Two field initializers can be composed using {@link #andThen(FieldInitializer) andThen}.
     * Creating the composed initializer does not invoke either stage. Its
     * {@link #get(Object) get} method passes the result returned by the first
     * stage to the second stage as its receiver. Each stage created by
     * {@link Lazy#ofField(Mode, Class, Class, String, Function) Lazy.ofField}
     * uses its own computation mode. If either stage throws, the exception
     * propagates to the caller. A failure in the first stage skips the second stage.
     * <p>
     * For example, a document can expose the title in its header:
     * {@snippet lang = java:
     * import java.lang.invoke.ReflectiveAccessOnly;
     * import java.util.Lazy;
     * import java.util.Lazy.FieldInitializer;
     *
     * abstract class Document {
     *
     *     @ReflectiveAccessOnly private Header header;
     *
     *     abstract Header parseHeader();
     *
     *     static abstract class Header {
     *         @ReflectiveAccessOnly private String title;
     *         abstract String decodeTitle();
     *     }
     *
     *     private static final FieldInitializer<Document, Header> HEADER = Lazy.ofField(
     *             Lazy.Mode.EXECUTION,    // Computation mode
     *             Document.class,         // Receiver type
     *             Header.class,           // Result type
     *             "header",               // Field name
     *             Document::parseHeader); // Computing function
     *
     *     private static final FieldInitializer<Header, String> TITLE = Lazy.ofField(
     *             Lazy.Mode.PUBLICATION,     // Computation mode
     *             Header.class,              // Receiver type
     *             String.class,              // Result type
     *             "title",                   // Field name
     *             Header::decodeTitle);      // Computing function
     *
     *     private static final FieldInitializer<Document, String> DOCUMENT_TITLE =
     *             HEADER.andThen(TITLE);
     *
     *     String title() { return DOCUMENT_TITLE.get(this); }
     * }
     * }
     * If decoding the title throws, the header remains installed. A later call to
     * {@code title()} can retry decoding on that same header without parsing the
     * document again.
     *
     * <h2 id="field-array">Lazily initializing an array</h2>
     * This example uses {@link Mode#EXECUTION}, and the {@linkplain ##field-matrix
     * matrix example} uses {@link Mode#PUBLICATION}. In both modes the initializer
     * returned by {@link Lazy#ofField(Mode, Class, Class, String, Function) Lazy.ofField}
     * publishes the array stored in the field with release effects.
     * A call to its {@link #get(Object) get} method that observes the array has
     * acquire effects.
     * <p>
     * The first call to {@code codePointAt} builds an array with one element per
     * Unicode code point in the string. The computing function fills the array
     * before the field initializer publishes it. Its elements are never written
     * again after initialization. Once {@code POINTS.get(this)} acquires the array,
     * {@code codePointAt} can read any element with {@link VarHandle#getStable getStable}
     * via an {@linkplain MethodHandles#arrayElementVarHandle(Class) array element handle}.
     * {@snippet lang = java:
     * import java.lang.invoke.MethodHandles;
     * import java.lang.invoke.ReflectiveAccessOnly;
     * import java.lang.invoke.VarHandle;
     * import java.util.Lazy;
     * import java.util.Objects;
     * import static java.lang.invoke.ReflectiveAccessOnly.Scope.DECLARATION_AND_ELEMENTS;
     *
     * class CodePoints {
     *
     *     private final String text;
     *
     *     @ReflectiveAccessOnly(DECLARATION_AND_ELEMENTS)
     *     private int[] points;
     *
     *     CodePoints(String text) {
     *         this.text = Objects.requireNonNull(text);
     *     }
     *
     *     private static final Lazy.FieldInitializer<CodePoints, int[]> POINTS = Lazy.ofField(
     *             Lazy.Mode.EXECUTION,                         // Computation mode
     *             CodePoints.class,                            // Receiver type
     *             int[].class,                                 // Result type
     *             "points",                                    // Field name
     *             cache -> cache.text.codePoints().toArray()); // Computing function
     *     private static final VarHandle ELEMENT = MethodHandles.arrayElementVarHandle(int[].class);
     *
     *     int codePointAt(int index) {
     *         int[] array = POINTS.get(this);
     *         return (int) ELEMENT.getStable(array, index);
     *     }
     * }
     * }
     *
     * <h2 id="field-matrix">Lazily initializing a matrix</h2>
     * An element installed after its array is published needs its own publication
     * if shared across threads.
     * For example, a reader relying on a successful {@link VarHandle#compareAndExchange
     * compareAndExchange} to publish that element uses {@link VarHandle#getStableAcquire
     * getStableAcquire} on the same element. These rules apply at each dimension.
     * <p>
     * In the following matrix, the field initializer installs the outer array.
     * Accessing a coordinate initializes its row and cell as needed.
     * Both indices are checked before the call can allocate any part of the table.
     * {@snippet lang = java:
     * import java.lang.invoke.MethodHandles;
     * import java.lang.invoke.ReflectiveAccessOnly;
     * import java.lang.invoke.VarHandle;
     * import java.util.Lazy;
     * import java.util.Objects;
     * import static java.lang.invoke.ReflectiveAccessOnly.Scope.DECLARATION_AND_ELEMENTS;
     *
     * class Matrix {
     *     record Cell(int row, int column) {}
     *     private static final int ROWS = 4;
     *     private static final int COLUMNS = 8;
     *
     *     @ReflectiveAccessOnly(DECLARATION_AND_ELEMENTS)
     *     private Cell[][] table;
     *
     *     private static final Lazy.FieldInitializer<Matrix, Cell[][]> TABLE = Lazy.ofField(
     *             Lazy.Mode.PUBLICATION,     // Computation mode
     *             Matrix.class,              // Receiver type
     *             Cell[][].class,            // Result type
     *             "table",                   // Field name
     *             _ -> new Cell[ROWS][]);    // Computing function
     *
     *     private static final VarHandle ROW = MethodHandles.arrayElementVarHandle(Cell[][].class);
     *     private static final VarHandle CELL = MethodHandles.arrayElementVarHandle(Cell[].class);
     *
     *     Cell get(int row, int column) {
     *         Objects.checkIndex(row, ROWS);
     *         Objects.checkIndex(column, COLUMNS);
     *         Cell[][] rows = TABLE.get(this);
     *         var cells = (Cell[]) ROW.getStableAcquire(rows, row);
     *         if (cells == null) {
     *             var candidate = new Cell[COLUMNS];
     *             var witness = (Cell[]) ROW.compareAndExchange(rows, row, null, candidate);
     *             cells = witness == null ? candidate : witness;
     *         }
     *         var cell = (Cell) CELL.getStableAcquire(cells, column);
     *         if (cell != null) {
     *             return cell;
     *         }
     *         var candidate = new Cell(row, column);
     *         var witness = (Cell) CELL.compareAndExchange(cells, column, null, candidate);
     *         return witness == null ? candidate : witness;
     *     }
     * }
     * }
     * At either dimension, a null witness from {@link VarHandle#compareAndExchange}
     * means the caller installed its candidate. A non-null witness is the value
     * another thread installed, observed with acquire effects.
     *
     * @param <T> the receiver type
     * @param <R> the result type
     * @since 29
     */
    @FunctionalInterface
    public interface FieldInitializer<T, R> {
        /**
         * {@return the value for the given receiver, initializing it if necessary}
         *
         * @param receiver the receiver
         * @throws NullPointerException if {@code receiver} is null
         */
        R get(T receiver);

        /**
         * {@return a composed field initializer that passes this initializer's
         * result to {@code after} as its receiver}
         *
         * @implSpec The default implementation checks that {@code after} is non-null
         * and returns an initializer whose {@code get(receiver)} is equivalent
         * to {@code after.get(this.get(receiver))}.
         *
         * @param <V> the result type of the composed initializer, which may be
         *            a supertype of the result type of {@code after}
         * @param after the initializer to invoke with this initializer's result
         * @throws NullPointerException if {@code after} is null
         * @since 29
         */
        default <V> FieldInitializer<T, V> andThen(FieldInitializer<? super R, ? extends V> after) {
            Objects.requireNonNull(after);
            return receiver -> after.get(get(receiver));
        }
    }

}
