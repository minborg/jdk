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

import java.lang.invoke.ReflectiveAccessOnly;
import java.lang.invoke.VarHandle;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.Predicate;
import java.util.function.Supplier;

import jdk.internal.javac.PreviewFeature;
import jdk.internal.misc.Unsafe;
import jdk.internal.reflect.CallerSensitive;
import jdk.internal.reflect.Reflection;
import jdk.internal.value.ValueClass;
import jdk.internal.vm.annotation.ForceInline;
import jdk.internal.vm.annotation.TrustFinalFields;
import sun.invoke.util.VerifyAccess;

import static jdk.internal.invoke.LazyInitializersUtil.*;

/**
 * Factory methods for lazy initialization of fields and array elements.
 * <p>
 * A lazy initializer operates on caller-owned storage. Its {@code get} method
 * observes the selected location without computing a value and returns an empty
 * {@code Optional} if it observes the reserved default value.
 * Its {@code getOrCompute} method returns the installed value if it observes one.
 * Otherwise, it invokes a <em>computing function</em> and attempts to install
 * the resulting candidate in the selected location.
 * <p>
 * Obtain an initializer from a factory in this class or by
 * {@linkplain ##composition composing existing initializers}. Creating an
 * initializer neither reads the selected location nor invokes the computing function.
 * <p>
 * For a ready-made supplier that caches one reference, use
 * {@link Lazy#ofSupplier(Supplier) Lazy.ofSupplier} or one of its overloads. The
 * {@link Lazy#ofList(Lazy.Policy, int, IntFunction)},
 * {@link Lazy#ofSet(Lazy.Policy, Set, Predicate)}, and
 * {@link Lazy#ofMap(Lazy.Policy, Set, Function)} factories cache list elements,
 * membership decisions, and map values, respectively. These factories manage their
 * own storage and coordinate computation according to the selected {@link Lazy.Policy}.
 * <p>
 * Computations may race when using {@code getOrCompute}. The
 * {@code getOrComputeSerialized} methods support
 * {@linkplain ##serialized-computation serialized computation} using a caller-supplied
 * monitor. Neither form records failures, so failed computations may be retried.
 *
 * <h2 id="access-shapes">Locations and access shapes</h2>
 * Each factory selects a named field and returns a {@link OfScalar scalar initializer}
 * or an {@link OfArray indexed initializer}. In the table below, {@code T} is the receiver type,
 * {@code C} is the computation context type, and {@code R} is the result type,
 * boxed for primitive storage. For a static field, the receiver type is
 * {@link Void} and the receiver must be {@code null}.
 * <p>
 * Pass {@code Void.class} when the computing function should always receive
 * {@code null} as its context. In that case, {@code C} is {@code Void}.
 * <table class="striped">
 * <caption>Initializer types and invocations by storage location</caption>
 * <thead>
 * <tr><th scope="col">Storage</th><th scope="col">Initializer type</th>
 *     <th scope="col">Invocation</th></tr>
 * </thead>
 * <tbody>
 * <tr><th scope="row">Static field</th>
 *     <td>{@link OfScalar OfScalar&lt;Void, C, R&gt;}</td>
 *     <td>{@link OfScalar#getOrCompute(Object, Object)
 *         getOrCompute(null, context)}</td></tr>
 * <tr><th scope="row">Instance field</th>
 *     <td>{@link OfScalar OfScalar&lt;T, C, R&gt;}</td>
 *     <td>{@link OfScalar#getOrCompute(Object, Object)
 *         getOrCompute(receiver, context)}</td></tr>
 * <tr><th scope="row">Element of a static array field</th>
 *     <td>{@link OfArray OfArray&lt;Void, C, R&gt;}</td>
 *     <td>{@link OfArray#getOrCompute(Object, int, Object)
 *         getOrCompute(null, index, context)}</td></tr>
 * <tr><th scope="row">Element of an instance array field</th>
 *     <td>{@link OfArray OfArray&lt;T, C, R&gt;}</td>
 *     <td>{@link OfArray#getOrCompute(Object, int, Object)
 *         getOrCompute(receiver, index, context)}</td></tr>
 * </tbody>
 * </table>
 * For any context type, {@link OfScalar#getOrCompute(Object) getOrCompute(receiver)}
 * and {@link OfArray#getOrCompute(Object, int) getOrCompute(receiver, index)}
 * supply {@code null} as the computation context.
 * The {@code get} methods take the receiver and, for arrays, the index, but no
 * context. The context may be unrelated to the storage owner and
 * is not part of the storage coordinates:
 * invocations selecting the same location share the installed value even if they
 * supply different contexts.
 * <p>
 * An initializer for an instance field or its array elements requires a non-null receiver
 * compatible with the selected field; a null receiver causes
 * {@link NullPointerException}. An incompatible receiver, including one that
 * violates a protected access restriction, causes {@link ClassCastException}.
 * A non-null receiver for a static field also causes {@code ClassCastException}.
 * Receiver and index restrictions apply whenever the corresponding stage is
 * reached, even when a value is already installed.
 * <p>
 * Only when the initializer is about to invoke the computing function
 * does it check that a non-null context is an instance of the type represented
 * by {@code contextType}. An incompatible context, or any non-null context for
 * {@code Void.class}, then causes {@code ClassCastException}.
 * <p>
 * Scalar initializers support reference and primitive fields. The array factories select
 * a static or instance field whose declared type is a one-dimensional reference
 * or primitive array. The runtime array may have more dimensions. For example,
 * if an {@code Object[]} field holds a {@code String[][]}, each index selects a
 * {@code String[]} element of the outer array. A read at that index
 * may be {@linkplain ##performance constant-folded} to the installed
 * {@code String[]} reference. The elements of that inner array remain mutable,
 * so installing the outer reference does not make reads of the inner elements foldable.
 * The array's identity and the index identify the cached location, so fields
 * or receivers that share an array also share its cached elements. The API
 * represents primitive values by their wrapper types.
 *
 * <h2 id="field-selection">Field selection and access checks</h2>
 * The owner type token and simple field name select a field independently of the
 * computation context. A declaration in the named owner takes precedence; otherwise,
 * the nearest superclass declaration is selected. An unsuitable declaration is
 * rejected rather than skipped in favor of a superclass field.
 * <p>
 * All factories are caller-sensitive: the immediate caller's privileges determine
 * access to the owner and selected field. Array factories also check access to the
 * declared component type and the element type token, boxed if primitive. These
 * access checks are performed when the initializer is created. Invoking it does not
 * repeat them. For a protected instance field declared in a different runtime package
 * from the caller, the receiver must be an instance of the caller class or a subclass.
 * <p>
 * A field used directly as storage must be non-final and annotated with
 * {@link ReflectiveAccessOnly} in field mode ({@code arrayElements = false}).
 * An array factory instead selects a final static or instance array field annotated
 * with {@code @ReflectiveAccessOnly(arrayElements = true)}.
 * The annotation declares intent but does not establish exclusive access; the
 * {@linkplain ##access-and-storage-ownership storage-ownership requirements} still apply.
 * Creating an initializer for a static field does not initialize its declaring class.
 * Invoking {@code get} or {@code getOrCompute} on that initializer initializes the
 * declaring class if necessary, including when the field holds an array.
 *
 * <h2 id="computing-functions">Computing functions</h2>
 * An initializer returned by a factory retains the supplied computing function.
 * When computation is needed, it invokes the function on the thread calling
 * {@code getOrCompute}. The context can supply dynamic inputs without requiring
 * a new function at each invocation. Omitting the context from {@code getOrCompute}
 * is equivalent to passing {@code null}. A computing function that requires a
 * non-null context can therefore fail when invoked. A stage that observes an
 * installed value returns it without invoking its computing function.
 * <p>
 * At a stage that selects an instance field, the receiver identifies
 * the object whose field is accessed. If computation is needed, the initializer
 * passes that same object as the first argument to the computing function.
 * For an instance array field, the receiver identifies the object holding the
 * field, and the index selects an element of the array stored in that field.
 * For a static field, the receiver argument is {@code null} in both calls.
 * <p>
 * An {@link OfScalar.Computer} receives the receiver and context, and an
 * {@link OfArray.Computer} receives the receiver, index, and context, in the
 * same order as the {@code getOrCompute} overload that takes a context.
 * A lambda can use {@code _} for any
 * unused parameter.
 * <p>
 * A {@code contextType} token must represent a reference type, including an array
 * type or a value class. Primitive type tokens, including {@code void.class}, are
 * rejected with {@link IllegalArgumentException} when the initializer is created.
 * The token describes the context type or a supertype. If the computing function
 * is invoked, the supplied context must also satisfy any more specific type
 * requirements of that function, including requirements on erased type arguments.
 * <p>
 * A computing function can use the receiver's state together with context
 * supplied at the call site. For example, an instance method taking an index
 * and a context can serve as an array computer via an unbound method reference.
 * When receivers share an array, their computations for the same index still
 * share one installed element. A computation that accesses another managed
 * location must use an initializer.
 *
 * <h2 id="type-compatibility">Type compatibility</h2>
 * Each factory takes a {@code Class<? super R>} token for the result. The
 * declared field type, or the declared component type for an array initializer,
 * determines which tokens the factory accepts.
 * <ul>
 * <li>For a primitive type, the token must denote that primitive type or its
 *     wrapper class. For example, an {@code int} field or an element of an
 *     {@code int[]} field accepts only {@code int.class} and {@code Integer.class}.</li>
 * <li>For a reference type, the token must denote the declared type or one of its
 *     supertypes after erasure. For example, {@code List.class} can be used for a
 *     field of type {@code List<String>}. Array factories treat a primitive element
 *     token as its wrapper class and reject array class tokens and {@code void.class}.</li>
 * </ul>
 * The caller must ensure that both computed and preexisting stored values, boxed
 * if primitive, can be used as {@code R}. The factory cannot check erased type arguments.
 * <p>
 * A computed candidate is checked against the storage type before installation.
 * For reference storage, the candidate must be assignable to the field type or the
 * runtime array component type. An incompatible reference-field candidate throws
 * {@link ClassCastException}. An incompatible reference-array candidate throws
 * {@link ArrayStoreException}, including when the runtime component type is narrower
 * than the declared one.
 * <p>
 * For primitive storage, the candidate must be an instance of the wrapper class
 * for the storage type. A null candidate causes {@link NullPointerException}.
 * A non-null candidate of any other type causes {@link ClassCastException}.
 * The initializer unboxes the candidate before checking for the
 * {@linkplain ##uninitialized-locations reserved default value}.
 * Reads return the stored primitive value boxed in its wrapper class.
 *
 * <h2 id="uninitialized-locations">Uninitialized locations</h2>
 * The Java default value of a selected location means uninitialized:
 * {@code null} for reference fields and array elements, {@code false} for
 * {@code boolean} fields and array elements, zero for integral fields and array
 * elements, and positive zero for floating-point fields and array elements.
 * <p>
 * A computation producing this reserved value throws {@code IllegalArgumentException}
 * without publishing it. Negative floating-point zero and {@code NaN} are permitted.
 * A null-restricted reference field cannot use the {@code null} sentinel and is
 * rejected when an initializer selecting that field is created. A null-restricted
 * reference array likewise cannot use the {@code null} sentinel; accessing one of its
 * elements through an initializer throws {@code IllegalArgumentException} before
 * computation or return, even if the element already has a value.
 * <p>
 * A nullable wrapper field or array element can distinguish a computed zero or
 * {@code false} from uninitialized storage. If {@code null} is a logical result,
 * a non-null container such as {@link java.util.Optional} can represent it.
 *
 * <h2 id="publish-once">Publish once</h2>
 * Each stage of {@code getOrCompute} reads its selected location. If it observes
 * an uninitialized location, it computes a candidate and attempts to atomically replace
 * the reserved default value with that candidate. This <em>installation</em> publishes
 * the value with the {@linkplain ##memory-effects memory effects} described below.
 * <p>
 * Computations may race, but every invocation of {@code getOrCompute} that returns
 * normally returns the installed value, including an invocation whose candidate was
 * discarded. The {@code get} methods only observe the location.
 * <p>
 * If a computation throws or produces an invalid candidate, that stage fails
 * without attempting installation at its location, even if another invocation
 * installs a value there in the meantime. A throwable from the computation
 * propagates unchanged. Values installed by earlier stages remain installed.
 * If the failing stage's location remains uninitialized, a later invocation can
 * retry. Recursive access to the same uninitialized location is not detected
 * and may recurse without bound.
 *
 * <h2 id="serialized-computation">Serialized computation</h2>
 * The {@link OfScalar#getOrComputeSerialized(Object, Object, Object)} and
 * {@link OfArray#getOrComputeSerialized(Object, Object, int, Object)} methods
 * accept a monitor to serialize computation. If the initial call to {@code get}
 * returns a present {@code Optional}, the method returns the contained value
 * without checking the monitor or the context.
 * Otherwise, the monitor must be a non-null {@linkplain Objects#hasIdentity(Object)
 * identity object}. After acquiring the monitor, the caller invokes {@code getOrCompute}.
 * Each stage rechecks its own location and computes a candidate only if it observes
 * that location to be uninitialized. If every stage observes an installed value,
 * the call returns without checking the context. The caller holds the monitor
 * through the recheck and any computation and publication.
 * <p>
 * To prevent concurrent computations for a location, every invocation that can
 * initialize it must use the same monitor, including invocations through other
 * initializers or aliases of an array. Calls to {@code getOrCompute}, or serialized
 * calls using a different monitor, can still race with these computations.
 * Sharing a monitor across different locations also serializes their computations;
 * separate monitors allow independent locations to be computed concurrently.
 * Computing functions must not release the monitor, for example by calling
 * {@link Object#wait() wait} on it.
 * <p>
 * A failed computation exits the synchronized block without recording the failure.
 * A waiting or later invocation may then retry if the location remains uninitialized.
 * These methods do not detect recursive computation by the same thread.
 * Monitors are reentrant, so such computation may recurse
 * without bound. Dependencies between computations using different monitors can
 * deadlock.
 * <p>
 * The monitor is independent of the receiver and computation context and does
 * not change the identity of the cached location. Passing a monitor does not
 * itself cause the initializer to retain it after the invocation returns.
 * Acquiring and releasing the monitor have their usual memory effects; calls that
 * observe an installed value before locking do not acquire the monitor.
 *
 * <h2 id="composition">Composing initializers</h2>
 * A scalar initializer can be followed by a {@linkplain OfScalar#andThen(OfScalar)
 * scalar initializer} or an {@linkplain OfScalar#andThen(OfArray) indexed initializer}.
 * An indexed initializer can be followed by a {@linkplain OfArray#andThen(OfScalar)
 * scalar initializer} to access a field of the selected element. For example,
 * {@code entries.andThen(name).getOrCompute(catalog, index, context)} selects
 * the entry at {@code index} and then accesses its name. If two indices contain
 * the same entry, both accesses select the same name field.
 * The first stage determines the receiver requirements of the composed initializer.
 * Its installed value becomes the receiver for the next stage, which must accept
 * that value. An indexed stage also receives the index supplied by the caller.
 * The {@linkplain ##independent-indices matrix example} shows how to use two
 * indexed initializers when each needs its own index.
 * <p>
 * Both stages receive the same invocation context and must accept its type.
 * Each stage checks the context only when it needs to compute.
 * A stage that accepts and ignores any context can use {@code Object} as its
 * context type and {@code Object.class} as its token.
 * Each installed value is shared by subsequent accesses to its location, even
 * when those accesses supply a different context.
 * <p>
 * A composed {@code get} observes each stage in order. If a stage observes an
 * uninitialized location, it returns an empty {@code Optional} immediately.
 * In particular, an array index is checked only if the indexed stage is reached.
 * A composed {@code getOrCompute} computes any missing values in order. Each
 * stage publishes to its own location, which is also visible through the original
 * initializer. An exception from any stage propagates to the caller. Values
 * installed by earlier stages remain available to subsequent invocations.
 * <p>
 * The composed {@code getOrComputeSerialized} follows the
 * {@linkplain ##serialized-computation serialized computation} protocol. A hit
 * returns the observed value directly. On a miss, the supplied monitor covers
 * the recheck and any computation and publication at every stage reached.
 *
 * <h2 id="memory-effects">Memory effects</h2>
 * All access methods, including the serialized variants, read the selected location
 * with acquire semantics. A successful installation publishes the candidate with
 * release effects. An invocation that loses an installation race observes the installed value
 * with acquire effects before returning it. These effects are independent of whether
 * a field used directly as storage is declared {@code volatile}.
 * <p>
 * For each lazily initialized location, actions in the publishing thread preceding
 * publication of the installed value
 * {@linkplain java.util.concurrent##MemoryVisibility happen-before} actions
 * following an invocation in another thread that observes that value.
 * These guarantees do not impose a total order on accesses to different locations.
 * Subsequent reads of the installed value provide no additional memory ordering or
 * visibility guarantees for actions performed after publication. Publishing a
 * reference does not make later mutations of the referenced object thread-safe.
 * Failure or loss of an installation race does not by itself publish the computing
 * function's actions through the selected location. A computing function can publish
 * through other actions, including another initialization.
 *
 * <h2 id="access-and-storage-ownership">Access and storage ownership</h2>
 * The caller must safely publish any receiver, array, and preexisting values to
 * threads that use an initializer. While a field or array element is
 * managed by initializers, all reads and writes of that location must be
 * performed through those initializers. Clients, including computing functions,
 * must not read, write, or reset the location directly or through another access
 * mechanism. This requirement also applies to fields declared {@code volatile}.
 * <p>
 * The guarantees of lazy initialization apply only to accesses through an initializer. In particular,
 * plain reads can observe default or stale values and expose incompletely initialized
 * state in referenced objects. Plain reads of non-volatile {@code long} or {@code double}
 * locations may also observe torn values. Direct writes can invalidate the
 * publish-once and stability guarantees. However, multiple initializers may share a
 * storage location.
 * <p>
 * An initializer does not retain a receiver passed to {@code get} or
 * {@code getOrCompute}, though it may retain objects captured by its computing function.
 * <p>
 * For an indexed initializer, the selected {@code final} array field must contain a non-null
 * array. The array reference itself may be read normally (including reading its
 * {@code length} value); all aliases of the array remain subject to
 * the element-access restrictions above.
 *
 * <h2 id="encapsulating-lazy-initializers">Encapsulating lazy initializers</h2>
 * A class can encapsulate initializers to cache values in its own fields and arrays.
 *
 * <h3 id="scalar-caches">Scalar caches</h3>
 * The following small class caches a String in a reserved field without a
 * computation context. The initializer is shared across all instances, while each
 * instance holds its own cached value:
 * {@snippet lang = java:
 * import java.lang.invoke.ReflectiveAccessOnly;
 * import java.util.LazyInitializers;
 * import java.util.LazyInitializers.OfScalar;
 *
 * class StringCache {
 *
 *     private static final OfScalar<StringCache, Void, String> VALUE =
 *             LazyInitializers.ofField(
 *                     StringCache.class,   // Field owner
 *                     String.class,        // Field type
 *                     "value",             // Field name
 *                     Void.class,          // No computation context
 *                     (_, _) -> "Some value");  // Computing function
 *                  // (receiver, context) are both ignored
 *
 *     @ReflectiveAccessOnly
 *     private String value;
 *
 *     public String get() {
 *         return VALUE.getOrCompute(this);
 *     }
 * }
 *}
 * To supply configuration as a computation context, it is possible to add a record and
 * replace the initializer and {@code get} method with these members:
 * {@snippet lang = java:
 * record Configuration(String prefix, int number) {}
 *
 * private static final LazyInitializers.OfScalar<StringCache, Configuration, String>
 *         VALUE = LazyInitializers.ofField(
 *                 StringCache.class,   // Field owner
 *                 String.class,        // Field type
 *                 "value",             // Field name
 *                 Configuration.class, // Context type
 *                 (_, config) -> config.prefix() + config.number()); // Computing function
 *
 * public String get(Configuration config) {
 *     return VALUE.getOrCompute(this, config);
 * }
 *}
 * The first successful installation determines the value for this {@code StringCache}
 * instance; supplying a different configuration does not create a separate cached value.
 *
 * <h3 id="static-scalar-caches">Static scalar caches</h3>
 * Replacing the field, initializer, and {@code get} method in the context-free
 * {@code StringCache} with
 * the following members gives a context-free <em>static</em> cache:
 * {@snippet lang = java:
 * @ReflectiveAccessOnly
 * private static String value;
 *
 * private static final LazyInitializers.OfScalar<Void, Void, String> VALUE =
 *         LazyInitializers.ofStaticField(
 *                 StringCache.class,   // Field owner
 *                 String.class,        // Field type
 *                 "value",             // Field name
 *                 Void.class,          // No computation context
 *                 (_, _) -> "Some value"); // Computing function
 *
 * public static String get() {
 *     return VALUE.getOrCompute(null);
 * }
 *}
 *
 * <h3 id="indexed-caches">Indexed caches</h3>
 * In this example, each array element is initialized independently on first use:
 * {@snippet lang = java:
 * import java.lang.invoke.ReflectiveAccessOnly;
 * import java.util.LazyInitializers;
 * import java.util.LazyInitializers.OfArray;
 *
 * class ArrayCache {
 *
 *     private static final OfArray<ArrayCache, Void, String> ELEMENT =
 *             LazyInitializers.ofArrayField(
 *                     ArrayCache.class,   // Field owner
 *                     String.class,       // Element type
 *                     "array",            // Array field name
 *                     Void.class,         // No computation context
 *                     (_, i, _) -> "Value " + i); // Computing function
 *
 *     @ReflectiveAccessOnly(arrayElements = true)
 *     private final String[] array = new String[16];
 *
 *     public String get(int index) {
 *         return ELEMENT.getOrCompute(this, index);
 *     }
 * }
 *}
 * To store non-zero {@code int} values instead, replace the array field, initializer,
 * and {@code get} method in the context-free {@code ArrayCache} with these members.
 * The initializer represents primitive results as {@link Integer}:
 * {@snippet lang = java:
 * @ReflectiveAccessOnly(arrayElements = true)
 * private final int[] array = new int[16];
 *
 * private static final OfArray<ArrayCache, Void, Integer> ELEMENT =
 *         LazyInitializers.ofArrayField(
 *                 ArrayCache.class, // Field owner
 *                 Integer.class,    // Element type
 *                 "array",          // Field name
 *                 Void.class,       // No computation context
 *                 (_, i, _) -> i + 1); // Computing function
 *
 * public int get(int index) {
 *     return ELEMENT.getOrCompute(this, index);
 * }
 *}
 * To number entries from a starting value chosen for each cache and supply a
 * prefix at each call, keep only the {@code String[] array} field from the
 * original {@code ArrayCache}. Replace all other members with the following:
 * {@snippet lang = java:
 * private final int firstNumber;
 *
 * ArrayCache(int firstNumber) {
 *     this.firstNumber = firstNumber;
 * }
 *
 * private static final OfArray<ArrayCache, String, String>
 *         ELEMENT = LazyInitializers.ofArrayField(
 *                 ArrayCache.class, // Field owner
 *                 String.class,     // Element type
 *                 "array",          // Field name
 *                 String.class,     // Context type
 *                 ArrayCache::format); // Computing function
 *
 * private String format(int index, String prefix) {
 *     return prefix + (firstNumber + index);
 * }
 *
 * public String get(int index, String prefix) {
 *     return ELEMENT.getOrCompute(this, index, prefix);
 * }
 *}
 * When computation is needed, the initializer invokes {@code this.format(index, prefix)}
 * on the receiver passed to {@code getOrCompute}. For example, on a new
 * {@code ArrayCache(100)}, {@code get(2, "Page ")} installs {@code "Page 102"}.
 * A subsequent {@code get(2, "Item ")} returns the same cached string.
 *
 * <h3 id="lazy-array-storage">Lazily allocating the array</h3>
 * To defer allocation of the array until an element is first requested, a
 * scalar initializer can install a holder for it. Compose that initializer with an
 * indexed initializer on the holder:
 * {@snippet lang = java:
 * import java.lang.invoke.ReflectiveAccessOnly;
 * import java.util.LazyInitializers;
 * import java.util.LazyInitializers.OfArray;
 * import java.util.LazyInitializers.OfScalar;
 * import java.util.Objects;
 *
 * class LazyArrayCache {
 *
 *      private static final int SIZE = 16;
 *
 *      // Idealy, this should be a value class
 *      private static final class Storage {
 *         @ReflectiveAccessOnly(arrayElements = true)
 *         private final String[] values = new String[SIZE];
 *     }
 *
 *     @ReflectiveAccessOnly
 *     private Storage storage;
 *
 *     private static final OfScalar<LazyArrayCache, Object, Storage> STORAGE =
 *             LazyInitializers.ofField(LazyArrayCache.class, Storage.class,
 *                     "storage", Object.class, (_, _) -> new Storage());
 *
 *     private static final OfArray<Storage, String, String> ELEMENT =
 *             LazyInitializers.ofArrayField(Storage.class, String.class,
 *                     "values", String.class, (_, i, prefix) -> prefix + i);
 *
 *     private static final OfArray<LazyArrayCache, String, String> VALUES =
 *             STORAGE.andThen(ELEMENT);
 *
 *     String get(int index, String prefix) {
 *         // Reject an invalid index before allocating the backing array.
 *         Objects.checkIndex(index, SIZE);
 *         return VALUES.getOrComputeSerialized(this, this, index, prefix);
 *     }
 * }
 * }
 * On a new cache, {@code get(2, "Page ")} allocates the holder and array, then
 * installs {@code "Page 2"} at index 2. The storage computer ignores the prefix.
 * Other indices remain uninitialized and can be computed with a different prefix.
 * Using the cache as the monitor prevents concurrent misses on that cache from
 * allocating competing arrays. It also serializes computation of missing elements.
 *
 * <h3 id="independent-indices">Independent row and column indices</h3>
 * A {@code Matrix} uses one indexed initializer to select a row and another
 * to select a cell in that row. The installed row is the receiver for the
 * second initializer.
 * {@snippet lang = java:
 * import java.lang.invoke.ReflectiveAccessOnly;
 * import java.util.LazyInitializers;
 * import java.util.LazyInitializers.OfArray;
 * import java.util.Optional;
 *
 * class Matrix {
 *
 *     record Cell(int row, int column) {}
 *
 *     private static final class Row {
 *         private final int index;
 *
 *         @ReflectiveAccessOnly(arrayElements = true)
 *         private final Cell[] cells = new Cell[8];
 *
 *         Row(int index) {
 *             this.index = index;
 *         }
 *     }
 *
 *     @ReflectiveAccessOnly(arrayElements = true)
 *     private final Row[] rows = new Row[4];
 *
 *     private static final OfArray<Matrix, Void, Row> ROWS =
 *             LazyInitializers.ofArrayField(Matrix.class, Row.class, "rows",
 *                     Void.class, (_, row, _) -> new Row(row));
 *
 *     private static final OfArray<Row, Void, Cell> CELLS =
 *             LazyInitializers.ofArrayField(Row.class, Cell.class, "cells",
 *                     Void.class, (row, column, _) -> new Cell(row.index, column));
 *
 *     Optional<Cell> get(int row, int column) {
 *         return ROWS.get(this, row).flatMap(r -> CELLS.get(r, column));
 *     }
 *
 *     Cell getOrCompute(int row, int column) {
 *         Row installedRow = ROWS.getOrCompute(this, row);
 *         return CELLS.getOrCompute(installedRow, column);
 *     }
 * }
 * }
 * Both methods check the row index first and throw {@link IndexOutOfBoundsException}
 * if it is out of bounds. For a valid row index, {@code get} returns an empty
 * {@code Optional} if it observes an uninitialized row slot. Otherwise, it checks
 * the column index. {@code getOrCompute} obtains or installs the row before
 * checking the column index. If either method reaches the column check and the
 * index is out of bounds, it throws {@code IndexOutOfBoundsException} and the
 * row remains installed.
 *
 * <h3 id="static-indexed-caches">Static indexed caches</h3>
 * For the elements of a static array field, the caller supplies the index and a null
 * receiver. This example also uses a null computation context:
 * {@snippet lang = java:
 * import java.lang.invoke.ReflectiveAccessOnly;
 * import java.util.LazyInitializers;
 * import java.util.LazyInitializers.OfArray;
 *
 * class StaticArrayCache {
 *
 *     @ReflectiveAccessOnly(arrayElements = true)
 *     private static final String[] VALUES = new String[16];
 *
 *     private static final OfArray<Void, Void, String> ELEMENT =
 *             LazyInitializers.ofStaticArrayField(
 *                     StaticArrayCache.class, // Field owner
 *                     String.class,           // Element type
 *                     "VALUES",               // Array field name
 *                     Void.class,             // No computation context
 *                     (_, i, _) -> "Value " + i); // Computing function
 *
 *     public static String get(int index) {
 *         return ELEMENT.getOrCompute(null, index);
 *     }
 * }
 *}
 * To supply a context for a static array field, pass its type token to
 * {@code ofStaticArrayField} and use {@code getOrCompute(null, index, context)}.
 *
 * <h3 id="serialized-caches">Serialized caches</h3>
 * A configuration file can be read on first access and its contents cached. A private
 * monitor prevents concurrent reads during initialization; an I/O failure propagates
 * as {@code UncheckedIOException} and can be retried by a waiting or later caller:
 * {@snippet lang = java:
 * import java.io.IOException;
 * import java.io.UncheckedIOException;
 * import java.lang.invoke.ReflectiveAccessOnly;
 * import java.nio.file.Files;
 * import java.nio.file.Path;
 * import java.util.LazyInitializers;
 * import java.util.LazyInitializers.OfScalar;
 * import java.util.Objects;
 *
 * class ConfigurationText {
 *
 *     private static final OfScalar<ConfigurationText, Void, String> CONTENTS =
 *             LazyInitializers.ofField(
 *                     ConfigurationText.class,  // Field owner
 *                     String.class,             // Field type
 *                     "contents",               // Field name
 *                     Void.class,               // No computation context
 *                     (text, _) -> read(text.source)); // Computing function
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
 *         return CONTENTS.getOrComputeSerialized(monitor, this, null);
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
 * The computing function reads the path from the receiver.
 * After a successful read, the contents remain cached even if the file changes,
 * and subsequent accesses can return without acquiring the monitor.
 * <p>
 * The following example uses a scalar initializer to implement a lazy supplier
 * similar to the one returned by {@link Lazy#ofSupplier(Supplier)}. It records
 * only that initialization failed. Even the first call whose computation fails
 * throws a {@link java.util.NoSuchElementException} without the original cause.
 *
 * {@snippet lang = java:
 * private static final class LazySupplier<V> implements Supplier<V> {
 *
 *     // Singleton sentinel for errors
 *     private static final Object FAILED = new Object();
 *
 *     private static final LazyInitializers.OfScalar<
 *             LazySupplier<?>, Void, Object> VALUE =
 *             LazyInitializers.ofField(
 *                     LazySupplier.class,     // Owner type
 *                     Object.class,           // Field type
 *                     "value",                // Field name
 *                     Void.class,             // No computation context
 *                     (supplier, _) -> supplier.compute()); // Computing function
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
 *         Object result = VALUE.getOrComputeSerialized(mutex, this, null);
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
 *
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
 * <p>
 * For array elements, the JVM may fold a read when it can identify the array
 * and index as a particular initialized location. Sharing the array across
 * fields or receivers does not by itself establish this for a read through
 * another initializer.
 *
 * @implNote An initializer returned by a factory installs a candidate in a field
 *           or array element as if using
 *           {@link VarHandle#compareAndExchangeRelease VarHandle.compareAndExchangeRelease( ... )}.
 *           The exchange's witness has plain-read effects, so a losing invocation
 *           performs a separate acquire read before returning the winner.
 *           Declaring the field that holds an initializer {@code static final}
 *           gives the VM the best opportunity to optimize its use.
 *           Initializers can be used early in the VM boot sequence.
 *
 * @since 29
 *
 * @see Optional
 * @see Lazy#ofSupplier(Supplier)
 * @see Lazy#ofList(Lazy.Policy, int, IntFunction)
 * @see Lazy#ofSet(Lazy.Policy, Set, Predicate)
 * @see Lazy#ofMap(Lazy.Policy, Set, Function)
 * @jls 12.4 Initialization of Classes and Interfaces
 * @jls 17.4.5 Happens-before Order
 */
