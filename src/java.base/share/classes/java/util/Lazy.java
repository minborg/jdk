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

import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.Predicate;
import java.util.function.Supplier;

import jdk.internal.foreign.Utils;
import jdk.internal.javac.PreviewFeature;

/**
 * Factory methods for lazy suppliers and lazy unmodifiable collections.
 * <p>
 * The {@code ofSupplier}, {@code ofList}, {@code ofMap}, and {@code ofSet}
 * factories defer computation until a result is needed and cache the result
 * for subsequent accesses. A supplier caches one result; a list caches an element
 * per index; a map caches a value per key; and a set caches a membership decision
 * per element candidate. Merely creating a supplier or collection does not invoke its
 * computing function.
 * <p>
 * Each factory has an overload that accepts a computation {@linkplain Mode mode}.
 * The convenience overload uses {@link Mode#AT_MOST_ONCE}.
 * Once a result is installed, all normally returning accesses
 * requiring that result use its installed value. The factories manage their own storage.
 * For access to caller-owned fields, use {@link LazyFieldInitializer}.
 *
 * <h2 id="policies">Computation modes</h2>
 * <table class="striped">
 * <caption>Mode behavior for a single cached result</caption>
 * <thead>
 * <tr><th scope="col">Mode</th>
 *     <th scope="col">Computing function</th>
 *     <th scope="col">{@linkplain ##failures Failure}</th>
 *     <th scope="col">{@linkplain ##recursion Recursive access}</th></tr>
 * </thead>
 * <tbody>
 * <tr><th scope="row">{@link Mode#RACE_TO_PUBLISH RACE_TO_PUBLISH}</th>
 *     <td>Calls may overlap. The first installed value wins.</td>
 *     <td>Propagated. Another access may retry while the result is uninitialized.</td>
 *     <td>Unchecked</td></tr>
 * <tr><th scope="row">{@link Mode#SERIALIZED SERIALIZED}</th>
 *     <td>One call at a time</td>
 *     <td>Propagated. Another access may retry while the result is uninitialized.</td>
 *     <td>Throws {@link IllegalStateException}</td></tr>
 * <tr><th scope="row">{@link Mode#AT_MOST_ONCE AT_MOST_ONCE} (default)</th>
 *     <td>At most one call</td>
 *     <td>Recorded. Access throws {@link NoSuchElementException}.</td>
 *     <td>Throws {@link IllegalStateException}</td></tr>
 * </tbody>
 * </table>
 * <p>
 * Here are the details of the various modes:
 * <ul>
 * <li>With {@link Mode#RACE_TO_PUBLISH}, computations for the same result
 *     may overlap. Installation is atomic, and the first value installed wins.
 *     The computing function must tolerate repeated and concurrent execution
 *     and discarded candidates.
 *     A failed computation leaves the result available for retry unless another
 *     computation has installed a value.</li>
 * <li>With {@link Mode#SERIALIZED}, one thread at a time computes a given result.
 *     After a failure, a waiting or later access may retry. After a successful
 *     computation, all accesses use the installed value.</li>
 * <li>With {@link Mode#AT_MOST_ONCE}, the computing function is invoked
 *     at most once per result. Competing accesses wait for that computation and
 *     observe its installed value or recorded failure.</li>
 * </ul>
 *
 * <h2 id="thread-safety">Thread safety and memory effects</h2>
 * The computing function runs on the thread accessing the result. In every
 * mode, computations for different collection inputs may proceed concurrently.
 * The computing function must support such calls when the collection is accessed
 * concurrently.
 * <p>
 * An installed value or recorded failure is published with release effects
 * and observed with acquire effects.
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
 * respond to interruption. With {@code AT_MOST_ONCE} or {@code SERIALIZED}, an indefinitely blocked
 * computation can indefinitely block competing accesses requiring the same result.
 * No timeout or cancellation operation is provided.
 *
 * <h2 id="failures">Failures</h2>
 * Suppliers, list elements, and map values cannot have {@code null} as their computed
 * result. A {@code null} result is treated as a computation failure caused by
 * {@link NullPointerException}. A non-null holder such as {@link Optional} can
 * represent a logical {@code null}. Both {@code true} and {@code false} are valid
 * cached set-membership decisions.
 * <p>
 * With {@link Mode#AT_MOST_ONCE}, the access whose computation fails
 * records the failure and throws {@link NoSuchElementException} with the original
 * throwable as its cause. Every other access observing that failure throws
 * {@code NoSuchElementException} with no cause and a message containing the
 * original throwable's class name.
 * <p>
 * With {@link Mode#RACE_TO_PUBLISH} or {@link Mode#SERIALIZED}, a throwable from the computing
 * function propagates unchanged, and a {@code null} result throws
 * {@code NullPointerException} directly. The failure is not cached. The failing
 * access still fails if another computation installs a value for the same result.
 * An access whose computation succeeds uses the installed value for that result.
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
 * With {@link Mode#AT_MOST_ONCE} or {@link Mode#SERIALIZED}, if the computing thread directly
 * or indirectly requests a result it is already computing, the recursive access
 * throws {@link IllegalStateException}. For example, a list element may depend on
 * another element, but accessing the original element again, even through a view,
 * throws the exception. The computing function can catch the exception and return
 * a value. If it escapes, {@code AT_MOST_ONCE} records the failure and
 * {@code SERIALIZED} propagates the exception and permits a retry.
 * With {@link Mode#RACE_TO_PUBLISH}, recursive access is unchecked and may
 * recurse without bound.
 *
 * <h2 id="dependencies">Dependencies</h2>
 * A computing function can depend on other lazy suppliers or collections, or return
 * a lazy collection to defer both its construction and computation of its contents.
 * Cyclic dependencies can cause recursive access or deadlock between threads waiting
 * for one another. Use during static initialization also follows the class
 * initialization rules in section {@jls 12.4} of <cite>The Java Language
 * Specification</cite>; cycles can cause initialization errors or deadlock.
 *
 * <h2 id="performance">Performance</h2>
 * Cached results may be eligible for optimizations such as constant folding, as
 * described in {@linkplain LazyFieldInitializer##performance LazyFieldInitializer}.
 *
 * @implSpec <p id="computing-function-retention">Each lazy supplier or collection
 *           returned by {@code ofSupplier}, {@code ofList}, {@code ofMap}, or
 *           {@code ofSet} strongly references its computing function
 *           until every result has either an installed value or a recorded failure.
 *           It then releases that reference. The function and captured objects may
 *           then be garbage collected if they are not otherwise strongly reachable.</p>
 *
 * @see LazyFieldInitializer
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
     * How a lazy supplier or collection coordinates computation and handles
     * failure for each independently cached result.
     *
     * @see Lazy##policies Computation modes
     * @see Lazy##failures Failures
     * @see Lazy##recursion Recursive access
     * @since 29
     */
    public enum Mode {

        /**
         * Allow computations to race to install a value. Successful accesses
         * use the first value installed. A failed computation propagates its
         * exception and may be retried. Recursive access is unchecked.
         */
        RACE_TO_PUBLISH,

        /**
         * Allow one computation at a time per result. Install the first successful
         * value. A failed computation propagates its exception and may be retried.
         * A recursive access to the same result by the computing thread throws
         * {@link IllegalStateException}.
         */
        SERIALIZED,

        /**
         * Invoke the computing function at most once per result. Install the
         * value or record the failure. A recursive access to the same result by the
         * computing thread throws {@link IllegalStateException}.
         */
        AT_MOST_ONCE

    }

    /**
     * {@return a new lazy supplier using {@link Mode#AT_MOST_ONCE}}
     * Equivalent to {@link #ofSupplier(Mode, Supplier)
     * ofSupplier(Mode.AT_MOST_ONCE, computingFunction)}.
     *
     * @param computingFunction the function computing a non-null result
     * @param <T> the result type
     * @throws NullPointerException if {@code computingFunction} is null
     * @since 29
     */
    public static <T> Supplier<T> ofSupplier(Supplier<? extends T> computingFunction) {
        return ofSupplier(Mode.AT_MOST_ONCE, computingFunction);
    }

    /**
     * {@return a new supplier that lazily computes and caches a non-null result}
     * The returned supplier uses the specified {@linkplain ##policies computation mode} and follows
     * the shared {@linkplain ##failures failure} and
     * {@linkplain ##thread-safety thread-safety} contracts. Its {@link Supplier#get()}
     * method returns the installed result, computing it if necessary.
     * This method returns a new supplier even if {@code computingFunction} is itself
     * a supplier returned by an earlier invocation of a factory in this class.
     * With {@link Mode#AT_MOST_ONCE} or {@link Mode#SERIALIZED}, computation is coordinated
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
     * @throws NullPointerException if either argument is null
     * @since 29
     */
    public static <T> Supplier<T> ofSupplier(Mode mode,
                                             Supplier<? extends T> computingFunction) {

        Objects.requireNonNull(mode);
        Objects.requireNonNull(computingFunction);
        if (mode == Mode.AT_MOST_ONCE) {
            return new AtMostOnceSupplier<>(computingFunction);
        }
        var result = LazyCollections.ofLazyList(mode, 1, _ -> computingFunction.get());
        return () -> result.get(0);
    }

    /**
     * {@return a new lazily computed list of the provided {@code size} using
     * {@link Mode#AT_MOST_ONCE}}
     * Equivalent to {@link #ofList(Mode, int, IntFunction)
     * ofList(Mode.AT_MOST_ONCE, size, computingFunction)}.
     *
     * @param size the size of the returned list
     * @param computingFunction the function computing a non-null element for an index
     * @param <E> the element type
     * @throws IllegalArgumentException if {@code size} is negative
     * @throws NullPointerException if {@code computingFunction} is null
     * @since 29
     */
    public static <E> List<E> ofList(int size,
                                     IntFunction<? extends E> computingFunction) {
        return ofList(Mode.AT_MOST_ONCE, size, computingFunction);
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
     * @throws NullPointerException if {@code mode} or {@code computingFunction} is null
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
     * {@link Mode#AT_MOST_ONCE}}
     * Equivalent to {@link #ofMap(Mode, Set, Function)
     * ofMap(Mode.AT_MOST_ONCE, keys, computingFunction)}.
     *
     * @param keys the non-null keys of the returned map
     * @param computingFunction the function computing a non-null value for a key
     * @param <K> the key type
     * @param <V> the value type
     * @throws NullPointerException if either argument is null or {@code keys} contains null
     * @since 29
     */
    public static <K, V> Map<K, V> ofMap(Set<? extends K> keys,
                                         Function<? super K, ? extends V> computingFunction) {
        return ofMap(Mode.AT_MOST_ONCE, keys, computingFunction);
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
     *             Lazy.ofMap(Lazy.Mode.RACE_TO_PUBLISH, Set.of(0, 1, 3, 42, 97),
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
     * @throws NullPointerException if any argument is null or {@code keys} contains null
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
            @SuppressWarnings("unchecked")
            var enumMap = (Map<K, V>) LazyCollections.ofLazyMapWithEnumKeys(mode, keyCopies, computingFunction);
            return enumMap;
        } else {
            // A computed map is not Serializable, even when empty.
            return LazyCollections.ofLazyMap(mode, keyCopies, computingFunction);
        }
    }

    /**
     * {@return a new lazily computed set drawn from {@code elementCandidates}
     * using {@link Mode#AT_MOST_ONCE}}
     * Equivalent to {@link #ofSet(Mode, Set, Predicate)
     * ofSet(Mode.AT_MOST_ONCE, elementCandidates, computingFunction)}.
     *
     * @param elementCandidates the non-null candidates for membership
     * @param computingFunction the predicate computing a candidate's membership
     * @param <E> the element type
     * @throws NullPointerException if either argument is null or
     *         {@code elementCandidates} contains null
     * @since 29
     */
    public static <E> Set<E> ofSet(Set<? extends E> elementCandidates,
                                   Predicate<? super E> computingFunction) {
        return ofSet(Mode.AT_MOST_ONCE, elementCandidates, computingFunction);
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
     * @throws NullPointerException if any argument is null or
     *         {@code elementCandidates} contains null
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
}
