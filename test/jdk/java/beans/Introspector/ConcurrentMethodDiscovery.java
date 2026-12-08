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
 * @summary Direct and property discovery share the same cached bean methods
 * @modules java.desktop/com.sun.beans.introspect
 * @run junit ConcurrentMethodDiscovery
 */

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.sun.beans.introspect.ClassInfo;
import com.sun.beans.introspect.PropertyInfo;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

public class ConcurrentMethodDiscovery {
    public static class Bean {
        public int getValue() { return 0; }
        public void setValue(int value) {}
    }

    private record Discovery(List<Method> methods, Map<String, PropertyInfo> properties) {}

    @ParameterizedTest
    @ValueSource(ints = {0, 4, 8})
    void concurrentFirstReads(int propertyReaders) throws Exception {
        var expected = List.of(Bean.class.getMethod("getValue"), Bean.class.getMethod("setValue", int.class));
        int readers = 8;
        try (var pool = Executors.newFixedThreadPool(readers)) {
            for (int round = 0; round < 100; round++) {
                ClassInfo.remove(Bean.class);
                var info = ClassInfo.get(Bean.class);
                var start = new CyclicBarrier(readers);
                var futures = new ArrayList<Future<Discovery>>(readers);
                for (int i = 0; i < readers; i++) {
                    boolean propertiesFirst = i < propertyReaders;
                    futures.add(pool.submit(() -> {
                        start.await();
                        if (propertiesFirst) {
                            var properties = info.getProperties();
                            return new Discovery(info.getMethods(), properties);
                        }
                        return new Discovery(info.getMethods(), info.getProperties());
                    }));
                }
                for (var future : futures) {
                    var result = future.get();
                    assertEquals(expected, result.methods());
                    assertSame(info.getMethods(), result.methods());
                    assertSame(info.getProperties(), result.properties());
                    var value = result.properties().get("Value");
                    assertEquals(int.class, value.getPropertyType());
                    assertSame(result.methods().get(0), value.getReadMethod());
                    assertSame(result.methods().get(1), value.getWriteMethod());
                }
            }
        }
    }
}
