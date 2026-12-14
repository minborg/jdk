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
import java.util.function.Supplier;

import jdk.internal.javac.PreviewFeature;
import jdk.internal.reflect.CallerSensitive;
import jdk.internal.reflect.Reflection;
import jdk.internal.util.lazy.LazyFieldInitializerImpl;
import jdk.internal.util.lazy.LazyFieldInitializerImpl.LazyFieldAccess;

/**
 * An initializer that computes and installs a value in a caller-owned field on
 * first use.
 * <p>
 * For storage managed by the library, see {@link Lazy#ofSupplier(Supplier)},
 * {@link Lazy#ofList(int, java.util.function.IntFunction)},
 * {@link Lazy#ofSet(Set, java.util.function.Predicate)}, and {@link Lazy#ofMap(Set, Function)}.
 *
 * <h2 id="field-selection">Field selection and access checks</h2>
 * The owner or receiver type token and simple name select a field. A declaration
 * in that type takes precedence over the nearest superclass declaration. The
 * factories reject an unsuitable declaration rather than searching farther.
 * The field must be non-final and annotated with {@link ReflectiveAccessOnly}
 * to reserve the field. Its default scope is
 * {@link ReflectiveAccessOnly.Scope#DECLARATION DECLARATION}.
 * <p>
 * The factories are caller-sensitive. The immediate caller's privileges
 * determine access to the named type and field. For a protected instance field
 * declared in a different runtime package, the receiver must be an instance of
 * the caller class or a subclass. Creating an initializer for a static field
 * does not initialize its declaring class. Accessing that field through the
 * initializer initializes its declaring class if necessary.
 * <p>
 * For a reference field, the declared field type must be assignable to the
 * type represented by the supplied field type token. The candidate must be
 * compatible with the declared field type. For an {@code int} instance field,
 * the token must be {@code int.class} or {@code Integer.class}, and the
 * initializer uses {@code Integer} values.
 *
 * <h2 id="computing-functions">Computing and installing values</h2>
 * An initializer retains its computing function. On a miss, the calling thread
 * invokes the function with the receiver for an instance field, or invokes the
 * supplier for a static field. A cache hit returns the installed value.
 * <p>
 * The Java default value represents uninitialized storage: {@code null} for
 * a reference field and zero for an {@code int} field. A computation producing
 * that value throws {@link IllegalArgumentException}, except a {@code null}
 * candidate for an {@code int} field throws {@link NullPointerException} during
 * unboxing. Null-restricted fields are rejected when the initializer is created.
 * A non-null container such as {@link Optional} can represent a logical
 * {@code null} result.
 * <p>
 * Computations may race, but every normally returning {@code getOrCompute}
 * invocation returns the installed value. A computation that throws or produces
 * an invalid candidate fails without attempting installation. If the field
 * remains uninitialized, a later invocation can retry. Recursive computation
 * of the same field is unchecked and may recurse without bound.
 *
 * <h2 id="serialized-computation">Serialized computation</h2>
 * {@link #getOrComputeSerialized(Object, Object)} returns an observed value
 * without checking or acquiring the monitor. On a miss, it acquires a non-null
 * {@linkplain Objects#hasIdentity(Object) identity object} as a monitor, rechecks
 * the field, and holds the monitor through computation and publication.
 * All invocations that can initialize the field must use the same monitor to
 * avoid concurrent computation. Computing functions must not release the monitor,
 * for example by calling {@link Object#wait() wait} on it.
 * <p>
 * A failed computation releases the monitor and leaves the field available for
 * retry. Monitors are reentrant. Dependencies between computations using
 * different monitors can deadlock.
 *
 * <h2 id="composition">Composing initializers</h2>
 * With {@link #andThen(LazyFieldInitializer)}, the installed value from the first
 * stage becomes the receiver of the next. A composed {@code get} returns empty
 * as soon as it observes an uninitialized field. A composed {@code getOrCompute}
 * initializes missing fields in order. If a later stage fails, earlier
 * installations remain available. On a serialized miss, the one supplied monitor
 * covers every stage reached.
 * <p>
 * For example, suppose a {@code Document} has a {@code header} field, and its
 * nested {@code Header} class has a {@code title} field. Both fields are
 * annotated with {@link ReflectiveAccessOnly}. The following members of
 * {@code Document} let a caller read the title starting from the document:
 * {@snippet lang = java:
 * private static final LazyFieldInitializer<Document, Header> HEADER =
 *         LazyFieldInitializer.of(
 *                 Document.class,         // Receiver type
 *                 Header.class,           // Field type
 *                 "header",               // Field name
 *                 Document::parseHeader); // Computing function
 *
 * private static final LazyFieldInitializer<Header, String> TITLE =
 *         LazyFieldInitializer.of(
 *                 Header.class,           // Receiver type
 *                 String.class,           // Field type
 *                 "title",                // Field name
 *                 Header::decodeTitle);   // Computing function
 *
 * private static final LazyFieldInitializer<Document, String> DOCUMENT_TITLE =
 *         HEADER.andThen(TITLE); // Next initializer, applied to the installed header
 *
 * Optional<String> cachedTitle() {
 *     return DOCUMENT_TITLE.get(this);          // Empty if either field is uninitialized
 * }
 *
 * String title() {
 *     return DOCUMENT_TITLE.getOrCompute(this); // Parse or decode only as needed
 * }
 * }
 * <p>
 * If only the header is installed, {@code cachedTitle()} returns
 * {@code Optional.empty()} without invoking either computing function.
 * Calling {@code title()} then invokes {@code decodeTitle()} on that same
 * header without parsing the document again.
 * <p>
 * If the initializer returns an array, a
 * {@linkplain MethodHandles#arrayElementVarHandle(Class) VarHandle for its elements}
 * can read a stable element with {@link VarHandle#getStable getStable} or
 * {@link VarHandle#getStableAcquire getStableAcquire}. For an array of
 * arbitrary rank, start with the array returned by the initializer and pass
 * each subarray to the element handle for the next dimension.
 * <p>
 * If installation of an element already happens-before the element read,
 * {@link VarHandle#getStable getStable} suffices. For example, when the
 * initializer fills the array before publishing it, a reader that acquires
 * the array through the initializer can use plain stable reads for those elements.
 * <p>
 * If threads compete to initialize an element after the outer array has been
 * published, they can install a non-null reference with
 * {@link VarHandle#compareAndSet compareAndSet(array, index, null, candidate)}.
 * Only the successful call writes the element. A reader that relies on that
 * call for publication uses
 * {@link VarHandle#getStableAcquire getStableAcquire(array, index)} on the
 * same element. When the read returns the installed reference, actions in the
 * installing thread before the successful call happen-before actions in the
 * reading thread after the read.
 *
 * <h2 id="memory-effects">Memory effects and storage ownership</h2>
 * Access methods read each field with acquire semantics. A successful
 * installation publishes the candidate with release effects. An invocation that
 * loses an installation race observes the installed value with acquire effects.
 * For each field, actions before publication happen-before actions following
 * an invocation in another thread that observes that value.
 * <p>
 * Callers must safely publish receivers and any preexisting values, and must
 * access managed fields only through initializers. An initializer does not
 * retain receivers passed to its access methods, though its computing function
 * may capture objects. Publication of a reference does not make later mutations
 * of the referenced object thread-safe.
 *
 * <h2 id="examples">Examples</h2>
 * A shared initializer computes a separate value for each cache instance.
 * {@snippet lang = java:
 * import java.lang.invoke.ReflectiveAccessOnly;
 * import java.util.LazyFieldInitializer;
 *
 * class StringCache {
 *
 *     private static final LazyFieldInitializer<StringCache, String> VALUE =
 *             LazyFieldInitializer.of(
 *                     StringCache.class,   // Receiver type
 *                     String.class,        // Field type
 *                     "value",             // Field name
 *                     _ -> "Some value");  // Computing function
 *
 *     @ReflectiveAccessOnly
 *     private String value;
 *
 *     public String get() {
 *         return VALUE.getOrCompute(this);
 *     }
 * }
 * }
 * For per-instance configuration, replace the initializer with one that reads
 * the configuration from the receiver and add these members to {@code StringCache}:
 * {@snippet lang = java:
 * record Configuration(String prefix, int number) {}
 *
 * private final Configuration config;
 *
 * StringCache(Configuration config) {
 *     this.config = java.util.Objects.requireNonNull(config);
 * }
 *
 * private static final LazyFieldInitializer<StringCache, String> VALUE =
 *         LazyFieldInitializer.of(
 *                 StringCache.class,   // Receiver type
 *                 String.class,        // Field type
 *                 "value",             // Field name
 *                 cache -> cache.config.prefix() + cache.config.number()); // Computing function
 * }
 * A static cache uses a supplier and passes {@code null} as the receiver.
 * {@snippet lang = java:
 * import java.lang.invoke.ReflectiveAccessOnly;
 * import java.util.LazyFieldInitializer;
 *
 * class StaticStringCache {
 *     @ReflectiveAccessOnly
 *     private static String value;
 *
 *     private static final LazyFieldInitializer<Void, String> VALUE =
 *             LazyFieldInitializer.ofStatic(
 *                     StaticStringCache.class, // Field owner
 *                     String.class,            // Field type
 *                     "value",                 // Field name
 *                     () -> "Some value");     // Computing function
 *
 *     public static String get() {
 *         return VALUE.getOrCompute(null);
 *     }
 * }
 * }
 * An array field can allocate and fill a table on first use. Both the rows and
 * their elements are initialized before the table is published, so
 * {@code valueAt} can use plain stable reads for the row and the cell.
 * {@snippet lang = java:
 * import java.lang.invoke.MethodHandles;
 * import java.lang.invoke.ReflectiveAccessOnly;
 * import java.lang.invoke.VarHandle;
 * import java.util.LazyFieldInitializer;
 *
 * class LazyArrayCache {
 *     private static final LazyFieldInitializer<LazyArrayCache, int[][]> TABLE =
 *             LazyFieldInitializer.of(
 *                     LazyArrayCache.class,  // Receiver type
 *                     int[][].class,         // Field type
 *                     "table",               // Field name
 *                     _ -> new int[][] {{1}, // Pascal's triangle
 *                                     {1, 1},
 *                                    {1, 2, 1},
 *                                   {1, 3, 3, 1}}); // Computing function
 *     private static final VarHandle ROW = MethodHandles.arrayElementVarHandle(int[][].class);
 *     private static final VarHandle CELL = MethodHandles.arrayElementVarHandle(int[].class);
 *
 *     @ReflectiveAccessOnly(ReflectiveAccessOnly.Scope.DECLARATION_AND_ELEMENTS)
 *     private int[][] table;
 *
 *     int valueAt(int row, int column) {
 *         int[][] rows = TABLE.getOrComputeSerialized(this, this); // Use `this` as monitor
 *         int[] cells = (int[]) ROW.getStable(rows, row);
 *         return (int) CELL.getStable(cells, column);
 *     }
 * }
 * }
 * A private monitor serializes the first successful read of a configuration
 * file. An I/O failure propagates and a later call can retry.
 * {@snippet lang = java:
 * import java.io.IOException;
 * import java.io.UncheckedIOException;
 * import java.lang.invoke.ReflectiveAccessOnly;
 * import java.nio.file.Files;
 * import java.nio.file.Path;
 * import java.util.LazyFieldInitializer;
 * import java.util.Objects;
 *
 * class ConfigurationText {
 *
 *     private static final LazyFieldInitializer<ConfigurationText, String> CONTENTS =
 *             LazyFieldInitializer.of(
 *                     ConfigurationText.class, // Receiver type
 *                     String.class,            // Field type
 *                     "contents",              // Field name
 *                     text -> read(text.source)); // Computing function
 *
 *     private final Path source;
 *     private final Object monitor = new Object();
 *
 *     @ReflectiveAccessOnly
 *     private String contents;
 *
 *     ConfigurationText(Path source) {
 *         this.source = Objects.requireNonNull(source);
 *     }
 *
 *     public String fileContents() {
 *         return CONTENTS.getOrComputeSerialized(monitor, this);
 *     }
 *
 *     private static String read(Path source) {
 *         try {
 *             return Files.readString(source);
 *         } catch (IOException e) {
 *             throw new UncheckedIOException(e);
 *         }
 *     }
 * }
 * }
 * A lazy supplier can record a failed computation as a sentinel. Every call
 * that observes the sentinel throws {@link NoSuchElementException}.
 * {@snippet lang = java:
 * import java.lang.invoke.ReflectiveAccessOnly;
 * import java.util.LazyFieldInitializer;
 * import java.util.NoSuchElementException;
 * import java.util.Objects;
 * import java.util.function.Supplier;
 *
 * final class LazySupplier<V> implements Supplier<V> {
 *
 *     // Singleton sentinel for errors
 *     private static final Object FAILED = new Object();
 *
 *     private static final LazyFieldInitializer<LazySupplier<?>, Object> VALUE =
 *             LazyFieldInitializer.of(
 *                     LazySupplier.class,      // Receiver type
 *                     Object.class,            // Field type
 *                     "value",                 // Field name
 *                     LazySupplier::compute);  // Computing function
 *
 *     private final Object mutex = new Object();
 *
 *     @ReflectiveAccessOnly
 *     private Object value;
 *
 *     private volatile Supplier<? extends V> computingFunction;
 *
 *     LazySupplier(Supplier<? extends V> computingFunction) {
 *         this.computingFunction = Objects.requireNonNull(computingFunction);
 *     }
 *
 *     @Override
 *     @SuppressWarnings("unchecked")
 *     public V get() {
 *         Object result = VALUE.getOrComputeSerialized(mutex, this);
 *
 *         if (result == FAILED) {
 *             throw new NoSuchElementException("Lazy initialization failed");
 *         }
 *         return (V) result;
 *     }
 *
 *     private Object compute() {
 *         Supplier<? extends V> function = computingFunction;
 *
 *         // Outside the catch: recursive access must not install a candidate.
 *         if (function == null) {
 *             throw new IllegalStateException("Recursive lazy initialization");
 *         }
 *
 *         // The local variable retains the function during its invocation.
 *         // Clearing this field also detects recursive computation.
 *         computingFunction = null;
 *
 *         try {
 *             return Objects.requireNonNull(function.get());
 *         } catch (Throwable ignored) {
 *             // Published like a successful result, before releasing the monitor.
 *             return FAILED;
 *         }
 *     }
 * }
 * }
 * <h2 id="performance">Performance</h2>
 * Once a managed field is initialized, a JVM implementation may replace a read
 * of the field with its previously observed value. This optimization is called
 * <em>constant folding</em>. For example, the JVM may fold a read when a
 * {@code static final} field refers to the object holding the managed field,
 * either directly or through a chain of trusted fields such as
 * {@linkplain Record record} fields or other initialized stable fields.
 * Whether and when this optimization occurs is implementation-dependent. Eliding
 * a storage read preserves the guarantees described under
 * {@linkplain ##memory-effects Memory effects}.
 *
 * @param <T> the receiver type, or {@link Void} for a static field
 * @param <R> the result type
 * @see Lazy
 * @jls 12.4 Initialization of Classes and Interfaces
 * @jls 17.4 Happens-before Order
 * @since 29
 */
