/*
 * Copyright (c) 2014, 2026, Oracle and/or its affiliates. All rights reserved.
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

package com.sun.beans.introspect;

import java.lang.invoke.ReflectiveAccessOnly;
import java.lang.reflect.Method;
import java.util.LazyInitializers;
import java.util.List;
import java.util.Map;

import com.sun.beans.util.Cache;

public final class ClassInfo {
    private static final LazyInitializers.OfScalar<ClassInfo, Void, List<Method>> METHODS =
            LazyInitializers.ofField(ClassInfo.class, List.class, "methods", Void.class,
                    (info, _) -> MethodInfo.get(info.type));
    private static final ClassInfo DEFAULT = new ClassInfo(null);
    private static final Cache<Class<?>,ClassInfo> CACHE
            = new Cache<Class<?>,ClassInfo>(Cache.Kind.SOFT, Cache.Kind.SOFT) {
        @Override
        public ClassInfo create(Class<?> type) {
            return new ClassInfo(type);
        }
    };

    public static ClassInfo get(Class<?> type) {
        if (type == null) {
            return DEFAULT;
        }
        return CACHE.get(type);
    }

    public static void clear() {
        CACHE.clear();
    }

    public static void remove(Class<?> clz) {
        CACHE.remove(clz);
    }

    private final Object mutex = new Object();
    private final Class<?> type;
    @ReflectiveAccessOnly
    private List<Method> methods;
    private volatile Map<String,PropertyInfo> properties;
    private volatile Map<String,EventSetInfo> eventSets;

    private ClassInfo(Class<?> type) {
        this.type = type;
    }

    public List<Method> getMethods() {
        return METHODS.getOrComputeSerialized(mutex, this, null);
    }

    public Map<String,PropertyInfo> getProperties() {
        Map<String, PropertyInfo> properties = this.properties;
        if (properties == null) {
            synchronized (this.mutex) {
                properties = this.properties;
                if (properties == null) {
                    properties = PropertyInfo.get(this.type);
                    this.properties = properties;
                }
            }
        }
        return properties;
    }

    public Map<String,EventSetInfo> getEventSets() {
        Map<String, EventSetInfo> eventSets = this.eventSets;
        if (eventSets == null) {
            synchronized (this.mutex) {
                eventSets = this.eventSets;
                if (eventSets == null) {
                    eventSets = EventSetInfo.get(this.type);
                    this.eventSets = eventSets;
                }
            }
        }
        return eventSets;
    }
}
