/*
 * Copyright (c) 2025, 2026, Oracle and/or its affiliates. All rights reserved.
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

import jdk.internal.misc.Unsafe;
import jdk.internal.util.ImmutableBitSetPredicate;
import jdk.internal.vm.annotation.AOTSafeClassInitializer;
import jdk.internal.vm.annotation.ForceInline;
import jdk.internal.vm.annotation.Stable;

import java.lang.reflect.Array;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;
import java.util.function.Predicate;

/**
 * Container class for lazy collections implementations. Not part of the public API.
 */
@AOTSafeClassInitializer
final class LazyCollections {

    /**
     * No instances.
     */
    private LazyCollections() { }

    // Unsafe allows LazyCollection classes to be used early in the boot sequence
    private static final Unsafe UNSAFE = Unsafe.getUnsafe();

    @jdk.internal.vm.annotation.TrustFinalFields
    @jdk.internal.ValueBased
    static final class LazyList<E> extends AbstractLazyList<E> {

        @Stable
        private final E[] elements;
        private final FunctionHolder<IntFunction<? extends E>> functionHolder;
        private final Mutexes mutexes;
        private final Throwables throwables;

        private LazyList(Lazy.Mode mode, int size, IntFunction<? extends E> computingFunction) {
            this.elements = newGenericArray(size);
            this.functionHolder = new FunctionHolder<>(computingFunction, size);
            this.mutexes = new Mutexes(size);
            this.throwables = mode == Lazy.Mode.INITIALIZATION ? new Throwables(size) : null;
            super(size);
        }

        @ForceInline
        @Override
        public E get(int i) {
            final E e = contentsAcquire(offsetFor(Objects.checkIndex(i, size)));
            return (e != null) ? e : getSlowPath(i);
        }

        private E getSlowPath(int i) {
            return orElseComputeSlowPath(elements, i, mutexes, throwables, i, functionHolder, IntFunction::apply);
        }

        @SuppressWarnings("unchecked")
        @ForceInline
        private E contentsAcquire(long offset) {
            return (E) UNSAFE.getReferenceAcquire(elements, offset);
        }
    }

    @jdk.internal.vm.annotation.TrustFinalFields
    abstract static class AbstractLazyList<E> extends ImmutableCollections.AbstractImmutableList<E> {
        final int size;

        AbstractLazyList(int size) {
            this.size = size;
        }

        @Override public boolean  isEmpty() { return size == 0; }
        @Override public int      size() { return size; }
        @Override public Object[] toArray() { return copyInto(new Object[size]); }

        @Override
        @SuppressWarnings("unchecked")
        public <T> T[] toArray(T[] a) {
            if (a.length < size) {
                // Make a new array of a's runtime type, but my contents:
                T[] n = (T[]) Array.newInstance(a.getClass().getComponentType(), size);
                return copyInto(n);
            }
            copyInto(a);
            if (a.length > size) {
                a[size] = null; // null-terminate
            }
            return a;
        }

        @Override
        public int indexOf(Object o) {
            Objects.requireNonNull(o);
            for (int i = 0; i < size; i++) {
                if (Objects.equals(o, get(i))) {
                    return i;
                }
            }
            return -1;
        }

        @Override
        public int lastIndexOf(Object o) {
            Objects.requireNonNull(o);
            for (int i = size - 1; i >= 0; i--) {
                if (Objects.equals(o, get(i))) {
                    return i;
                }
            }
            return -1;
        }

        @SuppressWarnings("unchecked")
        private <T> T[] copyInto(Object[] a) {
            for (int i = 0; i < size; i++) {
                a[i] = get(i);
            }
            return (T[]) a;
        }

    }

    @FunctionalInterface
    private interface IndexedFunction<K, V> {
        V apply(K key, int index);
    }

    private static final class PlainValues<K, V> implements IndexedFunction<K, V> {
        @Stable
        private final V[] values;
        private IndexedFunction<K, V> function;
        private int remaining;

        PlainValues(int size, int backingSize, IndexedFunction<K, V> function) {
            values = newGenericArray(backingSize);
            this.function = size == 0 ? null : function;
            remaining = size;
        }