@PreviewFeature(feature = PreviewFeature.Feature.LAZY_CONSTANTS)
public final class LazyInitializers {

    // Suppresses default constructor, ensuring non-instantiability.
    private LazyInitializers() {}

    /**
     * {@return a lazy initializer for a static field}
     * <p>
     * The field is selected by {@code owner} and {@code name}. It must be static,
     * non-final, and annotated with {@link ReflectiveAccessOnly} in field mode.
     * The {@linkplain ##field-selection field selection and access rules} and
     * {@linkplain ##type-compatibility type compatibility rules} apply.
     * The returned initializer requires a null receiver.
     *
     * @param owner the type through which the field is selected
     * @param fieldType the expected field type
     * @param name the simple field name
     * @param contextType a reference type token for the context type or a supertype,
     *        or {@code Void.class} if the computing function should receive only {@code null}
     * @param computingFunction the function computing a non-default value
     * @param <C> the computation context type
     * @param <R> the result type expected by the caller
     * @throws IllegalCallerException if there is no caller frame
     * @throws IllegalArgumentException if the field cannot be found or accessed, is
     *         incompatible, is not static or is final, lacks the required annotation,
     *         is null-restricted, if {@code name} is invalid, or if {@code contextType}
     *         is a primitive type, including {@code void.class}
     * @throws NullPointerException if any argument is null
     * @since 29
     */
    @CallerSensitive
    public static <C, R> OfScalar<Void, C, R> ofStaticField(
            Class<?> owner,
            Class<? super R> fieldType,
            String name,
            Class<? super C> contextType,
            OfScalar.Computer<? super Void, ? super C, ? extends R> computingFunction) {

        final Class<?> caller = Reflection.getCallerClass();
        checkCaller(caller);
        Objects.requireNonNull(owner);
        Objects.requireNonNull(fieldType);
        checkName(name);
        checkContextType(contextType);
        Objects.requireNonNull(computingFunction);
        final Field field = findField(caller, owner, fieldType, name, true);
        checkFieldFinalState(field, false);
        checkFieldReflectiveAccessOnly(field);
        checkFieldNotNullRestricted(field);
        throw new UnsupportedOperationException();
    }

