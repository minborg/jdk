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

package jdk.internal.foreign;

import java.lang.foreign.GroupLayout;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemoryLayout.PathElement;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SegmentView;
import java.lang.foreign.SequenceLayout;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.lang.invoke.VarHandle.AccessMode;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.MalformedParameterizedTypeException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Proxy;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import jdk.internal.access.SharedSecrets;
import jdk.internal.invoke.MhUtil;
import jdk.internal.reflect.Reflection;

import static java.lang.invoke.MethodHandles.filterReturnValue;
import static java.lang.invoke.MethodHandles.insertArguments;
import static java.lang.invoke.MethodType.methodType;
import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.joining;

public final class SegmentViewImpl<T> implements SegmentView<T> {
    private static final MethodHandle MH_VIEW_OF_SLICE = MhUtil.findVirtual(MethodHandles.lookup(),
            SegmentViewImpl.class, "viewOfSlice", methodType(Object.class, MemorySegment.class));

    private final Class<T> type;
    private final MemoryLayout layout;
    private final Map<Method, MethodHandle> accessors;
    private final Map<Accessor, Binding> bindings;

    private SegmentViewImpl(Class<T> type, MemoryLayout layout, Map<Method, MethodHandle> accessors,
                              Map<Accessor, Binding> bindings) {
        this.type = type;
        this.layout = layout;
        this.accessors = Map.copyOf(accessors);
        this.bindings = Map.copyOf(bindings);
    }

    public static <T> Builder<T> builder(Class<T> type, MemoryLayout layout) {
        Objects.requireNonNull(type);
        Objects.requireNonNull(layout);
        if (!type.isInterface() || type.isSealed() || type.isHidden()) {
            throw new IllegalArgumentException("Expected a non-sealed, non-hidden interface: " + type);
        }
        return new BuilderImpl<>(type, layout);
    }

    @Override
    public Class<T> type() {
        return type;
    }

    @Override
    public MemoryLayout layout() {
        return layout;
    }

    @Override
    public T bind(MemorySegment segment, long offset) {
        return viewOfSlice(segment.asSlice(offset, layout));
    }

    @Override
    public Stream<T> stream(MemorySegment segment) {
        return segment.elements(layout).map(this::viewOfSlice);
    }