@PreviewFeature(feature = PreviewFeature.Feature.LAZY_CONSTANTS)
public sealed interface LazyFieldInitializer<T, R> permits LazyFieldAccess {

    /**
     * {@return a lazy initializer for an instance field}
     *
     * @param receiverType the type through which the field is selected
     * @param fieldType the expected field type
     * @param name the simple field name
     * @param computingFunction the function that computes a value from the receiver
     * @param <T> the receiver type
     * @param <R> the result type expected by the caller
     * @throws IllegalCallerException if there is no caller frame
     * @throws IllegalArgumentException if the field is missing, inaccessible,
     *         incompatible with the token, static, final, null-restricted, or
     *         lacks the required annotation, or if the field name is invalid
     * @throws NullPointerException if any argument is null
     * @throws UnsupportedOperationException if the primitive field type is unsupported
     */
    @CallerSensitive
    static <T, R> LazyFieldInitializer<T, R> of(
            Class<? super T> receiverType,
            Class<? super R> fieldType,
            String name,
            Function<? super T, ? extends R> computingFunction) {
        return LazyFieldInitializerImpl.of(
                Reflection.getCallerClass(), receiverType, fieldType, name, computingFunction);
    }

    /**
     * {@return a lazy initializer for a static reference field}
     * The returned initializer takes a {@code null} receiver.
     *
     * @param owner the type through which the field is selected
     * @param fieldType the expected field type
     * @param name the simple field name
     * @param computingFunction the supplier that computes a value for the field
     * @param <R> the result type expected by the caller
     * @throws IllegalCallerException if there is no caller frame
     * @throws IllegalArgumentException if the field is missing, inaccessible,
     *         incompatible with the token, non-static, final, null-restricted, or
     *         lacks the required annotation, or if the field name is invalid
     * @throws NullPointerException if any argument is null
     * @throws UnsupportedOperationException if the field type is primitive
     */
    @CallerSensitive
    static <R> LazyFieldInitializer<Void, R> ofStatic(
            Class<?> owner,
            Class<? super R> fieldType,
            String name,
            Supplier<? extends R> computingFunction) {
        return LazyFieldInitializerImpl.ofStatic(
                Reflection.getCallerClass(), owner, fieldType, name, computingFunction);
    }