    /**
     * {@return a lazy initializer for an instance field}
     * <p>
     * The field is selected by {@code receiverType} and {@code name}. It must be
     * non-static, non-final, and annotated with {@link ReflectiveAccessOnly} in field
     * mode. The {@linkplain ##field-selection field selection and access rules} and
     * {@linkplain ##type-compatibility type compatibility rules} apply.
     * The returned initializer requires a non-null, compatible receiver.
     *
     * @param receiverType the type through which the field is selected
     * @param fieldType the expected field type
     * @param name the simple field name
     * @param contextType a reference type token for the context type or a supertype,
     *        or {@code Void.class} if the computing function should receive only {@code null}
     * @param computingFunction the function computing a non-default value
     * @param <T> the receiver type
     * @param <C> the computation context type
     * @param <R> the result type expected by the caller
     * @throws IllegalCallerException if there is no caller frame
     * @throws IllegalArgumentException if the field cannot be found or accessed, is
     *         incompatible, is static or final, lacks the required annotation,
     *         is null-restricted, if {@code name} is invalid, or if {@code contextType}
     *         is a primitive type, including {@code void.class}
     * @throws NullPointerException if any argument is null
     * @since 29
     */
    @CallerSensitive
    public static <T, C, R> OfScalar<T, C, R> ofField(
            Class<? super T> receiverType,
            Class<? super R> fieldType,
            String name,
            Class<? super C> contextType,
            OfScalar.Computer<? super T, ? super C, ? extends R> computingFunction) {

        final Class<?> caller = Reflection.getCallerClass();
        checkCaller(caller);
        Objects.requireNonNull(receiverType);
        Objects.requireNonNull(fieldType);
        checkName(name);
        checkContextType(contextType);
        Objects.requireNonNull(computingFunction);
        final Field field = findField(caller, receiverType, fieldType, name, false);
        checkFieldFinalState(field, false);
        checkFieldReflectiveAccessOnly(field);
        checkFieldNotNullRestricted(field);
        final Class<?> protectedReceiver = Modifier.isProtected(field.getModifiers())
                && !VerifyAccess.isSamePackage(caller, field.getDeclaringClass())
                ? caller : null;
        if (field.getType() == int.class) {
            return new IntFieldInitializer<>(field, receiverType, protectedReceiver,
                    contextType, computingFunction);
        }
        if (field.getType().isPrimitive()) {
            throw new UnsupportedOperationException("Unsupported field layout: " + field);
        }
        return new ReferenceFieldInitializer<>(field, receiverType, protectedReceiver,
                contextType, computingFunction);
    }

