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
 * @summary Lazy iterators retain their position and set spliterators retry failed sizing
 * @enablePreview
 * @run junit TraversalRetries
 */

import java.util.AbstractCollection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.Lazy;
import java.util.List;
import java.util.ListIterator;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.Spliterator;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.stream.StreamSupport;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import static java.util.Lazy.Mode.INITIALIZATION;
import static java.util.Lazy.Mode.PUBLICATION;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class TraversalRetries {
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void mapValuesResumeAfterSuccessfulReentry(boolean failNextKey) {
        var failure = new IllegalStateException();
        var keys = Set.of("one", "two");
        var delivered = new ArrayList<String>();
        class Traversal {
            int calls;
            final Iterator<String> it = Lazy.ofMap(PUBLICATION, keys, this::value).values().iterator();

            String value(String key) {
                switch (++calls) {
                    case 1 -> {
                        delivered.add(it.next());
                        if (failNextKey) {
                            assertSame(failure, assertThrows(IllegalStateException.class, it::next));
                        }
                    }
                    case 3 -> {
                        if (failNextKey) throw failure;
                    }
                }
                return key;
            }
        }
        var traversal = new Traversal();
        delivered.add(traversal.it.next());
        assertFalse(traversal.it.hasNext());
        assertEquals(keys, Set.copyOf(delivered));
        assertEquals(failNextKey ? 4 : 3, traversal.calls);
    }

    @ParameterizedTest
    @CsvSource({"false, 2", "true, 2", "false, 3", "true, 3"})
    void listIteratorResumesAfterSuccessfulReentry(boolean backwards, int size) {
        var seen = new ArrayList<Integer>();
        class Traversal {
            boolean first = true;
            final List<Integer> list = Lazy.ofList(PUBLICATION, size, this::value);
            final ListIterator<Integer> it = list.listIterator(backwards ? list.size() : 0);

            int step() { return backwards ? it.previous() : it.next(); }

            int value(int index) {
                if (first) {
                    first = false;
                    seen.add(step());
                    seen.add(step());
                }
                return index;
            }
        }
        var traversal = new Traversal();
        if (size == 2) {
            assertThrows(NoSuchElementException.class, traversal::step);
        } else {
            seen.add(traversal.step());
        }
        assertEquals(backwards ? traversal.list.reversed() : traversal.list, seen);
        assertEquals(backwards ? 0 : size, traversal.it.nextIndex());
        assertThrows(NoSuchElementException.class, traversal::step);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void computationFailureTakesPrecedenceOverListIteratorExhaustion(boolean backwards) {
        var failure = new IllegalArgumentException();
        class Traversal {
            int calls;
            final List<Integer> list = Lazy.ofList(PUBLICATION, 1, this::value);
            final ListIterator<Integer> it = list.listIterator(backwards ? 1 : 0);

            int step() { return backwards ? it.previous() : it.next(); }

            int value(int index) {
                if (++calls == 1) {
                    assertEquals(index, step());
                    throw failure;
                }
                return index;
            }
        }
        var traversal = new Traversal();
        assertSame(failure, assertThrows(IllegalArgumentException.class, traversal::step));
        assertFalse(backwards ? traversal.it.hasPrevious() : traversal.it.hasNext());
        assertThrows(NoSuchElementException.class, traversal::step);
        assertEquals(2, traversal.calls);
    }

    // Fail on the second distinct key hashed by a split, after its first key was buffered.
    private static class SplitKeys {
        final IllegalStateException failure = new IllegalStateException();
        final Set<Key> candidates = Set.of(new Key(), new Key(), new Key(), new Key());
        boolean armed;
        Key firstKeyInBatch;

        class Key {
            @Override public int hashCode() {
                if (armed) {
                    if (firstKeyInBatch == null) {
                        firstKeyInBatch = this;
                    } else if (firstKeyInBatch != this) {
                        armed = false;
                        throw failure;
                    }
                }
                return super.hashCode();
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void failedReentrantSplitPreservesPrefix(boolean retrySplit) {
        var keys = new SplitKeys();
        class Traversal {
            boolean sizing;
            int nestedMemberships;
            final Spliterator<SplitKeys.Key> sp =
                    Lazy.ofSet(PUBLICATION, keys.candidates, this::member).spliterator();

            boolean member(SplitKeys.Key key) {
                if (!sizing) {
                    sizing = true;
                    assertSame(keys.failure, assertThrows(IllegalStateException.class, sp::trySplit));
                } else if (++nestedMemberships == keys.candidates.size()) {
                    // The nested size is now known. Fail after the split has buffered its first key.
                    keys.armed = true;
                }
                return true;
            }
        }
        var sp = new Traversal().sp;
        assertEquals(keys.candidates.size(), sp.getExactSizeIfKnown());
        var seen = new ArrayList<SplitKeys.Key>();
        if (retrySplit) {
            var split = sp.trySplit();
            assertNotNull(split);
            assertEquals(keys.candidates.size(), split.getExactSizeIfKnown() + sp.getExactSizeIfKnown());
            split.forEachRemaining(seen::add);
        }
        seen.addAll(StreamSupport.stream(sp, false).toList());
        assertSame(keys.firstKeyInBatch, seen.getFirst());
        assertEquals(keys.candidates.size(), seen.size());
        assertEquals(keys.candidates, Set.copyOf(seen));
    }

    @ParameterizedTest
    @CsvSource({"NONE, false", "NONE, true", "PUBLICATION, false", "PUBLICATION, true",
                "EXECUTION, false", "EXECUTION, true", "INITIALIZATION, false", "INITIALIZATION, true"})
    void failedReentrantSplitAfterBindingPreservesPrefix(Lazy.Mode mode, boolean bulk) {
        var keys = new SplitKeys();
        var sp = Lazy.ofSet(mode, keys.candidates, _ -> true).spliterator();
        assertEquals(keys.candidates.size(), sp.getExactSizeIfKnown());
        var seen = new ArrayList<SplitKeys.Key>();
        Consumer<SplitKeys.Key> action = key -> {
            seen.add(key);
            if (seen.size() == 1) {
                long estimate = sp.estimateSize();
                keys.armed = true;
                assertSame(keys.failure, assertThrows(IllegalStateException.class, sp::trySplit));
                assertEquals(estimate, sp.estimateSize());
            }
        };
        if (!bulk) {
            assertTrue(sp.tryAdvance(action));
        }
        sp.forEachRemaining(action);
        assertSame(keys.firstKeyInBatch, seen.get(1));
        assertEquals(keys.candidates.size(), seen.size());
        assertEquals(keys.candidates, Set.copyOf(seen));
    }

    @Test
    void repeatedSplitFailuresPreserveOrderAndNullElements() {
        var values = Arrays.asList(null, "b", "c", "d");
        var failure = new IllegalStateException();
        class Source extends AbstractCollection<String> {
            final Spliterator<String> sp = spliterator();
            boolean started;

            @Override public int size() {
                if (!started) {
                    started = true;
                    assertSame(failure, assertThrows(IllegalStateException.class, sp::trySplit));
                    assertSame(failure, assertThrows(IllegalStateException.class, sp::trySplit));
                }
                return values.size();
            }

            @Override public Iterator<String> iterator() {
                return new Iterator<>() {
                    int index;
                    int failAt = 1;
                    public boolean hasNext() { return index < values.size(); }
                    public String next() {
                        if (!hasNext()) throw new NoSuchElementException();
                        if (index == failAt && failAt <= 2) {
                            failAt++;
                            throw failure;
                        }
                        return values.get(index++);
                    }
                };
            }
        }
        var sp = new Source().sp;
        assertEquals(values.size(), sp.getExactSizeIfKnown());
        assertEquals(values, StreamSupport.stream(sp, false).toList());
    }

    @ParameterizedTest
    @CsvSource({"NONE, true", "NONE, false", "PUBLICATION, true", "PUBLICATION, false",
                "EXECUTION, true", "EXECUTION, false"})
    void setIteratorRetriesCandidate(Lazy.Mode mode, boolean included) {
        var calls = new AtomicInteger();
        var failure = new IllegalStateException();
        var set = Lazy.ofSet(mode, Set.of("candidate"), _ -> {
            if (calls.incrementAndGet() == 1) throw failure;
            return included;
        });
        var it = set.iterator();
        assertSame(failure, assertThrows(IllegalStateException.class, it::hasNext));
        assertEquals(included, it.hasNext());
        if (included) {
            assertEquals("candidate", it.next());
        }
        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::next);
        assertEquals(2, calls.get());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void setIteratorKeepsReentrantProgress(boolean consumeInPredicate) {
        var failure = new IllegalStateException();
        var delivered = new ArrayList<String>();
        class Traversal {
            int calls;
            final Iterator<String> it = Lazy.ofSet(PUBLICATION, Set.of("key"), this::member).iterator();

            boolean member(String key) {
                switch (++calls) {
                    case 1 -> throw failure;
                    case 2 -> {
                        assertTrue(it.hasNext());
                        if (consumeInPredicate) {
                            delivered.add(it.next());
                        }
                    }
                }
                return true;
            }
        }
        var traversal = new Traversal();
        var it = traversal.it;
        assertSame(failure, assertThrows(IllegalStateException.class, it::hasNext));
        assertEquals(!consumeInPredicate, it.hasNext());
        it.forEachRemaining(delivered::add);
        assertEquals(List.of("key"), delivered);
        assertEquals(3, traversal.calls);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void failingHasNextPreservesElementConsumedByPredicate(boolean exhaust) {
        var failure = new IllegalStateException();
        var keys = exhaust ? Set.of("one") : Set.of("one", "two");
        var delivered = new ArrayList<String>();
        class Traversal {
            int calls;
            final Iterator<String> it = Lazy.ofSet(PUBLICATION, keys, this::member).iterator();

            boolean member(String key) {
                if (++calls == 1) {
                    String consumed = it.next();
                    assertEquals(key, consumed);
                    delivered.add(consumed);
                    throw failure;
                }
                return true;
            }
        }
        var traversal = new Traversal();
        assertSame(failure, assertThrows(IllegalStateException.class, traversal.it::hasNext));
        traversal.it.forEachRemaining(delivered::add);
        assertThrows(NoSuchElementException.class, traversal.it::next);
        assertEquals(keys.size(), delivered.size());
        assertEquals(keys, Set.copyOf(delivered));
        assertEquals(keys.size() + 1, traversal.calls);
    }

    @ParameterizedTest
    @EnumSource(value = Lazy.Mode.class, names = {"NONE", "PUBLICATION", "EXECUTION"})
    void valuesIteratorRetriesEntry(Lazy.Mode mode) {
        var calls = new AtomicInteger();
        var failure = new ClassCastException();
        var keys = Set.of("first", "second");
        var map = Lazy.ofMap(mode, keys, key -> {
            if (calls.incrementAndGet() == 2) throw failure;
            return key;
        });
        var it = map.values().iterator();
        var seen = new ArrayList<String>();
        assertSame(failure, assertThrows(ClassCastException.class, () -> it.forEachRemaining(seen::add)));
        assertEquals(1, seen.size());
        assertTrue(it.hasNext());
        seen.add(it.next());
        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::next);
        assertEquals(keys, Set.copyOf(seen));
        assertEquals(3, calls.get());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void failingValueComputationPreservesReentrantAdvance(boolean exhaust) {
        var failure = new IllegalStateException();
        var keys = exhaust ? Set.of("one") : Set.of("one", "two");
        var delivered = new ArrayList<String>();
        class Traversal {
            int calls;
            final Iterator<String> it = Lazy.ofMap(PUBLICATION, keys, this::value).values().iterator();

            String value(String key) {
                if (++calls == 1) {
                    delivered.add(it.next());
                    throw failure;
                }
                return key;
            }
        }
        var traversal = new Traversal();
        assertSame(failure, assertThrows(IllegalStateException.class, traversal.it::next));
        traversal.it.forEachRemaining(delivered::add);
        assertThrows(NoSuchElementException.class, traversal.it::next);
        assertEquals(keys.size(), delivered.size());
        assertEquals(keys, Set.copyOf(delivered));
        assertEquals(keys.size() + 1, traversal.calls);
    }

    @Test
    void iteratorsObserveRecordedFailureOnRetry() {
        var calls = new AtomicInteger();
        var failure = new IllegalArgumentException();
        var set = Lazy.ofSet(INITIALIZATION, Set.of("key"), _ -> {
            calls.incrementAndGet();
            throw failure;
        });
        var map = Lazy.ofMap(INITIALIZATION, Set.of("key"), _ -> {
            calls.incrementAndGet();
            throw failure;
        });
        for (var it : List.of(set.iterator(), map.values().iterator())) {
            assertSame(failure, assertThrows(NoSuchElementException.class, it::next).getCause());
            var recorded = assertThrows(NoSuchElementException.class, it::next);
            assertNull(recorded.getCause());
            assertTrue(recorded.getMessage().contains(failure.getClass().getName()));
        }
        assertEquals(2, calls.get());
    }

    private enum InitialOperation { SIZE, SPLIT, ADVANCE, FOR_EACH }

    @ParameterizedTest
    @EnumSource(InitialOperation.class)
    void setSpliteratorRetriesSizing(InitialOperation op) {
        var calls = new AtomicInteger();
        var failure = new IllegalStateException();
        var set = Lazy.ofSet(PUBLICATION, Set.of("key"), _ -> {
            if (calls.incrementAndGet() == 1) throw failure;
            return true;
        });
        var sp = set.spliterator();
        assertSame(failure, assertThrows(IllegalStateException.class, () -> {
            switch (op) {
                case SIZE -> sp.getExactSizeIfKnown();
                case SPLIT -> sp.trySplit();
                case ADVANCE -> sp.tryAdvance(_ -> fail("unexpected element"));
                case FOR_EACH -> sp.forEachRemaining(_ -> fail("unexpected element"));
            }
        }));
        assertEquals(1L, sp.getExactSizeIfKnown());
        assertEquals(1L, StreamSupport.stream(sp, false).count());
        assertEquals(2, calls.get());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void setSpliteratorKeepsReentrantProgress(boolean splitInPredicate) {
        var failure = new IllegalStateException();
        var delivered = new ArrayList<String>();
        var keys = Set.of("one", "two");
        class Traversal {
            int calls;
            long splitSize;
            final Spliterator<String> sp = Lazy.ofSet(PUBLICATION, keys, this::member).spliterator();

            boolean member(String key) {
                switch (++calls) {
                    case 1 -> throw failure;
                    case 2 -> {
                        if (splitInPredicate) {
                            var prefix = sp.trySplit();
                            assertNotNull(prefix);
                            splitSize = prefix.getExactSizeIfKnown();
                            prefix.forEachRemaining(delivered::add);
                        } else {
                            assertTrue(sp.tryAdvance(delivered::add));
                        }
                    }
                }
                return true;
            }
        }
        var traversal = new Traversal();
        var sp = traversal.sp;
        assertSame(failure, assertThrows(IllegalStateException.class, sp::getExactSizeIfKnown));
        if (splitInPredicate) {
            long remaining = sp.getExactSizeIfKnown();
            assertEquals(keys.size(), traversal.splitSize + remaining);
        }
        sp.forEachRemaining(delivered::add);
        assertEquals(keys, Set.copyOf(delivered));
        assertEquals(keys.size(), delivered.size());
    }

    @ParameterizedTest
    @CsvSource({"false, false", "true, false", "false, true", "true, true"})
    void streamSizesRemainingElementsAfterReentrantTraversal(boolean consumeAll, boolean failAfterTraversal) {
        var keys = Set.of("one", "two");
        var consumed = new ArrayList<String>();
        var failure = new IllegalStateException();
        class Traversal {
            boolean first = true;
            final Spliterator<String> sp = Lazy.ofSet(PUBLICATION, keys, this::member).spliterator();

            boolean member(String key) {
                if (first) {
                    first = false;
                    if (consumeAll) {
                        sp.forEachRemaining(consumed::add);
                    } else {
                        assertTrue(sp.tryAdvance(consumed::add));
                    }
                    if (failAfterTraversal) {
                        throw failure;
                    }
                }
                return true;
            }
        }
        var sp = new Traversal().sp;
        if (failAfterTraversal) {
            assertSame(failure, assertThrows(IllegalStateException.class, sp::getExactSizeIfKnown));
        }
        var remaining = StreamSupport.stream(sp, false).toArray(String[]::new);
        assertEquals(consumeAll ? 2 : 1, consumed.size());
        assertEquals(keys.size() - consumed.size(), remaining.length);
        consumed.addAll(List.of(remaining));
        assertEquals(keys, Set.copyOf(consumed));
    }
}