        @Override
        public V apply(K key, int index) {
            V installed = values[index];
            return installed != null ? installed : compute(key, index);
        }

        private V compute(K key, int index) {
            V candidate = Objects.requireNonNull(function.apply(key, index));
            // A nested computation on this thread may already have installed a value.
            V installed = values[index];
            if (installed != null) {
                return installed;
            }
            values[index] = candidate;
            if (--remaining == 0) {
                function = null;
            }
            return candidate;
        }
    }

    private static final class PublishingValues<K, V> implements IndexedFunction<K, V> {
        @Stable
        private final V[] values;
        private final FunctionHolder<IndexedFunction<K, V>> functionHolder;

        PublishingValues(int size, int backingSize, IndexedFunction<K, V> function) {
            values = newGenericArray(backingSize);
            functionHolder = new FunctionHolder<>(function, size);
        }

        @Override
        @SuppressWarnings("unchecked")
        public V apply(K key, int index) {
            long offset = offsetFor(index);
            V installed = (V) UNSAFE.getReferenceAcquire(values, offset);
            if (installed != null) {
                return installed;
            }
            // Snapshot the function before rechecking for an installed value. A null function
            // means the last installation has completed, including for this index.
            var function = functionHolder.function();
            installed = (V) UNSAFE.getReferenceAcquire(values, offset);
            if (installed != null) {
                return installed;
            }
            V candidate = Objects.requireNonNull(function.apply(key, index));
            // Another thread, or a nested computation on this thread, may have won.
            installed = (V) UNSAFE.compareAndExchangeReference(values, offset, null, candidate);
            if (installed != null) {
                return installed;
            }
            functionHolder.countDown();
            return candidate;
        }

    }

    @jdk.internal.vm.annotation.TrustFinalFields
    @jdk.internal.ValueBased
    private static final class IndexedLazyList<E> extends AbstractLazyList<E> {
        private final IndexedFunction<Void, E> values;

        IndexedLazyList(int size, IndexedFunction<Void, E> values) {
            super(size);
            this.values = values;
        }

        @Override
        public E get(int index) {
            return values.apply(null, Objects.checkIndex(index, size));
        }
    }

    @jdk.internal.vm.annotation.TrustFinalFields
    private static final class LazyEnumMap<K extends Enum<K>, V>
            extends AbstractLazyMap<K, V> {

        private final Class<K> enumType;
        // We are using a wrapper class here to be able to use a min value of zero that
        // is also stable.
        private final Integer min;
        private final IntPredicate member;

        public LazyEnumMap(Lazy.Mode mode, Set<K> set,
                           Class<K> enumType,
                           int min,
                           int backingSize,
                           IntPredicate member,
                           Function<? super K, ? extends V> computingFunction) {
            this.enumType = enumType;
            this.min = min;
            this.member = member;
            super(mode, set, backingSize, computingFunction);
        }

        @Override
        @ForceInline
        public boolean containsKey(Object o) {
            return enumType.isAssignableFrom(o.getClass())
                    && member.test(((Enum<?>) o).ordinal());
        }

        @Override
        K storedKey(Object key) {
            return containsKey(key) ? enumType.cast(key) : null;
        }

        @ForceInline
        @Override
        public V getOrDefault(Object key, V defaultValue) {
            if (enumType.isAssignableFrom(key.getClass())) {
                final int ordinal = ((Enum<?>) key).ordinal();
                if (member.test(ordinal)) {
                    @SuppressWarnings("unchecked")
                    final K k = (K) key;
                    return orElseCompute(k, indexFor(k));
                }
            }
            return defaultValue;
        }

        @ForceInline
        @Override
        int indexFor(K key) {
            return key.ordinal() - min;
        }

    }

    private sealed interface KeyIndexMap<K> {
        int findSlot(Object key);

        K keyAt(int index);

        int valueAt(int index);

        static <K> KeyIndexMap<K> of(Set<K> keys) {
            if (keys.isEmpty()) {
                return new EmptyKeyIndexMap<>();
            }
            if (keys.size() == 1) {
                return new SingletonKeyIndexMap<>(keys.iterator().next());
            }

            return new HashKeyIndexMap<>(keys);
        }