    /**
     * {@return a lazy initializer for the elements of a static array field}
     * <p>
     * The field selected by {@code owner} and {@code name} must be static and
     * final, with a one-dimensional declared array type and the annotation
     * {@code @ReflectiveAccessOnly(arrayElements = true)}.
     * The {@linkplain ##field-selection field selection and access rules} and
     * {@linkplain ##type-compatibility type compatibility rules} apply.
     * The returned initializer requires a null receiver.
     *
     * @param owner the type through which the array field is selected
     * @param arrayComponentType the expected element result type
     * @param name the simple field name
     * @param contextType a reference type token for the context type or a supertype,
     *        or {@code Void.class} if the computing function should receive only {@code null}
     * @param computingFunction the function computing a non-default element value
     * @param <C> the type of computation context
     * @param <R> the result type, boxed if the array component type is primitive
     * @throws IllegalCallerException if there is no caller frame
     * @throws IllegalArgumentException if the field cannot be found or accessed,
     *         is not static or not final, does not have a supported array type or
     *         required annotation, or if {@code arrayComponentType} is inaccessible,
     *         unsupported or incompatible, if {@code name} is invalid, or if
     *         {@code contextType} is a primitive type, including {@code void.class}
     * @throws NullPointerException if any argument is null
     * @since 29
     */
    @CallerSensitive
    public static <C, R> OfArray<Void, C, R> ofStaticArrayField(
            Class<?> owner,
            Class<? super R> arrayComponentType,
            String name,
            Class<? super C> contextType,
            OfArray.Computer<? super Void, ? super C, ? extends R> computingFunction) {

        final Class<?> caller = Reflection.getCallerClass();
        checkCaller(caller);
        Objects.requireNonNull(owner);
        Objects.requireNonNull(arrayComponentType);
        checkName(name);
        checkContextType(contextType);
        Objects.requireNonNull(computingFunction);
        final Field field = findField(caller, owner, Object.class, name, true);
        checkFieldFinalState(field, true);
        checkArrayTypes(caller, field.getType(), arrayComponentType);
        checkArrayFieldReflectiveAccessOnly(field);
        throw new UnsupportedOperationException();
    }

