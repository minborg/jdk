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

import java.util.function.Consumer;
import java.util.function.IntFunction;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

/** A lazy list view whose operations, including traversal, are confined to its owner. */
final class ConfinedList<E> implements List<E>, RandomAccess {
    private final Thread owner = Thread.currentThread();
    private final List<E> delegate;

    ConfinedList(List<E> delegate) {
        this.delegate = delegate;
    }

    private void checkOwner() {
        if (Thread.currentThread() != owner) {
            throw new WrongThreadException("Lazy list accessed from another thread");
        }
    }

    private List<E> list() {
        checkOwner();
        return delegate;
    }

    @Override public int size() { return list().size(); }
    @Override public boolean isEmpty() { return list().isEmpty(); }
    @Override public E get(int index) { return list().get(index); }
    @Override public boolean contains(Object o) { return list().contains(o); }
    @Override public boolean containsAll(Collection<?> c) { return list().containsAll(c); }
    @Override public int indexOf(Object o) { return list().indexOf(o); }
    @Override public int lastIndexOf(Object o) { return list().lastIndexOf(o); }
    @Override public Object[] toArray() { return list().toArray(); }
    @Override public <T> T[] toArray(T[] a) { return list().toArray(a); }
    @Override public <T> T[] toArray(IntFunction<T[]> f) { return list().toArray(f); }
    @Override public void forEach(Consumer<? super E> action) { list().forEach(action); }
    @Override public int hashCode() { return list().hashCode(); }
    @Override public String toString() { return list().toString(); }

    @Override
    public boolean equals(Object other) {
        checkOwner();
        return this == other || delegate.equals(other);
    }

    @Override public boolean add(E e) { return list().add(e); }
    @Override public void add(int i, E e) { list().add(i, e); }
    @Override public boolean addAll(Collection<? extends E> c) { return list().addAll(c); }
    @Override public boolean addAll(int i, Collection<? extends E> c) { return list().addAll(i, c); }
    @Override public E set(int i, E e) { return list().set(i, e); }
    @Override public E remove(int i) { return list().remove(i); }
    @Override public boolean remove(Object o) { return list().remove(o); }
    @Override public E removeFirst() { return list().removeFirst(); }
    @Override public E removeLast() { return list().removeLast(); }
    @Override public boolean removeAll(Collection<?> c) { return list().removeAll(c); }
    @Override public boolean retainAll(Collection<?> c) { return list().retainAll(c); }
    @Override public boolean removeIf(Predicate<? super E> filter) { return list().removeIf(filter); }
    @Override public void replaceAll(UnaryOperator<E> operator) { list().replaceAll(operator); }
    @Override public void sort(Comparator<? super E> comparator) { list().sort(comparator); }
    @Override public void clear() { list().clear(); }

    @Override
    public List<E> subList(int from, int to) {
        return new ConfinedList<>(list().subList(from, to));
    }

    @Override
    public List<E> reversed() {
        return new ConfinedList<>(list().reversed());
    }

    @Override public Iterator<E> iterator() { return listIterator(); }
    @Override public ListIterator<E> listIterator() { return listIterator(0); }

    @Override
    public ListIterator<E> listIterator(int index) {
        var iterator = list().listIterator(index);
        return new ListIterator<>() {
            private ListIterator<E> checked() {
                checkOwner();
                return iterator;
            }

            @Override public boolean hasNext() { return checked().hasNext(); }
            @Override public E next() { return checked().next(); }
            @Override public boolean hasPrevious() { return checked().hasPrevious(); }
            @Override public E previous() { return checked().previous(); }
            @Override public int nextIndex() { return checked().nextIndex(); }
            @Override public int previousIndex() { return checked().previousIndex(); }
            @Override public void add(E e) { checked().add(e); }
            @Override public void set(E e) { checked().set(e); }
            @Override public void remove() { checked().remove(); }
            @Override public void forEachRemaining(Consumer<? super E> action) { checked().forEachRemaining(action); }
        };
    }

    @Override
    public Spliterator<E> spliterator() {
        return confinedSpliterator(list().spliterator());
    }

    private Spliterator<E> confinedSpliterator(Spliterator<E> delegate) {
        return new Spliterator<>() {
            private Spliterator<E> checked() {
                checkOwner();
                return delegate;
            }

            @Override public boolean tryAdvance(Consumer<? super E> action) { return checked().tryAdvance(action); }
            @Override public void forEachRemaining(Consumer<? super E> action) { checked().forEachRemaining(action); }
            @Override public long estimateSize() { return checked().estimateSize(); }
            @Override public int characteristics() { return checked().characteristics(); }
            @Override public Comparator<? super E> getComparator() { return checked().getComparator(); }

            @Override
            public Spliterator<E> trySplit() {
                var split = checked().trySplit();
                return split == null ? null : confinedSpliterator(split);
            }
        };
    }
}