        final class EmptyKeyIndexMap<K> implements KeyIndexMap<K> {
            @Override
            public int findSlot(Object key) { return -1; }

            @Override
            public K keyAt(int index) { throw new IndexOutOfBoundsException(); }

            @Override
            public int valueAt(int index) { throw new IndexOutOfBoundsException(); }
        }

        final class SingletonKeyIndexMap<K> implements KeyIndexMap<K> {
            @Stable
            private final K key;

            SingletonKeyIndexMap(K key) {
                Objects.requireNonNull(key);
                this.key = key;
            }

            @Override
            public int findSlot(Object key) { return key.equals(this.key) ? 0 : -1; }

            @ForceInline
            @Override
            public K keyAt(int index) {
                return key;
            }

            @ForceInline
            @Override
            public int valueAt(int index) {
                return 0;
            }
        }

        final class HashKeyIndexMap<K> implements KeyIndexMap<K> {
            @Stable
            private final int[] indices;
            @Stable
            private final K[] keys;

            HashKeyIndexMap(Set<K> keys) {
                this.keys = newGenericArray(keys.size() << 1);
                this.indices = new int[keys.size() << 1];
                int i = 1;  // Allow constant folding even for the first index
                for (K key : keys) {
                    int slot = findSlot(key);
                    int idx = -(slot + 1);
                    this.keys[idx] = Objects.requireNonNull(key);
                    this.indices[idx] = i++;
                }
            }

            @Override
            public int findSlot(Object key) {
                int idx = Math.floorMod(key.hashCode(), keys.length);
                while (true) {
                    K ek = keys[idx];
                    if (ek == null) {
                        return -idx - 1;
                    } else if (key.equals(ek)) {
                        return idx;
                    } else if (++idx == keys.length) {
                        idx = 0;
                    }
                }
            }

            @Override
            public K keyAt(int index) {
                return keys[index];
            }

            @Override
            public int valueAt(int index) {
                return indices[index] - 1;
            }
        }
    }

    @jdk.internal.vm.annotation.TrustFinalFields
    private static final class LazyMap<K, V>
            extends AbstractLazyMap<K, V> {
        private final KeyIndexMap<K> indexMapper;

        public LazyMap(Lazy.Mode mode, Set<K> keys, Function<? super K, ? extends V> computingFunction) {
            if (keys instanceof AbstractLazyMap.LazyMapEntrySet<?,?> es) {
                keys = Set.of(es.toArray(LazyCollections::newGenericArray));
            }

            this.indexMapper = KeyIndexMap.of(keys);
            super(mode, keys, keys.size(), computingFunction);
        }

        @ForceInline
        @Override
        public V getOrDefault(Object key, V defaultValue) {
            Objects.requireNonNull(key);
            final int slot = indexMapper.findSlot(key);
            if (slot >= 0) {
                final K k = indexMapper.keyAt(slot);
                return orElseCompute(k, indexMapper.valueAt(slot));
            }

            return defaultValue;
        }

        @Override public boolean containsKey(Object o) {
            Objects.requireNonNull(o);
            return indexMapper.findSlot(o) >= 0;
        }

        @Override
        K storedKey(Object key) {
            Objects.requireNonNull(key);
            int slot = indexMapper.findSlot(key);
            return slot < 0 ? null : indexMapper.keyAt(slot);
        }

        @ForceInline
        @Override
        // This method will throw a NoSuchElementException if the key does not exist.
        // So, callers need to make sure the key exist before invoking this method.
        int indexFor(K key) {
            final int slot = indexMapper.findSlot(key);
            if (slot < 0) {
                throw new NoSuchElementException("Key not found: " + key);
            }
            return indexMapper.valueAt(slot);
        }
    }

    @jdk.internal.vm.annotation.TrustFinalFields
    private static final class SerializedMapValues<K, V>
            extends FunctionHolder<Function<? super K, ? extends V>> implements IndexedFunction<K, V> {
        private final Mutexes mutexes;
        private final Throwables throwables;
        @Stable
        private final V[] values;

        SerializedMapValues(Lazy.Mode mode, int size, int backingSize, Function<? super K, ? extends V> function) {
            super(function, size);
            values = newGenericArray(backingSize);
            mutexes = new Mutexes(backingSize);
            throwables = mode == Lazy.Mode.INITIALIZATION ? new Throwables(backingSize) : null;
        }

        @Override
        @SuppressWarnings("unchecked")
        @ForceInline
        public V apply(K key, int index) {
            V v = (V) UNSAFE.getReferenceAcquire(values, offsetFor(index));
            return v != null ? v : orElseComputeSlowPath(values, index, mutexes, throwables, key, this, Function::apply);
        }
    }