    /**
     * {@return a lazy initializer for the elements of an instance array field}
     * <p>
     * The field selected by {@code receiverType} and {@code name} must be
     * non-static and final, with a one-dimensional declared array type and the
     * annotation {@code @ReflectiveAccessOnly(arrayElements = true)}.
     * The {@linkplain ##field-selection field selection and access
     * rules} and {@linkplain ##type-compatibility type compatibility rules} apply.
     * The returned initializer requires a non-null, compatible receiver.
     *
     * @param receiverType the type through which the array field is selected
     * @param arrayComponentType the expected element result type
     * @param name the simple field name
     * @param contextType a reference type token for the context type or a supertype,
     *        or {@code Void.class} if the computing function should receive only {@code null}
     * @param computingFunction the function computing a non-default element value
     * @param <T> the receiver type
     * @param <C> the computation context type
     * @param <R> the result type, boxed if the array component type is primitive
     * @throws IllegalCallerException if there is no caller frame
     * @throws IllegalArgumentException if the field cannot be found or accessed, is
     *         static or not final, does not have a supported array type or required annotation,
     *         or if {@code arrayComponentType} is inaccessible, unsupported or
     *         incompatible, if {@code name} is invalid, or if {@code contextType}
     *         is a primitive type, including {@code void.class}
     * @throws NullPointerException if any argument is null
     * @since 29
     */
    @CallerSensitive
    public static <T, C, R> OfArray<T, C, R> ofArrayField(
            Class<? super T> receiverType,
            Class<? super R> arrayComponentType,
            String name,
            Class<? super C> contextType,
            OfArray.Computer<? super T, ? super C, ? extends R> computingFunction) {

        final Class<?> caller = Reflection.getCallerClass();
        checkCaller(caller);
        Objects.requireNonNull(receiverType);
        Objects.requireNonNull(arrayComponentType);
        checkName(name);
        checkContextType(contextType);
        Objects.requireNonNull(computingFunction);
        final Field field = findField(caller, receiverType, Object.class, name, false);
        checkFieldFinalState(field, true);
        checkArrayTypes(caller, field.getType(), arrayComponentType);
        checkArrayFieldReflectiveAccessOnly(field);
        final Class<?> protectedReceiver = Modifier.isProtected(field.getModifiers())
                && !VerifyAccess.isSamePackage(caller, field.getDeclaringClass())
                ? caller : null;
        if (field.getType().componentType().isPrimitive()) {
            throw new UnsupportedOperationException("Unsupported array type: " + field);
        }
        return new ReferenceArrayInitializer<>(field, receiverType, protectedReceiver,
                contextType, computingFunction);
    }

    /**
     * A scalar initializer for a static or instance field, with an optional computation
     * context. All normally returning calls to {@link #getOrCompute(Object, Object)}
     * selecting the same field location return the same installed value, regardless
     * of context. {@link #get(Object)} observes the field without computing.
     * <p>
     * Supply a non-null, compatible receiver if the first stage selects an
     * instance field, or {@code null} if it selects a static field. See
     * {@linkplain LazyInitializers##access-shapes Locations and access shapes}
     * for the receiver and context requirements and
     * {@linkplain LazyInitializers##composition Composing initializers} for how
     * they apply to each stage of a composition.
     *
     * @param <T> the receiver type of the first stage, or {@code Void} if it selects a static field
     * @param <C> the computation context type, or {@code Void} for a null-only context
     * @param <R> the type through which the initializer returns the installed value.
     *        Primitive values are boxed in their corresponding wrapper class. For a
     *        composed initializer, {@code R} may be a supertype of the final stage's result type.
     * @since 29
     */
    public sealed interface OfScalar<T, C, R> permits ScalarImpl {
        /**
         * {@return an optional containing the observed non-default value, boxed if
         * primitive, or an empty optional if any stage observes the reserved default}
         * <p>
         * The method reads each field it reaches with acquire semantics and stops
         * at the first uninitialized field, without computing a value.
         * @param receiver the receiver for the first stage, or {@code null} if that
         *        stage selects a static field
         * @throws NullPointerException if the first stage selects an instance field
         *         and {@code receiver} is null
         * @throws ClassCastException if a stage receives an incompatible receiver
         *         or its receiver violates a protected access restriction,
         *         or if a stage selecting a static field receives a non-null receiver
         */
        Optional<R> get(T receiver);

