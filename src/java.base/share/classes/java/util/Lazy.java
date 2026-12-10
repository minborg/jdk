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
import jdk.internal.lang.LazyConstantImpl;
import jdk.internal.util.lazy.CustomPolicy;
import jdk.internal.util.lazy.StandardPolicies;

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
 * Each of these factories has an overload accepting an explicit {@link Policy} and a
 * convenience overload using {@link Policy#atMostOnce()}.
 * The policy governs access to the supplier or collection and computation of
 * each cached result.
 * Once a result is installed, all normally returning accesses
 * requiring that result use its installed value. The factories manage their own storage.
 * For access to caller-owned fields and array elements, use {@link LazyInitializers}.
 *
 * <h2 id="policies">Computation policies</h2>
 * A policy selects how threads coordinate computation and how failures are handled.
 * <table class="striped">
 * <caption>Predefined computation policies</caption>
 * <thead>
 * <tr><th scope="col">Policy</th><th scope="col">Concurrency</th>
 *     <th scope="col">Failure</th></tr>
 * </thead>
 * <tbody>
 * <tr><th scope="row">{@link Policy#atMostOnce()}</th><td>{@link Policy.Concurrency#SERIALIZED SERIALIZED}</td>
 *     <td>{@link Policy.Failure#STICKY STICKY}</td></tr>
 * <tr><th scope="row">{@link Policy#raceToPublish()}</th><td>{@link Policy.Concurrency#PUBLISH PUBLISH}</td>
 *     <td>{@link Policy.Failure#RETRY RETRY}</td></tr>
 * </tbody>
 * </table>
 * Other combinations can be selected with
 * {@link Policy#of(Policy.Concurrency, Policy.Failure) Policy.of}.
 * For example, {@code Policy.of(Policy.Concurrency.SERIALIZED, Policy.Failure.RETRY)}
 * serializes computations and permits retry after failure.
 *
 * <h2 id="thread-safety">Thread safety and memory effects</h2>
 * The computing function runs on the thread accessing the result.
 * <ul>
 * <li>With {@link Policy.Concurrency#UNCOORDINATED}, any thread may access the
 *     supplier or collection. The caller must ensure that only one thread accesses
 *     it at a time. When handing it to another thread, the caller must ensure that
 *     its construction and all preceding accesses happen-before the new thread's
 *     accesses ({@jls 17.4.5}). This applies to the whole collection, including
 *     its views and traversal, even on cache hits or when accessing different
 *     results. For example, the creating thread can publish the instance under an
 *     external lock that all threads then use to obtain and access the instance.
 *     Alternatively, the creating thread can finish using the instance before
 *     starting the thread that takes it over. The behavior is unspecified if the
 *     caller fails to ensure exclusive access or the required happens-before ordering.</li>
 * <li>With {@link Policy.Concurrency#CONFINED}, the thread that calls the factory
 *     owns the returned supplier or collection for its lifetime. Access from any
 *     other thread throws {@link WrongThreadException}, even when no computation
 *     is required. All views of a confined collection share its owner.</li>
 * <li>With {@link Policy.Concurrency#PUBLISH}, multiple threads may compute candidates
 *     for the same result. Installation is atomic. The computing function must
 *     tolerate repeated and concurrent execution and discarded candidates.</li>
 * <li>With {@link Policy.Concurrency#SERIALIZED}, at most one invocation of the
 *     computing function is active for a given result at a time.
 *     Competing threads wait through computation and installation,
 *     then use the installed value or recorded failure. If the result is still
 *     uninitialized, a waiting access may attempt the computation.</li>
 * </ul>
 * With {@code SERIALIZED} or {@code PUBLISH}, computations for different collection
 * inputs may proceed concurrently. The computing function must support such calls
 * when the collection is accessed concurrently.
 * <p>
 * With {@code SERIALIZED} or {@code PUBLISH}, an installed value or a recorded
 * failure is published with release effects and observed with acquire effects.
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
 * respond to interruption. With {@code SERIALIZED}, an indefinitely blocked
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
 * With {@link Policy.Failure#STICKY}, each computation attempts to install either
 * its value or a record of the unchecked exception (a runtime exception or an error)
 * that caused it to fail.
 * The first outcome installed for a result is final. This rule applies both when
 * threads race under {@link Policy.Concurrency#PUBLISH} and when a reentrant
 * computation installs an outcome before the outer computation completes.
 * <p>
 * With {@code STICKY}, if a value is installed, an access uses that value for the result,
 * even if its own computation failed or produced a different value.
 * The access that records a failure throws
 * {@link NoSuchElementException} with the original exception as its cause. Every
 * other access observing that failure throws {@code NoSuchElementException} with
 * no cause and a message containing the original exception's class name, even
 * if its own computation produced a value or threw a different exception.
 * <p>
 * With {@link Policy.Failure#RETRY}, a throwable from the computing
 * function propagates unchanged, and a {@code null} result throws
 * {@code NullPointerException} directly. The failure is not cached. The failing
 * access still fails if another computation installs a value for the same result.
 * An access whose computation succeeds uses the installed value for that result.
 * While the result remains uninitialized, another access may retry.
 * <p>
 * For a supplier, list, or map, the computing function can return a value
 * representing either a successful result or a failure with a domain-specific
 * message. Returning such a failure value completes the computation normally,
 * so it can be cached even with {@link Policy.Failure#RETRY}.
 *
 * <h2 id="recursion">Recursive access</h2>
 * With {@link Policy.Concurrency#SERIALIZED}, if the computing thread directly
 * or indirectly requests a result it is already computing, the recursive access
 * throws {@link IllegalStateException}. For example, a list element may depend on
 * another element, but accessing the original element again, even through a view,
 * throws the exception. The computing function can catch the exception and return
 * a value. If it escapes, the selected failure policy applies.
 * With all other concurrency policies, recursive access is unchecked and may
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
 * described in {@linkplain LazyInitializers##performance LazyInitializers}.
 *
 * @implSpec <p id="computing-function-retention">Each lazy supplier or collection
 *           returned by {@code ofSupplier}, {@code ofList}, {@code ofMap}, or
 *           {@code ofSet} strongly references its computing function
 *           until every result has either an installed value or a recorded failure.
 *           It then releases that reference. The function and captured objects may
 *           then be garbage collected if they are not otherwise strongly reachable.</p>
 *
 * @see LazyInitializers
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
     * An immutable policy governing concurrent access to a supplier or collection
     * and failure handling for each independently cached result.
     * Use one of the {@linkplain Lazy##policies predefined policies} or select
     * the settings individually with {@link #of(Concurrency, Failure)}. The same policy
     * can be passed to multiple lazy supplier and collection factories.
     *
     * @since 29
     */
    public sealed interface Policy permits CustomPolicy {
        /**
         * How access to a lazy supplier or collection is coordinated.
         * See {@linkplain Lazy##thread-safety Thread safety and memory effects}
         * and {@linkplain Lazy##recursion Recursive access}.
         * @since 29
         */
        enum Concurrency {

            /**
             * Any thread may access the supplier or collection, including its views.
             * The caller must ensure exclusive access. On each handoff, construction
             * and all preceding accesses must happen-before the receiving thread's accesses.
             * The behavior is unspecified if the caller fails to ensure exclusive access
             * or the required happens-before ordering.
             */
            UNCOORDINATED,

            /**
             * Only the thread that creates the supplier or collection may access
             * it. Access by any other thread throws {@link WrongThreadException}.
             * This also applies to all views of a confined collection.
             */
            CONFINED,

            /** Computations may race to install an outcome for the same result. */
            PUBLISH,

            /**
             * At most one invocation of the computing function is active per result.
             * Reentry by the computing thread for the same result throws
             * {@link IllegalStateException}.
             */
            SERIALIZED,
        }

        /**
         * How a computation failure affects the current access and other accesses
         * to the same result.
         * See {@linkplain Lazy##failures Failures}.
         * @since 29
         */
        enum Failure {
            /** A later access may retry a failed computation. */
            RETRY,
            /** A failure can be recorded as the final outcome for this result. */
            STICKY
        }

        /**
         * {@return a policy with the specified settings}
         *
         * @param concurrency the concurrency policy for the supplier or collection
         * @param failure how computation failures are handled
         * @throws NullPointerException if any argument is null
         */
        static Policy of(Concurrency concurrency, Failure failure) {
            return CustomPolicy.of(concurrency, failure);
        }

        /**
         * {@return the policy that invokes the computing function at most once per
         * result, records failures, and detects recursion}
         */
        static Policy atMostOnce() {
            return StandardPolicies.AT_MOST_ONCE;
        }

        /**
         * {@return the policy that allows computations to race to publish one result,
         * permits retry after failure, and leaves recursion unchecked}
         */
        static Policy raceToPublish() {
            return StandardPolicies.RACE_TO_PUBLISH;
        }
    }

    /**
     * {@return a new lazy supplier using {@link Policy#atMostOnce()}}
     * Equivalent to {@link #ofSupplier(Policy, Supplier)
     * ofSupplier(Policy.atMostOnce(), computingFunction)}.
     *
     * @param computingFunction the function computing a non-null result
     * @param <T> the result type
     * @throws NullPointerException if {@code computingFunction} is null
     * @since 29
     */
    public static <T> Supplier<T> ofSupplier(Supplier<? extends T> computingFunction) {
        return ofSupplier(Policy.atMostOnce(), computingFunction);
    }

    /**
     * {@return a new supplier that lazily computes and caches a non-null result}
     * The returned supplier uses the specified {@linkplain ##policies policy} and follows
     * the shared {@linkplain ##failures failure} and
     * {@linkplain ##thread-safety thread-safety} contracts. Its {@link Supplier#get()}
     * method returns the installed result, computing it if necessary.
     * This method returns a new supplier even if {@code computingFunction} is itself
     * a supplier returned by an earlier invocation of a factory in this class.
     * With {@link Policy.Concurrency#CONFINED}, calling {@code get()} from any
     * thread other than the one that called this factory throws {@link WrongThreadException}.
     * With {@link Policy.Concurrency#SERIALIZED}, computation is coordinated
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
     * @param policy the policy for the supplied result
     * @param computingFunction the function computing a non-null result
     * @param <T> the result type
     * @throws NullPointerException if either argument is null
     * @since 29
     */
    public static <T> Supplier<T> ofSupplier(Policy policy,
                                             Supplier<? extends T> computingFunction) {

        Objects.requireNonNull(policy);
        Objects.requireNonNull(computingFunction);
        if (policy == Policy.atMostOnce()) {
            return LazyConstantImpl.ofLazy(computingFunction);
        }
        var result = LazyCollections.ofLazyList((CustomPolicy) policy, 1, _ -> computingFunction.get());
        return () -> result.get(0);
    }

    /**
     * {@return a new lazily computed list of the provided {@code size} using
     * {@link Policy#atMostOnce()}}
     * Equivalent to {@link #ofList(Policy, int, IntFunction)
     * ofList(Policy.atMostOnce(), size, computingFunction)}.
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
        return ofList(Policy.atMostOnce(), size, computingFunction);
    }

    /**
     * {@return a new lazily computed list of the provided {@code size}}
     * The returned list is {@linkplain Collection##unmodifiable unmodifiable}.
     * Accessing an element, for example through {@link List#get(int)}, computes it
     * if necessary using the specified {@linkplain ##policies policy}.
     * With {@link Policy.Concurrency#CONFINED}, only the thread that calls this
     * factory may access the list or any of its views.
     * Under every policy, each index has its own independently computed and cached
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
     * @param policy the policy for the list and its element computations
     * @param size the size of the returned list
     * @param computingFunction the function computing a non-null element for an index
     * @param <E> the element type
     * @throws IllegalArgumentException if {@code size} is negative
     * @throws NullPointerException if {@code policy} or {@code computingFunction} is null
     * @since 29
     */
    public static <E> List<E> ofList(Policy policy,
                                     int size,
                                     IntFunction<? extends E> computingFunction) {

        Objects.requireNonNull(policy);
        Utils.checkNonNegativeArgument(size, "size");
        Objects.requireNonNull(computingFunction);
        return LazyCollections.ofLazyList((CustomPolicy) policy, size, computingFunction);
    }

    /**
     * {@return a new lazily computed map with the provided {@code keys} using
     * {@link Policy#atMostOnce()}}
     * Equivalent to {@link #ofMap(Policy, Set, Function)
     * ofMap(Policy.atMostOnce(), keys, computingFunction)}.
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
        return ofMap(Policy.atMostOnce(), keys, computingFunction);
    }

    /**
     * {@return a new lazily computed map with the provided {@code keys}}
     * The returned map is {@linkplain Collection##unmodifiable unmodifiable}.
     * Under every {@linkplain ##policies policy}, the map computes and caches
     * a non-null value independently for each key. Accessing a value, for example
     * through {@link Map#get(Object)}, computes it if necessary. The computing function
     * receives the key stored at construction, even when a distinct but equal
     * object is used for lookup.
     * With {@link Policy.Concurrency#CONFINED}, only the thread that calls this
     * factory may access the map or any of its views.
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
     * For example, this map computes each square root at most once:
     * {@snippet lang = java:
     * import java.util.Lazy;
     * import java.util.Map;
     * import java.util.Optional;
     * import java.util.Set;
     *
     * class Application {
     *
     *     private static final Map<Integer, Double> CACHE =
     *             Lazy.ofMap(Set.of(0, 1, 3, 42, 97),
     *                     input -> Math.sqrt(input));
     *
     *     static Optional<Double> cachedSquareRoot(int input) {
     *         return Optional.ofNullable(CACHE.get(input));
     *     }
     * }
     * }
     *
     * @param policy the policy for the map and its value computations
     * @param keys the non-null keys of the returned map
     * @param computingFunction the function computing a non-null value for a key
     * @param <K> the key type
     * @param <V> the value type
     * @throws NullPointerException if any argument is null or {@code keys} contains null
     * @since 29
     */
    public static <K, V> Map<K, V> ofMap(Policy policy,
                                         Set<? extends K> keys,
                                         Function<? super K, ? extends V> computingFunction) {

        Objects.requireNonNull(policy);
        // Protect against TOC-TOU attacks; also checks keys and their elements for null.
        final Set<K> keyCopies = Set.copyOf(keys);
        Objects.requireNonNull(computingFunction);
        var settings = (CustomPolicy) policy;
        if (settings.concurrency() == Policy.Concurrency.CONFINED) {
            throw new UnsupportedOperationException();
        }
        // Test the original set to retain the enum-key specialization.
        if (keys instanceof EnumSet<?> && !keyCopies.isEmpty()) {
            @SuppressWarnings("unchecked")
            var enumMap = (Map<K, V>) LazyCollections.ofLazyMapWithEnumKeys(settings, keyCopies, computingFunction);
            return enumMap;
        } else {
            // A computed map is not Serializable, even when empty.
            return LazyCollections.ofLazyMap(settings, keyCopies, computingFunction);
        }
    }

    /**
     * {@return a new lazily computed set drawn from {@code elementCandidates}
     * using {@link Policy#atMostOnce()}}
     * Equivalent to {@link #ofSet(Policy, Set, Predicate)
     * ofSet(Policy.atMostOnce(), elementCandidates, computingFunction)}.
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
        return ofSet(Policy.atMostOnce(), elementCandidates, computingFunction);
    }

    /**
     * {@return a new lazily computed set drawn from {@code elementCandidates}}
     * The returned set is {@linkplain Collection##unmodifiable unmodifiable}.
     * Under every {@linkplain ##policies policy}, the set computes and caches a
     * membership decision independently for each candidate. Testing a candidate
     * with {@link Set#contains(Object)} computes its membership if necessary.
     * The predicate receives the candidate stored at construction, even when
     * a distinct but equal object is used to test membership.
     * A cached decision of {@code true} includes the candidate in the set,
     * while {@code false} excludes it. The decision remains cached for the
     * lifetime of the set.
     * With {@link Policy.Concurrency#CONFINED}, only the thread that calls this
     * factory may access the set or any of its views.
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
     * @param policy the policy for the set and its membership computations
     * @param elementCandidates the non-null candidates for membership
     * @param computingFunction the predicate computing a candidate's membership
     * @param <E> the element type
     * @throws NullPointerException if any argument is null or
     *         {@code elementCandidates} contains null
     * @since 29
     */
    public static <E> Set<E> ofSet(Policy policy,
                                   Set<? extends E> elementCandidates,
                                   Predicate<? super E> computingFunction) {

        Objects.requireNonNull(policy);
        Objects.requireNonNull(elementCandidates);
        Objects.requireNonNull(computingFunction);
        return LazyCollections.ofLazySet(policy, elementCandidates, computingFunction);
    }
}