    @jdk.internal.vm.annotation.TrustFinalFields
    private static abstract sealed class AbstractLazyMap<K, V>
            extends ImmutableCollections.AbstractImmutableMap<K, V> {

        private final int size;
        private final IndexedFunction<K, V> functionHolder;
        private final Set<Entry<K, V>> entrySet;
        // This field shadows AbstractMap.keySet which is not trusted
        private final Set<K> keySet;

        // We are using a `long` here to get stable access even in the case
        // that the 32-bit hash code is zero.
        @Stable
        private long hash;

        private AbstractLazyMap(Lazy.Mode mode,
                                Set<K> keySet,
                                int backingSize,
                                Function<? super K, ? extends V> computingFunction) {
            this.size = keySet.size();
            this.functionHolder = switch (mode) {
                case NONE -> new PlainValues<>(size, backingSize, (key, _) -> computingFunction.apply(key));
                case PUBLICATION -> new PublishingValues<>(size, backingSize, (key, _) -> computingFunction.apply(key));
                case EXECUTION, INITIALIZATION -> new SerializedMapValues<>(mode, size, backingSize, computingFunction);
            };
            this.keySet = keySet;
            this.entrySet = LazyMapEntrySet.of(this);
        }

        // Abstract methods
        @Override public abstract boolean containsKey(Object o);
        // Returns the stored key equal to the non-null lookup key, or null if absent.
        abstract K storedKey(Object key);
        abstract int indexFor(K key);

        // Public methods
        @Override public final int              size() { return size; }
        @Override public final boolean          isEmpty() { return size == 0; }
        @Override public final Set<Entry<K, V>> entrySet() { return entrySet; }
        @Override public Set<K>                 keySet() { return keySet; }

        @Override
        public final boolean containsValue(Object value) {
            Objects.requireNonNull(value);
            for (K key : keySet) {
                if (value.equals(orElseCompute(key, indexFor(key)))) {
                    return true;
                }
            }
            return false;
        }

        @Override
        public final boolean equals(Object o) {
            return o == this || o instanceof Map<?, ?> other && entrySet.equals(other.entrySet());
        }

        @Override
        public final int hashCode() {
            // Racy computation
            long h = hash;
            if (h == 0) {
                // Set a bit in the upper 32-bit region of the `long` to
                // cater for the case the lower 32-bit hash is zero.
                hash = h = expandToLong(hashCode0());
            }
            return reduceToInt(h);
        }

        private int hashCode0() {
            int hash = 0;
            for (K key : keySet) {
                hash += key.hashCode() ^ orElseCompute(key, indexFor(key)).hashCode();
            }
            return hash;
        }

        @Override
        public final void forEach(BiConsumer<? super K, ? super V> action) {
            Objects.requireNonNull(action);
            for (K key : keySet) {
                action.accept(key, orElseCompute(key, indexFor(key)));
            }
        }

        @ForceInline
        @Override
        public final V get(Object key) {
            return getOrDefault(key, null);
        }

        @ForceInline
        final V orElseCompute(K key, int index) {
            return functionHolder.apply(key, index);
        }

        @jdk.internal.vm.annotation.TrustFinalFields
        @jdk.internal.ValueBased
        private static final class LazyMapEntrySet<K, V> extends ImmutableCollections.AbstractImmutableSet<Entry<K, V>> {

            // Use a separate field for the outer class in order to facilitate
            // a trusted field.
            private final AbstractLazyMap<K, V> map;

            private LazyMapEntrySet(AbstractLazyMap<K, V> map) {
                this.map = map;
                super();
            }

            @Override public Iterator<Entry<K, V>> iterator() { return LazyMapIterator.of(map); }
            @Override public int                   size() { return map.size(); }
            @Override public int                   hashCode() { return map.hashCode(); }

            @Override
            public boolean contains(Object o) {
                return matchingKey(o) != null;
            }

            @Override
            public boolean equals(Object o) {
                if (o == this) {
                    return true;
                }
                if (!(o instanceof Set<?> other) || other.size() != size()) {
                    return false;
                }
                // A reference-equality map can expose multiple entries equal to one of ours.
                // Track our stored keys by identity so this bookkeeping never calls user code.
                var matched = new IdentityHashMap<K, Boolean>();
                for (Object entry : other) {
                    K key = matchingKey(entry);
                    if (key == null || matched.put(key, Boolean.TRUE) != null) {
                        return false;
                    }
                }
                return matched.size() == size();
            }

            private K matchingKey(Object o) {
                if (!(o instanceof Entry<?, ?> entry)) {
                    return null;
                }
                Object key = entry.getKey();
                K storedKey = key == null ? null : map.storedKey(key);
                // Compare against the actual entry, including for entries using reference equality.
                return storedKey != null && entry.equals(new LazyEntry<>(storedKey, map)) ? storedKey : null;
            }

            // For @ValueBased
            private static <K, V> LazyMapEntrySet<K, V> of(AbstractLazyMap<K, V> outer) {
                return new LazyMapEntrySet<>(outer);
            }

            @jdk.internal.vm.annotation.TrustFinalFields
            @jdk.internal.ValueBased
            static final class LazyMapIterator<K, V> implements Iterator<Entry<K, V>> {

                // Use a separate field for the outer class in order to facilitate
                // a trusted field.
                private final AbstractLazyMap<K, V> map;
                private final Iterator<K> keyIterator;

                private LazyMapIterator(AbstractLazyMap<K, V> map) {
                    this.map = map;
                    this.keyIterator = map.keySet.iterator();
                    super();
                }

                @Override public boolean hasNext() { return keyIterator.hasNext(); }

                @Override
                public Entry<K, V> next() {
                    final K k = keyIterator.next();
                    return new LazyEntry<>(k, map);
                }

                @Override
                public void forEachRemaining(Consumer<? super Entry<K, V>> action) {
                    Objects.requireNonNull(action);
                    final Consumer<? super K> innerAction =
                            new Consumer<>() {
                                @Override
                                public void accept(K key) {
                                    action.accept(new LazyEntry<>(key, map));
                                }
                            };
                    keyIterator.forEachRemaining(innerAction);
                }

                // For @ValueBased
                private static <K, V> LazyMapIterator<K, V> of(AbstractLazyMap<K, V> map) {
                    return new LazyMapIterator<>(map);
                }

            }
        }

        private record LazyEntry<K, V>(@Override K getKey, // trick
                                       AbstractLazyMap<K, V> map) implements Entry<K, V> {

            @Override public V      setValue(V value) { throw ImmutableCollections.uoe(); }
            @Override public V      getValue() { return map.orElseCompute(getKey, map.indexFor(getKey)); }
            @Override public int    hashCode() { return Objects.hashCode(getKey()) ^ Objects.hashCode(getValue()); }
            @Override public String toString() { return getKey() + "=" + getValue(); }

            @Override
            public boolean equals(Object o) {
                return o instanceof Map.Entry<?, ?> e
                        && Objects.equals(getKey(), e.getKey())
                        // Invoke `getValue()` as late as possible to avoid evaluation
                        && Objects.equals(getValue(), e.getValue());
            }

        }

        @Override
        public Collection<V> values() {
            return LazyMapValues.of(this);
        }

        @jdk.internal.vm.annotation.TrustFinalFields
        @jdk.internal.ValueBased
        static final class LazyMapValues<K, V> extends ImmutableCollections.AbstractImmutableCollection<V> {

            // Use a separate field for the outer class in order to facilitate
            // a trusted field.
            private final AbstractLazyMap<K, V> map;

            private LazyMapValues(AbstractLazyMap<K, V> map) {
                this.map = map;
                super();
            }

            @Override
            public Iterator<V> iterator() {
                return new Iterator<>() {
                    private final Iterator<K> keys = map.keySet.iterator();
                    private K pending;

                    @Override
                    public boolean hasNext() {
                        return pending != null || keys.hasNext();
                    }

                    @Override
                    public V next() {
                        for (;;) {
                            if (pending == null) {
                                pending = keys.next();
                            }
                            K key = pending;
                            V value = map.get(key);
                            // A nested next() may have consumed this key or left another pending.
                            if (pending == key) {
                                pending = null;
                                return value;
                            }
                        }
                    }
                };
            }

            @Override public int         size() { return map.size(); }
            @Override public boolean     isEmpty() { return map.isEmpty(); }
            @Override public boolean     contains(Object v) { return map.containsValue(v); }

            // For @ValueBased
            private static <K, V> LazyMapValues<K, V> of(AbstractLazyMap<K, V> outer) {
                return new LazyMapValues<>(outer);
            }

        }

    }