        /**
         * {@return the installed non-default value, boxed if primitive, computing it
         * with a null context if necessary}
         * Equivalent to {@link #getOrCompute(Object, Object) getOrCompute(receiver, null)}.
         *
         * @param receiver the receiver for the first stage, or {@code null} if that
         *        stage selects a static field
         * @throws NullPointerException under the conditions specified for {@link #getOrCompute(Object, Object)}
         * @throws ClassCastException under the conditions specified for {@link #getOrCompute(Object, Object)}
         * @throws IllegalArgumentException under the conditions specified for {@link #getOrCompute(Object, Object)}
         * @since 29
         */
        default R getOrCompute(T receiver) {
            return getOrCompute(receiver, null);
        }

        /**
         * {@return the installed non-default value, boxed if primitive, computing
         * it if necessary}
         * <p>
         * For an initializer returned by a field factory, the computing function
         * receives the receiver and context supplied to this invocation.
         * The context is not part of the storage location.
         * @param receiver the receiver for the first stage, or {@code null} if that
         *        stage selects a static field
         * @param context the computation context, possibly {@code null}, checked
         *        only when the computing function is about to be invoked
         * @throws NullPointerException if the first stage selects an instance field
         *         and {@code receiver} is null, or if a stage computes a null candidate
         *         for a primitive field
         * @throws ClassCastException if a stage receives an incompatible receiver
         *         or its receiver violates a protected access restriction,
         *         if a stage selecting a static field receives a non-null receiver,
         *         if a stage needs to compute and the context violates its
         *         {@linkplain LazyInitializers##access-shapes context restrictions},
         *         or if a stage computes a non-null candidate that is incompatible
         *         with a reference field or has the wrong
         *         {@linkplain LazyInitializers##type-compatibility wrapper class} for a primitive field
         * @throws IllegalArgumentException if a stage computes the
         *         {@linkplain LazyInitializers##uninitialized-locations reserved default value}
         *         for its field (after unboxing for a primitive field)
         */
        R getOrCompute(T receiver, C context);

        /**
         * {@return the installed non-default value, computing it under the supplied
         * monitor if necessary}
         * <p>
         * This method follows the {@linkplain LazyInitializers##serialized-computation
         * serialized-computation protocol}. Argument restrictions, candidate checks,
         * and computation failures are as specified for {@link #getOrCompute(Object, Object)}.
         *
         * @implSpec This implementation first invokes {@link #get(Object)}.
         *           If a value is observed, it returns that value directly. Otherwise,
         *           it invokes {@code getOrCompute} while synchronized on
         *           {@code monitor}, holding the monitor through publication or
         *           exceptional completion.
         * @param monitor the monitor to acquire if the initial read finds no value
         * @param receiver the receiver for the first stage, or {@code null} if that
         *        stage selects a static field
         * @param context the computation context, possibly {@code null}, checked
         *        only when the computing function is about to be invoked
         * @throws NullPointerException if the initial read finds no value and
         *         {@code monitor} is null, or if the first stage
         *         selects an instance field and {@code receiver} is null, or if a stage
         *         computes a null candidate for a primitive field
         * @throws IdentityException if the initial read finds no value and
         *         {@code monitor} is a value object
         * @throws ClassCastException under the conditions specified for
         *         {@link #getOrCompute(Object, Object)}
         * @throws IllegalArgumentException under the conditions specified for
         *         {@link #getOrCompute(Object, Object)}
         * @since 29
         */
        default R getOrComputeSerialized(Object monitor, T receiver, C context) {
            Optional<R> observed = get(receiver);
            if (observed.isPresent()) {
                return observed.get();
            }

            synchronized (monitor) {
                // Rechecks the location before computing.
                // Any successful candidate is published before unlocking.
                return getOrCompute(receiver, context);
            }
        }

        /**
         * {@return a scalar initializer that uses this initializer's installed value
         * as the receiver for {@code next}}
         * The composed initializer passes its invocation context to both stages,
         * as described under
         * {@linkplain LazyInitializers##composition Composing initializers}.
         *
         * @implSpec The returned initializer's {@code get} observes the first stage
         * and, if a value is present, calls {@code next.get} on that value.
         * Its {@code getOrCompute} is equivalent to the following, where
         * {@code first} is this initializer:
         * {@code next.getOrCompute(first.getOrCompute(receiver, context), context)}.
         *
         * @param next the scalar initializer to apply to the installed value
         * @param <D> the invocation context type accepted by both initializers
         * @param <V> the result type of the composed initializer, which may be
         *        a supertype of the final stage's result type
         * @throws NullPointerException if {@code next} is null
         * @since 29
         */
        default <D extends C, V> OfScalar<T, D, V> andThen(
                OfScalar<? super R, ? super D, ? extends V> next) {
            Objects.requireNonNull(next);
            return new ScalarImpl<>() {
                @Override
                public Optional<V> get(T receiver) {
                    return OfScalar.this.get(receiver).flatMap(next::get);
                }

                @Override
                public V getOrCompute(T receiver, D context) {
                    R intermediate = OfScalar.this.getOrCompute(receiver, context);
                    return next.getOrCompute(intermediate, context);
                }
            };
        }

        /**
         * {@return an indexed initializer that uses this initializer's installed value
         * as the receiver for {@code next}}
         * The composed initializer passes its invocation context to both stages
         * and its index to {@code next}, as described under
         * {@linkplain LazyInitializers##composition Composing initializers}.
         *
         * @implSpec The returned initializer's {@code get} observes the first stage
         * and, if a value is present, calls {@code next.get} with that value and
         * the index. Its {@code getOrCompute} is equivalent to the following,
         * where {@code first} is this initializer:
         * {@code next.getOrCompute(first.getOrCompute(receiver, context), index, context)}.
         *
         * @param next the indexed initializer to apply to the installed value
         * @param <D> the invocation context type accepted by both initializers
         * @param <V> the result type of the composed initializer, which may be
         *        a supertype of the final stage's result type
         * @throws NullPointerException if {@code next} is null
         * @since 29
         */
        default <D extends C, V> OfArray<T, D, V> andThen(
                OfArray<? super R, ? super D, ? extends V> next) {
            Objects.requireNonNull(next);
            return new ArrayImpl<>() {
                @Override
                public Optional<V> get(T receiver, int index) {
                    return OfScalar.this.get(receiver).flatMap(value -> next.get(value, index));
                }

                @Override
                public V getOrCompute(T receiver, int index, D context) {
                    R intermediate = OfScalar.this.getOrCompute(receiver, context);
                    return next.getOrCompute(intermediate, index, context);
                }
            };
        }

        /**
         * Computes a candidate field value from the receiver and context. It may
         * be invoked more than once for the same field location, including concurrently.
         *
         * @param <T> the receiver type, or {@code Void} for a static field
         * @param <C> the type of computation context
         * @param <R> the type of candidate values
         * @since 29
         */
        @FunctionalInterface
        interface Computer<T, C, R> {
            /**
             * {@return a non-default candidate value}
             *
             * @param receiver the object holding the field, or {@code null} for a static field
             * @param context the computation context, possibly {@code null}.
             *        An initializer created with {@code Void.class} as its context
             *        type always passes {@code null}.
             */
            R compute(T receiver, C context);
        }
    }

