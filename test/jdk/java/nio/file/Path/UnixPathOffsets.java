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
 * @summary Check lazy publication of Unix path name offsets
 * @requires (os.family != "windows")
 * @library /test/lib
 * @run junit UnixPathOffsets
 */

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import jdk.test.lib.process.ProcessTools;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class UnixPathOffsets {
    static class NameCountProbe {
        public static void main(String[] args) {
            if (Path.of("a/b/c").getNameCount() != 3) {
                throw new AssertionError();
            }
        }
    }

    @Test
    void offsetsDuringModuleBootstrap(@TempDir Path dir) throws Exception {
        Path jar = dir.resolve("pathoffsets.jar");
        try (var out = new JarOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new JarEntry("resource.txt"));
            out.closeEntry();
        }
        ProcessTools.executeTestJava("--module-path", jar.toString(),
                "--add-modules", "pathoffsets", "-version").shouldHaveExitValue(0);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "jdk.proxy.ProxyGenerator.saveGeneratedFiles",
            "jdk.invoke.LambdaMetafactory.dumpProxyClassFiles"
    })
    void offsetsWhileDumpingClasses(String property, @TempDir Path dir) throws Exception {
        var pb = ProcessTools.createTestJavaProcessBuilder("-Xshare:off", "-D" + property + "=true",
                NameCountProbe.class.getName());
        pb.directory(dir.toFile());
        ProcessTools.executeProcess(pb).shouldHaveExitValue(0).shouldNotContain("Exception writing to");
    }

    @Test
    void emptyPathAndRoot() {
        Path empty = Path.of("");
        assertEquals(1, empty.getNameCount());
        assertEquals(empty, empty.getName(0));
        assertEquals(empty, empty.getFileName());
        assertEquals(empty, empty.subpath(0, 1));
        assertThrows(IllegalArgumentException.class, () -> empty.getName(1));

        Path root = Path.of("/");
        assertEquals(0, root.getNameCount());
        assertNull(root.getFileName());
        assertNull(root.getParent());
        assertThrows(IllegalArgumentException.class, () -> root.getName(0));
        assertThrows(IllegalArgumentException.class, () -> root.subpath(0, 1));
    }

    @Test
    void concurrentFirstReads() throws Exception {
        int readers = 8;
        try (var pool = Executors.newFixedThreadPool(readers)) {
            for (int round = 0; round < 100; round++) {
                var names = List.of("a", "long-component", Integer.toString(round), "end");
                Path path = Path.of("/" + String.join("/", names));
                var start = new CyclicBarrier(readers);
                var futures = new ArrayList<Future<Void>>(readers);
                for (int i = 0; i < readers; i++) {
                    int index = i % names.size();
                    boolean countFirst = i < names.size();
                    futures.add(pool.submit(() -> {
                        start.await();
                        if (!countFirst) {
                            assertEquals(names.get(index), path.getName(index).toString());
                        }
                        assertEquals(names.size(), path.getNameCount());
                        for (int j = 0; j < names.size(); j++) {
                            assertEquals(names.get(j), path.getName(j).toString());
                        }
                        return null;
                    }));
                }
                for (var future : futures) {
                    future.get();
                }
            }
        }
    }
}