    @jdk.internal.vm.annotation.TrustFinalFields
    private static final class LazySet<E>
            extends ImmutableCollections.AbstractImmutableSet<E>
            implements Set<E> {

        private final Map<E, Boolean> map;

        // -1 is used as a sentinel value for zero so we can get
        // stable access for all `size` values. `size` is always non-negative.
        @Stable
        private int size;
        // We are using a `long` here to get stable access even in the case
        // that the 32-bit hash code is zero.
        @Stable
        private long hash;

        public LazySet(Lazy.Mode mode, Set<? extends E> elementCandidates,
                       Predicate<? super E> computingFunction) {
            this.map = Lazy.ofMap(mode, elementCandidates, computingFunction::test);
            super();
        }

        @Override
        public boolean contains(Object o) {
            return map.getOrDefault(o, Boolean.FALSE).booleanValue();
        }

        @Override
        public int hashCode() {
            // Racy computation
            long h = hash;
            if (h == 0) {
                // Set a bit in the upper 32-bit region of the `long` to
                // cater for the case the lower 32-bit hash is zero.
                hash = h = expandToLong(hashCode0());
            }
            return reduceToInt(h);
        }

        private int hashCode0() {
            int hash = 0;
            for (var e: map.entrySet()) {
                if (e.getValue()) {
                    hash += e.getKey().hashCode();
                }
            }
            return hash;
        }

        @Override
        public Iterator<E> iterator() {
            return new LazySetIterator<>(map.entrySet().iterator());
        }

        @jdk.internal.vm.annotation.TrustFinalFields
        static final class LazySetIterator<E> implements Iterator<E> {

            private final Iterator<Map.Entry<E, Boolean>> iterator;

            private Map.Entry<E, Boolean> pending;
            private E current;

            public LazySetIterator(Iterator<Map.Entry<E, Boolean>> iterator) {
                this.iterator = iterator;
                super();
            }

            @Override
            public boolean hasNext() {
                while (current == null) {
                    if (pending == null) {
                        if (!iterator.hasNext()) {
                            return false;
                        }
                        pending = iterator.next();
                    }
                    var candidate = pending;
                    boolean included = candidate.getValue();
                    // The predicate may have reentered this iterator and advanced past the candidate.
                    if (pending == candidate) {
                        if (included) {
                            current = candidate.getKey();
                        }
                        pending = null;
                    }
                }
                return true;
            }

            @Override
            public E next() {
                if (!hasNext()) {
                    throw new NoSuchElementException();
                }
                E e = current;
                current = null;
                return e;
            }

        }

        @Override
        public int size() {
            // Racy computation
            int s = size;
            if (s == 0) {
                s = size0();
                if (s == 0) {
                    s = -1;
                }
                size = s;
            }
            return s == -1 ? 0 : s;
        }

        private int size0() {
            int size = 0;
            for (var e: map.entrySet()) {
                if (e.getValue()) {
                    size++;
                }
            }
            return size;
        }

    }