    /**
     * An indexed initializer with an optional computation context.
     * For an initializer returned by an array factory, the array referenced by the
     * selected field and the index identify the element location. A composed
     * initializer may select a field of the installed element. All normally returning calls to
     * {@link #getOrCompute(Object, int, Object)} selecting the same location return
     * the same installed value, regardless of context. Different fields or receivers
     * may share an array and thus share its installed element values.
     * {@link #get(Object, int)} observes the selected value without computing.
     * <p>
     * Supply a non-null, compatible receiver if the first stage selects an
     * instance field, or {@code null} if it selects a static field. See
     * {@linkplain LazyInitializers##access-shapes Locations and access shapes}
     * for the receiver and context requirements and
     * {@linkplain LazyInitializers##composition Composing initializers} for how
     * they apply to each stage of a composition.
     *
     * @param <T> the receiver type of the first stage, or {@code Void} if it selects a static field
     * @param <C> the computation context type, or {@code Void} for a null-only context
     * @param <R> the type through which the initializer returns the installed value.
     *        Primitive values are boxed in their corresponding wrapper class. For a
     *        composed initializer, {@code R} may be a supertype of the final stage's result type.
     * @since 29
     */
    public sealed interface OfArray<T, C, R> permits ArrayImpl {
        /**
         * {@return an optional containing the observed non-default value, boxed
         * if primitive, or an empty optional if a read observes the default}
         * <p>
         * Each location is read with acquire semantics without computing a value.
         * The index is checked when the indexed stage is reached.
         * @param receiver the receiver for the first stage, or {@code null} if that
         *        stage selects a static field
         * @param index the index of the selected element
         * @throws NullPointerException if the first stage selects an instance field
         *         and {@code receiver} is null, or if the indexed stage is reached
         *         and its array field is null
         * @throws IndexOutOfBoundsException if the indexed stage is reached and
         *         the index is outside its array
         * @throws IllegalArgumentException if the indexed stage is reached and its array is
         *         {@linkplain LazyInitializers##uninitialized-locations null-restricted}
         * @throws ClassCastException if a stage receives an incompatible receiver
         *         or its receiver violates a protected access restriction,
         *         or if a stage selecting a static field receives a non-null receiver
         */
        Optional<R> get(T receiver, int index);

        /**
         * {@return the installed non-default value, boxed if primitive, computing it
         * with a null context if necessary}
         * Equivalent to {@link #getOrCompute(Object, int, Object) getOrCompute(receiver, index, null)}.
         *
         * @param receiver the receiver for the first stage, or {@code null} if that
         *        stage selects a static field
         * @param index the index of the selected element
         * @throws NullPointerException under the conditions specified for {@link #getOrCompute(Object, int, Object)}
         * @throws IndexOutOfBoundsException under the conditions specified for {@link #getOrCompute(Object, int, Object)}
         * @throws IllegalArgumentException under the conditions specified for {@link #getOrCompute(Object, int, Object)}
         * @throws ClassCastException under the conditions specified for {@link #getOrCompute(Object, int, Object)}
         * @throws ArrayStoreException under the conditions specified for {@link #getOrCompute(Object, int, Object)}
         * @since 29
         */
        default R getOrCompute(T receiver, int index) {
            return getOrCompute(receiver, index, null);
        }

        /**
         * {@return the installed non-default value, boxed if primitive,
         * computing it if necessary}
         * <p>
         * For an initializer returned by an array factory, the computing function
         * receives the receiver, index, and context supplied to this invocation. The array and index
         * identify the storage location.
         * @param receiver the receiver for the first stage, or {@code null} if that
         *        stage selects a static field
         * @param index the index of the selected element
         * @param context the computation context, possibly {@code null}, checked
         *        only when the computing function is about to be invoked
         * @throws NullPointerException if the first stage selects an instance field
         *         and {@code receiver} is null, if the indexed stage is reached and
         *         its array field is null, or if a stage computes a null candidate
         *         for primitive storage
         * @throws IndexOutOfBoundsException if the indexed stage is reached and
         *         the index is outside its array
         * @throws IllegalArgumentException if the indexed stage is reached and its array is
         *         {@linkplain LazyInitializers##uninitialized-locations null-restricted},
         *         or if a stage computes the reserved default value for its location
         *         (after unboxing for primitive storage)
         * @throws ClassCastException if a stage receives an incompatible receiver
         *         or its receiver violates a protected access restriction,
         *         if a stage selecting a static field receives a non-null receiver,
         *         if computation is needed and the context violates the
         *         {@linkplain LazyInitializers##access-shapes context restrictions},
         *         or if a stage computes a non-null candidate that is incompatible
         *         with a reference field or has the wrong
         *         {@linkplain LazyInitializers##type-compatibility wrapper class} for primitive storage
         * @throws ArrayStoreException if the computed candidate is incompatible
         *         with the runtime component type of a reference array
         */
        R getOrCompute(T receiver, int index, C context);

        /**
         * {@return the installed non-default value, computing it under the
         * supplied monitor if necessary}
         * <p>
         * This method follows the {@linkplain LazyInitializers##serialized-computation
         * serialized-computation protocol}. Argument restrictions, candidate checks,
         * and computation failures are as specified for {@link #getOrCompute(Object, int, Object)}.
         *
         * @implSpec This implementation first invokes {@link #get(Object, int)}.
         *           If a value is observed, it returns that value directly. Otherwise,
         *           it invokes {@code getOrCompute} while synchronized on
         *           {@code monitor}, holding the monitor through publication or
         *           exceptional completion.
         * @param monitor the monitor to acquire if the initial read finds no value
         * @param receiver the receiver for the first stage, or {@code null} if that
         *        stage selects a static field
         * @param index the index of the selected element
         * @param context the computation context, possibly {@code null}, checked
         *        only when the computing function is about to be invoked
         * @throws NullPointerException if the initial read finds no value and
         *         {@code monitor} is null, if the first stage
         *         selects an instance field and {@code receiver} is null, if the indexed
         *         stage is reached and its array field is null, or if a stage
         *         computes a null candidate for primitive storage
         * @throws IdentityException if the initial read finds no value and
         *         {@code monitor} is a value object
         * @throws IndexOutOfBoundsException if the indexed stage is reached and
         *         the index is outside its array
         * @throws IllegalArgumentException under the conditions specified for
         *         {@link #getOrCompute(Object, int, Object)}
         * @throws ClassCastException under the conditions specified for
         *         {@link #getOrCompute(Object, int, Object)}
         * @throws ArrayStoreException if the computed candidate is incompatible
         *         with the runtime component type of a reference array
         * @since 29
         */
        default R getOrComputeSerialized(Object monitor, T receiver, int index, C context) {
            Optional<R> observed = get(receiver, index);
            if (observed.isPresent()) {
                return observed.get();
            }

            synchronized (monitor) {
                // Rechecks the location before computing.
                // Any successful candidate is published before unlocking.
                return getOrCompute(receiver, index, context);
            }
        }

        /**
         * {@return an indexed initializer that uses this initializer's installed value
         * at the supplied index as the receiver for {@code next}}
         * The composed initializer passes its invocation context to both stages
         * and its index to this initializer, as described under
         * {@linkplain LazyInitializers##composition Composing initializers}.
         *
         * @implSpec The returned initializer's {@code get} observes the first stage
         * at the supplied index and, if a value is present, calls {@code next.get}
         * on that value. Its {@code getOrCompute} is equivalent to the following,
         * where {@code first} is this initializer:
         * {@code next.getOrCompute(first.getOrCompute(receiver, index, context), context)}.
         *
         * @param next the scalar initializer to apply to the installed value
         * @param <D> the invocation context type accepted by both initializers
         * @param <V> the result type of the composed initializer, which may be
         *        a supertype of the final stage's result type
         * @throws NullPointerException if {@code next} is null
         * @since 29
         */
        default <D extends C, V> OfArray<T, D, V> andThen(
                OfScalar<? super R, ? super D, ? extends V> next) {
            Objects.requireNonNull(next);
            return new ArrayImpl<>() {
                @Override
                public Optional<V> get(T receiver, int index) {
                    return OfArray.this.get(receiver, index).flatMap(next::get);
                }

                @Override
                public V getOrCompute(T receiver, int index, D context) {
                    R intermediate = OfArray.this.getOrCompute(receiver, index, context);
                    return next.getOrCompute(intermediate, context);
                }
            };
        }

        /**
         * Computes a candidate array element from the receiver, index, and context.
         * It may be invoked more than once for the same element, including concurrently.
         *
         * @param <T> the receiver type, or {@code Void} for a static field
         * @param <C> the type of computation context
         * @param <R> the type of candidate values
         * @since 29
         */
        @FunctionalInterface
        interface Computer<T, C, R> {
            /**
             * {@return a non-default candidate value}
             * @param receiver the object holding the field, or {@code null} for a static field
             * @param index the index of the selected element
             * @param context the computation context, possibly {@code null}.
             *        An initializer created with {@code Void.class} as its context
             *        type always passes {@code null}.
             */
            R compute(T receiver, int index, C context);
        }
    }

    // Package-private bases for direct and composed implementations.
    non-sealed interface ScalarImpl<T, C, R> extends OfScalar<T, C, R> {}

    non-sealed interface ArrayImpl<T, C, R> extends OfArray<T, C, R> {}