    private T viewOfSlice(MemorySegment slice) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] { type },
                (proxy, method, args) -> invoke(proxy, method, args, slice)));
    }

    @Override
    public String toString() {
        String descriptions = accessors.keySet().stream()
                .map(method -> bindings.get(Accessor.of(method)).describe(method))
                .distinct()
                .sorted()
                .collect(joining(", "));
        return "SegmentView[type=" + type.getTypeName() + ", layout=" + layout +
                ", bindings={" + descriptions + "}]";
    }

    private Object invoke(Object proxy, Method method, Object[] args, MemorySegment slice) throws Throwable {
        if (method.getDeclaringClass() == Object.class) {
            return switch (method.getName()) {
                case "equals" -> proxy == args[0];
                case "hashCode" -> System.identityHashCode(proxy);
                case "toString" -> type.getName() + " view@" + Integer.toHexString(System.identityHashCode(proxy));
                default -> throw new AssertionError(method);
            };
        }
        if (method.isDefault()) {
            return SharedSecrets.getJavaLangReflectAccess().invokeProxyDefault(proxy, method, args);
        }
        MethodHandle accessor = accessors.get(method);
        return accessor.invokeExact(slice, args);
    }

    private record Accessor(String name, boolean setter, int indexCount) {
        static Accessor of(Method method) {
            boolean setter = method.getReturnType() == void.class;
            int count = method.getParameterCount() - (setter ? 1 : 0);
            if (count < 0) {
                throw new IllegalArgumentException("Setter requires a value parameter: " + method);
            }
            return new Accessor(method.getName(), setter, count);
        }

        String kind() {
            return setter ? "setter" : "getter";
        }

        ModeKey modeKey() {
            return new ModeKey(name, setter);
        }
    }

    private record ModeKey(String name, boolean setter) {}

    private record Binding(PathElement[] path, SegmentViewImpl<?> child, AccessMode mode) {
        Binding(PathElement[] path, SegmentViewImpl<?> child) {
            this(path, child, null);
        }

        int indexCount() {
            int count = 0;
            for (PathElement element : path) {
                if (element instanceof LayoutPath.SequenceElement ||
                        element instanceof LayoutPath.SequenceElementByRange) {
                    count++;
                }
            }
            return count;
        }

        String selection() {
            return path.length == 0 ? "<root>" : Arrays.stream(path)
                    .map(PathElement::toString)
                    .collect(joining(" / "));
        }

        String describe(Method method) {
            String parameters = Arrays.stream(method.getParameterTypes())
                    .map(Class::getTypeName)
                    .collect(joining(", "));
            String target = child == null ? "" : " -> " + child.type.getTypeName();
            String suffix = mode == null || mode == AccessMode.GET || mode == AccessMode.SET
                    ? "" : " [" + mode + "]";
            return method.getName() + "(" + parameters + ") -> " + selection() + target + suffix;
        }
    }

    public static final class BuilderImpl<T> implements Builder<T> {
        private final Class<T> type;
        private final MemoryLayout layout;
        private final Map<Accessor, Binding> overrides = new HashMap<>();
        private final Map<ModeKey, AccessMode> defaultModes = new HashMap<>();
        private final Map<Accessor, AccessMode> explicitModes = new HashMap<>();
        private final Map<Class<?>, SegmentViewImpl<?>> children = new HashMap<>();
        private boolean implicitMappings;

        private BuilderImpl(Class<T> type, MemoryLayout layout) {
            this.type = type;
            this.layout = layout;
        }

        @Override
        public Builder<T> withImplicitMappings() {
            implicitMappings = true;
            return this;
        }

        @Override
        public Builder<T> withGetterMode(String name, AccessMode mode, int... indexCounts) {
            return switch (mode) {
                case GET, GET_OPAQUE, GET_ACQUIRE, GET_VOLATILE -> withMode(name, false, mode, indexCounts);
                default -> throw new IllegalArgumentException("Invalid getter mode for " + name + ": " + mode);
            };
        }

        @Override
        public Builder<T> withSetterMode(String name, AccessMode mode, int... indexCounts) {
            return switch (mode) {
                case SET, SET_OPAQUE, SET_RELEASE, SET_VOLATILE -> withMode(name, true, mode, indexCounts);
                default -> throw new IllegalArgumentException("Invalid setter mode for " + name + ": " + mode);
            };
        }

        private Builder<T> withMode(String name, boolean setter, AccessMode mode, int[] indexCounts) {
            Objects.requireNonNull(name);
            if (indexCounts.length == 0) {
                defaultModes.put(new ModeKey(name, setter), mode);
            } else {
                // Validate the entire registration before modifying the builder.
                int[] counts = indexCounts.clone();
                for (int count : counts) {
                    if (count < 0) {
                        throw new IllegalArgumentException("Negative index count for " + name + ": " + count);
                    }
                }
                for (int count : counts) {
                    explicitModes.put(new Accessor(name, setter, count), mode);
                }
            }
            return this;
        }

        @Override
        public Builder<T> withGetter(String name, PathElement... path) {
            return withBinding(name, false, path, null);
        }

        @Override
        public Builder<T> withView(SegmentView<?> child) {
            children.put(child.type(), (SegmentViewImpl<?>) child);
            return this;
        }

        @Override
        public Builder<T> withView(String name, SegmentView<?> child, PathElement... path) {
            return withBinding(name, false, path, (SegmentViewImpl<?>) Objects.requireNonNull(child));
        }

        @Override
        public Builder<T> withSetter(String name, PathElement... path) {
            return withBinding(name, true, path, null);
        }

        @Override
        public Builder<T> withAccessors(String name, PathElement... path) {
            Objects.requireNonNull(name);
            Binding binding = new Binding(copyPath(path), null);
            int indexCount = binding.indexCount();
            overrides.put(new Accessor(name, false, indexCount), binding);
            overrides.put(new Accessor(name, true, indexCount), binding);
            return this;
        }

        private Builder<T> withBinding(String name, boolean setter, PathElement[] path, SegmentViewImpl<?> child) {
            Objects.requireNonNull(name);
            Binding binding = new Binding(copyPath(path), child);
            overrides.put(new Accessor(name, setter, binding.indexCount()), binding);
            return this;
        }

        private static PathElement[] copyPath(PathElement[] path) {
            PathElement[] copy = path.clone();
            for (PathElement element : copy) {
                Objects.requireNonNull(element);
            }
            return copy;
        }

        private IllegalArgumentException missingAccessor(Map<Accessor, List<Method>> groups,
                                                         ModeKey key, Integer indexCount, String target) {
            var counts = groups.keySet().stream()
                    .filter(accessor -> accessor.modeKey().equals(key))
                    .map(Accessor::indexCount)
                    .sorted()
                    .toList();
            var declarations = groups.entrySet().stream()
                    .filter(entry -> entry.getKey().name().equals(key.name()))
                    .flatMap(entry -> entry.getValue().stream())
                    .map(Method::toString)
                    .sorted()
                    .toList();
            return new IllegalArgumentException("No matching " + (key.setter() ? "setter" : "getter") +
                    " " + type.getTypeName() + "." + key.name() +
                    (indexCount == null ? "" : " with index count " + indexCount) + " for " + target +
                    ". Available index counts: " + counts +
                    (declarations.isEmpty() ? "" : ". Available declarations: " + declarations));
        }

        @Override
        public SegmentView<T> build() {
            Method[] publicMethods = type.getMethods();
            for (Method method : publicMethods) {
                if (!Modifier.isStatic(method.getModifiers())) {
                    validateProxyReturnType(method);
                }
            }
            var groups = Arrays.stream(publicMethods)
                    .filter(method -> Modifier.isAbstract(method.getModifiers()))
                    .filter(method -> !isObjectMethod(method))
                    .collect(groupingBy(Accessor::of));
            for (Accessor override : overrides.keySet()) {
                if (!groups.containsKey(override)) {
                    throw missingAccessor(groups, override.modeKey(), override.indexCount(),
                            "path " + overrides.get(override).selection());
                }
            }

            for (var entry : explicitModes.entrySet()) {
                Accessor accessor = entry.getKey();
                if (!groups.containsKey(accessor)) {
                    throw missingAccessor(groups, accessor.modeKey(), accessor.indexCount(),
                            "mode " + entry.getValue());
                }
            }
            if (!defaultModes.isEmpty()) {
                var unusedModes = new HashSet<>(defaultModes.keySet());
                for (Accessor accessor : groups.keySet()) {
                    unusedModes.remove(accessor.modeKey());
                }
                for (ModeKey key : unusedModes) {
                    throw missingAccessor(groups, key, null, "mode " + defaultModes.get(key));
                }
            }
            Map<Method, MethodHandle> accessors = new HashMap<>();
            Map<Accessor, Binding> bindings = new HashMap<>();
            for (var entry : groups.entrySet()) {
                Accessor accessor = entry.getKey();
                List<Method> methods = entry.getValue();
                Binding binding = overrides.get(accessor);
                boolean inferred = binding == null;
                if (inferred) {
                    if (!implicitMappings) {
                        throw new IllegalArgumentException("No explicit mapping for " + accessor.kind() + " " +
                                methods + ". Specify a path or enable withImplicitMappings()");
                    }
                    binding = new Binding(inferredPath(accessor.name(), accessor.indexCount()), null);
                }
                try {
                    if (inferred) {
                        checkUniqueMember(accessor.name());
                    }
                    validateIndices(accessor, methods);
                    Class<?> carrier = accessor.setter()
                            ? resolveSetterType(accessor, methods)
                            : resolveGetterType(methods);
                    var child = binding.child();
                    if (!accessor.setter() && child == null) {
                        child = children.get(carrier);
                    }
                    AccessMode mode = explicitModes.get(accessor);
                    if (mode == null && !defaultModes.isEmpty()) {
                        mode = defaultModes.get(accessor.modeKey());
                    }
                    binding = new Binding(binding.path(), child, mode);
                    // The proxy supplies the same Object[] shape for all compatible
                    // overloads. The spreader unboxes and widens each index to long.
                    MethodHandle handle = accessHandle(binding, accessor, carrier)
                            .asSpreader(Object[].class, methods.getFirst().getParameterCount());
                    bindings.put(accessor, binding);
                    for (Method method : methods) {
                        accessors.put(method, handle);
                    }
                } catch (IllegalArgumentException ex) {
                    throw new IllegalArgumentException("Cannot bind " + accessor.kind() + " " + methods +
                            " to " + binding.selection() + ": " + ex.getMessage(), ex);
                }
            }
            return new SegmentViewImpl<>(type, layout, accessors, bindings);
        }

        private static void validateIndices(Accessor accessor, List<Method> methods) {
            for (Method method : methods) {
                Class<?>[] parameters = method.getParameterTypes();
                for (int i = 0; i < accessor.indexCount(); i++) {
                    if (parameters[i] != int.class && parameters[i] != long.class) {
                        throw new IllegalArgumentException("Expected int or long index, found " +
                                parameters[i].getTypeName());
                    }
                }
            }
        }

        private static Class<?> resolveSetterType(Accessor accessor, List<Method> methods) {
            Class<?> valueType = methods.getFirst().getParameterTypes()[accessor.indexCount()];
            for (Method method : methods) {
                if (method.getParameterTypes()[accessor.indexCount()] != valueType) {
                    throw new IllegalArgumentException("Setter overloads must agree on the value type");
                }
            }
            return valueType;
        }

        private static Class<?> resolveGetterType(List<Method> methods) {
            // Resolve covariant declarations within each signature before comparing
            // overloads that differ in the widths of their indices.
            var signatures = methods.stream().collect(groupingBy(method -> List.of(method.getParameterTypes())));
            Class<?> resolved = null;
            for (var declarations : signatures.values()) {
                Class<?> candidate = declarations.getFirst().getReturnType();
                for (Method getter : declarations) {
                    validateGetterReturnType(getter);
                    if (candidate.isAssignableFrom(getter.getReturnType())) {
                        candidate = getter.getReturnType();
                    }
                }
                for (Method getter : declarations) {
                    if (!getter.getReturnType().isAssignableFrom(candidate)) {
                        throw new IllegalArgumentException("No most specific return type for " + declarations);
                    }
                }
                if (resolved != null && resolved != candidate) {
                    throw new IllegalArgumentException("Getter overloads must agree on the most specific return type");
                }
                resolved = candidate;
            }
            return resolved;
        }

        private static void validateGetterReturnType(Method getter) {
            try {
                if (containsTypeVariable(getter.getGenericReturnType())) {
                    throw new IllegalArgumentException("Unresolved return type in " + getter.toGenericString() +
                            ". Redeclare the getter with a concrete return type");
                }
            } catch (TypeNotPresentException | MalformedParameterizedTypeException ex) {
                throw new IllegalArgumentException("Cannot resolve generic return type of " + getter +
                        ": " + ex, ex);
            }
        }

        private static boolean containsTypeVariable(Type type) {
            return switch (type) {
                case TypeVariable<?> _ -> true;
                case GenericArrayType array -> containsTypeVariable(array.getGenericComponentType());
                case ParameterizedType parameterized ->
                        (parameterized.getOwnerType() != null && containsTypeVariable(parameterized.getOwnerType())) ||
                        Arrays.stream(parameterized.getActualTypeArguments()).anyMatch(BuilderImpl::containsTypeVariable);
                case WildcardType wildcard ->
                        Arrays.stream(wildcard.getLowerBounds()).anyMatch(BuilderImpl::containsTypeVariable) ||
                        Arrays.stream(wildcard.getUpperBounds()).anyMatch(BuilderImpl::containsTypeVariable);
                default -> false;
            };
        }

        private void validateProxyReturnType(Method method) {
            Class<?> result = method.getReturnType();
            while (result.isArray()) {
                result = result.componentType();
            }
            if (result.isPrimitive()) {
                return;
            }
            // Public interfaces use a dynamic proxy module with access to public
            // signature types. Other proxies are defined in the interface's package.
            boolean accessible = Modifier.isPublic(type.getModifiers())
                    ? Modifier.isPublic(Reflection.getClassAccessFlags(result))
                    : type.getModule().canRead(result.getModule()) &&
                            Reflection.verifyMemberAccess(type, result, null, Modifier.PUBLIC);
            if (!accessible) {
                throw new IllegalArgumentException("View implementation for " + type.getTypeName() +
                        " cannot access return type of " + method);
            }
        }

        private void checkUniqueMember(String name) {
            if (layout instanceof GroupLayout group && group.memberLayouts().stream()
                    .filter(member -> name.equals(member.name().orElse(null)))
                    .limit(2)
                    .count() > 1) {
                throw new IllegalArgumentException("Multiple root layout members are named " + name);
            }
        }

        private static PathElement[] inferredPath(String name, int indexCount) {
            PathElement[] path = new PathElement[indexCount + 1];
            path[0] = PathElement.groupElement(name);
            Arrays.fill(path, 1, path.length, PathElement.sequenceElement());
            return path;
        }

        private MethodHandle accessHandle(Binding binding, Accessor accessor, Class<?> carrier) {
            PathElement[] path = binding.path();
            MemoryLayout selected = selectedLayout(layout, path);
            boolean setter = accessor.setter();
            AccessMode mode = binding.mode();
            if (mode != null && (binding.child() != null || !(selected instanceof ValueLayout))) {
                throw new IllegalArgumentException("Access mode " + mode + " requires a value accessor");
            }
            MethodHandle handle;
            if (binding.child() != null) {
                SegmentViewImpl<?> child = binding.child();
                if (carrier != child.type) {
                    throw new IllegalArgumentException("Getter returns " + carrier.getTypeName() +
                            " but the child view implements " + child.type.getTypeName());
                }
                if (!selected.withoutName().equals(child.layout.withoutName())) {
                    throw new IllegalArgumentException("Child view for " + carrier.getTypeName() +
                            " requires layout " + child.layout + " but the selected layout is " + selected);
                }
                handle = filterReturnValue(layout.sliceHandle(path), MH_VIEW_OF_SLICE.bindTo(child));
            } else if (!setter && carrier != MemorySegment.class && carrier.isInterface() &&
                    !carrier.isSealed() && !carrier.isHidden()) {
                throw new IllegalArgumentException("No child view registered for " + carrier.getTypeName() +
                        ". Register it with Builder.withView(...)");
            } else if (selected instanceof ValueLayout value) {
                if (carrier != value.carrier()) {
                    throw new IllegalArgumentException("Layout " + selected + " requires carrier " +
                            value.carrier().getTypeName() + " but the accessor uses " + carrier.getTypeName());
                }
                VarHandle varHandle = layout.varHandle(path);
                if (mode == null) {
                    mode = setter ? AccessMode.SET : AccessMode.GET;
                }
                if (!varHandle.isAccessModeSupported(mode)) {
                    throw new IllegalArgumentException("Layout " + selected + " does not support " + mode);
                }
                handle = varHandle.toMethodHandle(mode);
            } else if (!setter && accessor.indexCount() == 0 &&
                    (selected instanceof GroupLayout || selected instanceof SequenceLayout)) {
                if (carrier != MemorySegment.class) {
                    throw new IllegalArgumentException("A slice getter must return MemorySegment, found " +
                            carrier.getTypeName());
                }
                handle = layout.sliceHandle(path);
            } else {
                throw new IllegalArgumentException("Expected a value layout, found " + selected);
            }
            handle = insertArguments(handle, 1, 0L);
            return handle.asType(handle.type().changeReturnType(Object.class));
        }

        private static MemoryLayout selectedLayout(MemoryLayout layout, PathElement[] path) {
            LayoutPath current = LayoutPath.rootPath(layout);
            for (PathElement element : path) {
                if (element instanceof LayoutPath.DereferenceElement) {
                    throw new IllegalArgumentException("Dereference elements are not supported");
                }
                // MemoryLayout.select does not accept paths with fixed sequence indices.
                @SuppressWarnings("unchecked")
                UnaryOperator<LayoutPath> step = (UnaryOperator<LayoutPath>) element;
                current = step.apply(current);
            }
            return current.layout();
        }

        private static boolean isObjectMethod(Method method) {
            return switch (method.getName()) {
                case "equals" -> method.getParameterCount() == 1 && method.getParameterTypes()[0] == Object.class;
                case "hashCode", "toString" -> method.getParameterCount() == 0;
                default -> false;
            };
        }
    }
}