    private static final class Mutexes {

        private static final Object TOMB_STONE = new Object();

        // Filled on demand and then discarded once it is not needed anymore.
        // A mutex element can only transition like so: `null` -> `new Object()` -> `TOMB_STONE`
        private volatile Object[] mutexes;
        // Used to detect we have computed all elements and no longer need the `mutexes` array
        private volatile AtomicInteger counter;

        private Mutexes(int length) {
            this.mutexes = new Object[length];
            this.counter = new AtomicInteger(length);
        }

        private Object acquireMutex(long offset) {
            // Snapshot
            var mutexes = this.mutexes;
            if (mutexes == null) {
                // Every result has already been installed or its failure recorded.
                return null;
            }
            // Check if there already is a mutex (Object or TOMB_STONE)
            final Object mutex = UNSAFE.getReferenceVolatile(mutexes, offset);
            if (mutex != null) {
                return mutex;
            }
            // Protect against racy stores of mutex candidates
            final Object candidate = new Object();
            final Object witness = UNSAFE.compareAndExchangeReference(mutexes, offset, null, candidate);
            return witness == null ? candidate : witness;
        }

        private void releaseMutex(long offset) {
            // Replace the old mutex with a tomb stone since now the old mutex can be collected.
            UNSAFE.putReferenceVolatile(mutexes, offset, TOMB_STONE);
            if (counter != null && counter.decrementAndGet() == 0) {
                mutexes = null;
                counter = null;
            }
        }

    }