    @TrustFinalFields
    private abstract static class InstanceInitializer<T, C> {
        static final Unsafe U = Unsafe.getUnsafe();
        final long offset;
        private final Class<? super T> receiverType;
        private final Class<?> protectedReceiver;
        final Class<? super C> contextType;

        InstanceInitializer(Field field, Class<? super T> receiverType,
                            Class<?> protectedReceiver, Class<? super C> contextType) {
            this.offset = U.objectFieldOffset(field);
            this.receiverType = receiverType;
            this.protectedReceiver = protectedReceiver;
            this.contextType = contextType;
        }

        final T checkedReceiver(T receiver) {
            receiverType.cast(Objects.requireNonNull(receiver));
            if (protectedReceiver != null) {
                protectedReceiver.cast(receiver);
            }
            return receiver;
        }
    }

    @TrustFinalFields
    private abstract static class InstanceFieldInitializer<T, C, R> extends InstanceInitializer<T, C>
            implements ScalarImpl<T, C, R> {
        private final OfScalar.Computer<? super T, ? super C, ? extends R> computer;

        InstanceFieldInitializer(Field field, Class<? super T> receiverType,
                                 Class<?> protectedReceiver, Class<? super C> contextType,
                                 OfScalar.Computer<? super T, ? super C, ? extends R> computer) {
            super(field, receiverType, protectedReceiver, contextType);
            this.computer = computer;
        }

        final R compute(T receiver, C context) {
            contextType.cast(context);
            return computer.compute(receiver, context);
        }
    }

    private static final class IntFieldInitializer<T, C, R> extends InstanceFieldInitializer<T, C, R> {
        IntFieldInitializer(Field field, Class<? super T> receiverType,
                            Class<?> protectedReceiver, Class<? super C> contextType,
                            OfScalar.Computer<? super T, ? super C, ? extends R> computer) {
            super(field, receiverType, protectedReceiver, contextType, computer);
        }

        @Override
        public Optional<R> get(T receiver) {
            int value = U.getIntAcquire(checkedReceiver(receiver), offset);
            return value == 0 ? Optional.empty() : Optional.of(box(value));
        }

        @Override
        @ForceInline
        public R getOrCompute(T receiver, C context) {
            int value = U.getIntAcquire(checkedReceiver(receiver), offset);
            return box(value == 0 ? computeAndInstall(receiver, context) : value);
        }

        private int computeAndInstall(T receiver, C context) {
            int candidate = (Integer) compute(receiver, context);
            if (candidate == 0) {
                throw new IllegalArgumentException("Cannot install zero in an int field");
            }
            if (U.compareAndExchangeIntRelease(receiver, offset, 0, candidate) == 0) {
                return candidate;
            }
            // Acquire the winning installation before returning it.
            return U.getIntAcquire(receiver, offset);
        }

        @SuppressWarnings("unchecked") // The factory accepts only int.class or Integer.class here.
        private R box(int value) {
            return (R) Integer.valueOf(value);
        }
    }

    @TrustFinalFields
    private static final class ReferenceFieldInitializer<T, C, R> extends InstanceFieldInitializer<T, C, R> {
        private final Class<?> storageType;
        private final int layout;
        private final Object flatPublicationLock;

        ReferenceFieldInitializer(Field field, Class<? super T> receiverType,
                                  Class<?> protectedReceiver, Class<? super C> contextType,
                                  OfScalar.Computer<? super T, ? super C, ? extends R> computer) {
            super(field, receiverType, protectedReceiver, contextType, computer);
            this.storageType = field.getType();
            this.layout = U.fieldLayout(field);
            this.flatPublicationLock = layout == Unsafe.NON_FLAT_LAYOUT ? null
                    : FlatPublicationLocks.BY_CLASS.get(field.getDeclaringClass());
        }

        @Override
        public Optional<R> get(T receiver) {
            return Optional.ofNullable(readValue(checkedReceiver(receiver)));
        }

        @Override
        @ForceInline
        public R getOrCompute(T receiver, C context) {
            R observed = readValue(checkedReceiver(receiver));
            if (observed != null) {
                return observed;
            }
            return computeAndInstall(receiver, context);
        }

        private R computeAndInstall(T receiver, C context) {
            R candidate = compute(receiver, context);
            if (candidate == null) {
                throw new IllegalArgumentException("Cannot install null in a reference field");
            }
            storageType.cast(candidate);
            if (layout != Unsafe.NON_FLAT_LAYOUT) {
                // Multiple initializers can select this field. Coordinate just the
                // installation, leaving the user's computation outside the lock.
                synchronized (flatPublicationLock) {
                    R winner = readValue(receiver);
                    if (winner != null) {
                        return winner;
                    }
                    U.putFlatValueRelease(receiver, offset, layout, storageType, candidate);
                    return candidate;
                }
            }
            if (U.compareAndExchangeReferenceRelease(receiver, offset, null, candidate) == null) {
                return candidate;
            }
            // The release exchange's witness has only plain-read effects.
            return readValue(receiver);
        }

        @SuppressWarnings("unchecked") // The caller guarantees that installed values are usable as R.
        private R readValue(T receiver) {
            // A mutable nullable flat field supports atomic reads of the whole value.
            return (R) (layout == Unsafe.NON_FLAT_LAYOUT
                    ? U.getReferenceAcquire(receiver, offset)
                    : U.getFlatValueAcquire(receiver, offset, layout, storageType));
        }
    }

    private static final class FlatPublicationLocks {
        static final ClassValue<Object> BY_CLASS = new ClassValue<>() {
            @Override
            protected Object computeValue(Class<?> type) {
                return new Object();
            }
        };
    }

    @TrustFinalFields
    private static final class ReferenceArrayInitializer<T, C, R> extends InstanceInitializer<T, C>
            implements ArrayImpl<T, C, R> {
        private final OfArray.Computer<? super T, ? super C, ? extends R> computer;

        ReferenceArrayInitializer(Field field, Class<? super T> receiverType,
                                  Class<?> protectedReceiver, Class<? super C> contextType,
                                  OfArray.Computer<? super T, ? super C, ? extends R> computer) {
            super(field, receiverType, protectedReceiver, contextType);
            this.computer = computer;
        }

        @Override
        public Optional<R> get(T receiver, int index) {
            Object[] array = checkedArray(receiver, index);
            return Optional.ofNullable(read(array, index));
        }

        @Override
        @ForceInline
        public R getOrCompute(T receiver, int index, C context) {
            Object[] array = checkedArray(receiver, index);
            R observed = read(array, index);
            if (observed != null) {
                return observed;
            }
            return computeAndInstall(receiver, index, context, array);
        }

        private R computeAndInstall(T receiver, int index, C context, Object[] array) {
            contextType.cast(context);
            R candidate = computer.compute(receiver, index, context);
            if (candidate == null) {
                throw new IllegalArgumentException("Cannot install null in a reference array");
            }
            Class<?> componentType = array.getClass().componentType();
            if (!componentType.isInstance(candidate)) {
                throw new ArrayStoreException(candidate.getClass().getTypeName());
            }
            if (ValueClass.isFlatArray(array)) {
                // Initializers for different fields can alias the same array.
                synchronized (FlatPublicationLocks.BY_CLASS.get(array.getClass())) {
                    R winner = read(array, index);
                    if (winner != null) {
                        return winner;
                    }
                    U.putFlatValueRelease(array, flatOffset(array, index), U.arrayLayout(array), componentType, candidate);
                    return candidate;
                }
            }
            if (U.compareAndExchangeReferenceRelease(array, referenceOffset(index), null, candidate) == null) {
                return candidate;
            }
            return read(array, index);
        }

        private Object[] checkedArray(T receiver, int index) {
            Object[] array = (Object[]) U.getReference(checkedReceiver(receiver), offset);
            Objects.checkIndex(index, array.length);
            if (ValueClass.isNullRestrictedArray(array)) {
                throw new IllegalArgumentException("Array elements must be nullable");
            }
            return array;
        }

        private static long referenceOffset(int index) {
            return Unsafe.ARRAY_OBJECT_BASE_OFFSET + (long) index * Unsafe.ARRAY_OBJECT_INDEX_SCALE;
        }

        private static long flatOffset(Object[] array, int index) {
            return U.arrayInstanceBaseOffset(array) + (long) index * U.arrayInstanceIndexScale(array);
        }

        @SuppressWarnings("unchecked") // The caller guarantees that installed values are usable as R.
        private R read(Object[] array, int index) {
            if (ValueClass.isFlatArray(array)) {
                return (R) U.getFlatValueAcquire(array, flatOffset(array, index),
                        U.arrayLayout(array), array.getClass().componentType());
            }
            return (R) U.getReferenceAcquire(array, referenceOffset(index));
        }
    }
}