    /**
     * {@return the installed value, or an empty optional if the field is uninitialized}
     *
     * @param receiver the instance whose field is read, or {@code null} for a static field
     * @throws NullPointerException if the receiver for an instance field is null
     * @throws ClassCastException if the receiver is incompatible with the selected field
     */
    Optional<R> get(T receiver);

    /**
     * {@return the installed value, computing a candidate if the field is uninitialized}
     *
     * @param receiver the instance whose field is accessed, or {@code null} for a static field
     * @throws NullPointerException if the receiver for an instance field is null,
     *         or if a candidate for an {@code int} field is null
     * @throws ClassCastException if the receiver or candidate is incompatible with the selected field
     * @throws IllegalArgumentException if the candidate is the reserved default value
     */
    R getOrCompute(T receiver);

    /**
     * {@return the installed value, using the supplied monitor to serialize computation on a miss}
     *
     * @param monitor the identity object used for synchronization on a miss
     * @param receiver the instance whose field is accessed, or {@code null} for a static field
     * @throws NullPointerException if the field is uninitialized and the monitor is null,
     *         or under the conditions specified by {@link #getOrCompute(Object)}
     * @throws IdentityException if the field is uninitialized and the monitor lacks identity
     * @throws ClassCastException if the receiver or candidate is incompatible with the selected field
     * @throws IllegalArgumentException if the candidate is the reserved default value
     */
    default R getOrComputeSerialized(Object monitor, T receiver) {
        Optional<R> observed = get(receiver);
        if (observed.isPresent()) {
            return observed.get();
        }
        synchronized (monitor) {
            return getOrCompute(receiver);
        }
    }

    /**
     * {@return a composed initializer that uses this initializer's result as
     * the receiver for the next initializer}
     *
     * @param next the initializer to invoke on the installed value
     * @param <V> the result type of the composition
     * @throws NullPointerException if {@code next} is null
     */
    default <V> LazyFieldInitializer<T, V> andThen(
            LazyFieldInitializer<? super R, ? extends V> next) {
        return LazyFieldInitializerImpl.andThen(this, next);
    }
}