    /** Holds the throwable class names produced by the computing function.
     * <p>
     * Class names are used instead of Class objects to avoid pinning class loaders after
     * a failed computation.
     * <p>
     * A failure is recorded under the per-index monitor. Other threads observe it
     * after acquiring that monitor or observing its release through {@link Mutexes}.
     */
    private static final class Throwables {

        @Stable
        final String[] throwables;

        Throwables(int size) {
            this.throwables = new String[size];
            super();
        }

        Optional<String> get(int index) {
            return Optional.ofNullable(throwables[index]);
        }

        void set(int index, Throwable throwable) {
            throwables[index] = throwable.getClass().getName().intern();
        }
    }

    @ForceInline
    private static long offsetFor(long index) {
        return Unsafe.ARRAY_OBJECT_BASE_OFFSET + Unsafe.ARRAY_OBJECT_INDEX_SCALE * index;
    }

    @SuppressWarnings("unchecked")
    private static <E> E[] newGenericArray(int length) {
        return (E[]) new Object[length];
    }


    @SuppressWarnings("unchecked")
    private static <K, T, F> T orElseComputeSlowPath(final T[] array,
                                       final int index,
                                       final Mutexes mutexes,
                                       final Throwables throwables,
                                       final K input,
                                       final FunctionHolder<F> functionHolder,
                                       final BiFunction<F, K, T> compute) {
        final long offset = offsetFor(index);
        final Object mutex = mutexes.acquireMutex(offset);
        if (mutex == null || mutex == Mutexes.TOMB_STONE) {
            // There might be a race where the value is already computed and
            // the mutex is cleared, so we need to re-check the value again
            final T t = (T) UNSAFE.getReferenceAcquire(array, offset);
            if (t != null) {
                return t;
            }
            throwIfPreviousException(index, throwables, input);
            // There must be an exception
            throw cannotReachHere(functionHolder, input);
        }
        if (throwables != null && Thread.holdsLock(mutex)) {
            throw new IllegalStateException("Recursive initialization of a lazy collection is illegal: " + isolateToString(input));
        }
        synchronized (mutex) {
            T installed = array[index];  // Plain semantics suffice under the monitor.
            if (installed != null) {
                return installed;
            }
            throwIfPreviousException(index, throwables, input);
            final T candidate;
            try {
                candidate = Objects.requireNonNull(compute.apply(functionHolder.function(), input));
            } catch (Throwable x) {
                if (throwables == null) {
                    throw x;
                }
                throwables.set(index, x);
                functionHolder.countDown();
                mutexes.releaseMutex(offset);
                throw noSuchElementException(x.getClass().getName(), input, x);
            }
            // A reentrant EXECUTION computation may have installed the result and retired its mutex.
            installed = array[index];
            if (installed != null) {
                return installed;
            }
            UNSAFE.putReferenceRelease(array, offset, candidate);
            functionHolder.countDown();
            mutexes.releaseMutex(offset);
            return candidate;
        }
    }

    private static void throwIfPreviousException(int index, Throwables throwables, Object input) {
        if (throwables == null) {
            return;
        }
        final var throwable = throwables.get(index);
        if (throwable.isPresent()) {
            throw noSuchElementException(throwable.get(), input, null);
        }
    }

