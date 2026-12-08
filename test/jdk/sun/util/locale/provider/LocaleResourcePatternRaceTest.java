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
 * @modules java.base/sun.util.locale.provider
 *          jdk.localedata
 * @summary Concurrent first requests for different templates use the same locale's preferred and allowed hour patterns
 * @run junit LocaleResourcePatternRaceTest
 */

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;

import sun.util.locale.provider.LocaleProviderAdapter;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class LocaleResourcePatternRaceTest {
    private record Hours(Locale locale, String preferred, String allowed) {}

    @Test
    void concurrentFirstReads() throws Exception {
        var adapter = LocaleProviderAdapter.forType(LocaleProviderAdapter.Type.CLDR);
        var templates = List.of("j", "C", "jm", "Cm", "jms", "Cms", "yMdjm", "yMdCm");
        var hoursByLocale = List.of(new Hours(Locale.US, "h", "h"),
                                    new Hours(Locale.UK, "H", "H"),
                                    new Hours(Locale.forLanguageTag("hi-IN"), "h", "Bh"));

        try (var pool = Executors.newFixedThreadPool(templates.size())) {
            for (var hours : hoursByLocale) {
                var reference = adapter.getLocaleResources(hours.locale());
                var expected = templates.stream().map(template -> {
                    var explicit = template.replace("j", hours.preferred()).replace("C", hours.allowed());
                    var pattern = reference.getLocalizedPattern(explicit, "gregory");
                    assertNotNull(pattern, explicit);
                    return pattern;
                }).toList();

                for (int round = 0; round < 32; round++) {
                    // A distinct provider cache key gives each race a fresh receiver with the same regional data.
                    var locale = new Locale.Builder().setLocale(hours.locale())
                            .setExtension('x', "race" + round).build();
                    var resources = adapter.getLocaleResources(locale);
                    var start = new CyclicBarrier(templates.size());
                    var reads = new ArrayList<Callable<String>>();
                    for (String template : templates) {
                        reads.add(() -> {
                            start.await();
                            return resources.getLocalizedPattern(template, "gregory");
                        });
                    }
                    // Each reader misses the outer template cache, and all race on the same two inner fields.
                    var results = pool.invokeAll(reads);
                    for (int i = 0; i < templates.size(); i++) {
                        assertEquals(expected.get(i), results.get(i).get(), locale + " " + templates.get(i));
                    }
                }
            }
        }
    }
}