    private static NoSuchElementException noSuchElementException(String throwableName,
                                                         Object input,
                                                         Throwable cause) {
        var message = "Unable to access the lazy collection because " + throwableName +
                " was thrown at initial computation for input '" + isolateToString(input) + "'";
        return new NoSuchElementException(message, cause);
    }

    // Failure reporting can run under the result's monitor. It must not call user code.
    private static String isolateToString(Object input) {
        return switch (input) {
            case Integer index -> Integer.toString(index);
            case String key -> key;
            case Enum<?> key -> key.name();
            default -> Objects.toIdentityString(input);
        };
    }

    private static InternalError cannotReachHere(FunctionHolder<?> functionHolder, Object input) {
        return new InternalError("cannot reach here: " + functionHolder.function() + " for " + isolateToString(input));
    }

    /**
     * This class is thread safe. Any thread can create and use an instance of this class at
     * any time. Observing a null function after construction also observes the
     * installations that brought the counter to zero.
     *
     * @param <U> the underlying function type
     */
    @AOTSafeClassInitializer
    private static class FunctionHolder<U> {

        private static final long COUNTER_OFFSET = UNSAFE.objectFieldOffset(FunctionHolder.class, "counter");

        // This field can only transition at most once from being set to a
        // non-null reference to being `null`. Once `null`, it is never read.
        private volatile U function;
        // Used reflectively via Unsafe
        private int counter;

        public FunctionHolder(U function, int counter) {
            this.function = (counter == 0) ? null : function;
            this.counter = counter;
            // Safe publication
            UNSAFE.storeStoreFence();
        }

        @ForceInline
        public U function() {
            return function;
        }

        public void countDown() {
            if (UNSAFE.getAndAddInt(this, COUNTER_OFFSET, -1) == 1) {
                // Do not reference the underlying function anymore so it can be collected.
                function = null;
            }
        }
    }

    // Methods for supporting stable `int` values using a `long` field.

    private static long expandToLong(int value) {
        return (value + (1L << 33));
    }

    private static int reduceToInt(long value) {
        return (int) value;
    }

    // Factories

    static <E> List<E> ofLazyList(Lazy.Mode mode, int size, IntFunction<? extends E> function) {
        return switch (mode) {
            case NONE -> new IndexedLazyList<>(size,
                    new PlainValues<>(size, size, (_, i) -> function.apply(i)));
            case PUBLICATION -> new IndexedLazyList<>(size,
                    new PublishingValues<>(size, size, (_, i) -> function.apply(i)));
            case EXECUTION, INITIALIZATION -> new LazyList<>(mode, size, function);
        };
    }

    static <K, V> Map<K, V> ofLazyMap(Lazy.Mode mode, Set<K> keys,
                                       Function<? super K, ? extends V> computingFunction) {
        return new LazyMap<>(mode, keys, computingFunction);
    }

    static <E> Set<E> ofLazySet(Lazy.Mode mode, Set<? extends E> elementCandidates,
                                Predicate<? super E> computingFunction) {
        return new LazySet<>(mode, elementCandidates, computingFunction);
    }

    @SuppressWarnings("unchecked")
    static <K, E extends Enum<E>, V> Map<K, V> ofLazyMapWithEnumKeys(Lazy.Mode mode, Set<K> keys,
                                                                     Function<? super K, ? extends V> computingFunction) {
        // The input set is not empty
        final Class<E> enumType = ((E) keys.iterator().next()).getDeclaringClass();
        final BitSet bitSet = new BitSet(enumType.getEnumConstants().length);
        int min = Integer.MAX_VALUE;
        int max = Integer.MIN_VALUE;
        for (K t : keys) {
            final int ordinal = ((E) t).ordinal();
            min = Math.min(min, ordinal);
            max = Math.max(max, ordinal);
            bitSet.set(ordinal);
        }
        final int backingSize = max - min + 1;
        final IntPredicate member = ImmutableBitSetPredicate.of(bitSet);
        return (Map<K, V>) new LazyEnumMap<>(mode, (Set<E>) keys, enumType, min, backingSize, member,
                (Function<E, V>) computingFunction);
    }

}
