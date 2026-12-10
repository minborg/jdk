/*
 * @test /nodynamiccopyright/
 * @summary Warn about direct access according to the scope on the selected declaration
 * @enablePreview
 * @compile -Xlint:reflective-access-only -Werror Members.java
 * @compile/fail/ref=ReflectiveAccessOnlyLint.out -XDrawDiagnostics -XDsuppressNotes -Xlint:reflective-access-only -Werror
 *          -sourcepath ${test.classes} ReflectiveAccessOnlyLint.java
 * @compile/fail/ref=ReflectiveAccessOnlyLint.out -XDrawDiagnostics -XDsuppressNotes -Xlint:all,-preview -Werror
 *          ReflectiveAccessOnlyLint.java Members.java
 * @compile -Werror Members.java ReflectiveAccessOnlyLint.java
 * @compile -Xlint:all,-preview,-reflective-access-only -Werror Members.java ReflectiveAccessOnlyLint.java
 */

import java.lang.annotation.Target;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

import static java.lang.annotation.ElementType.METHOD;
import static java.lang.annotation.ElementType.RECORD_COMPONENT;

class ReflectiveAccessOnlyLint extends Members {
    int fields(Members m) {
        value = 1;
        m.value++;
        int[] row = (m.rows)[0];
        m.rows[0][0] = 2;                     // Only the outer subscript warns
        int[] alias = m.rows[0];
        alias[0] = m.rows.length;             // Neither access warns
        m.both[0] += 1;                       // Field and subscript both warn
        return value;
    }

    void overrides(Base base, Derived derived) {
        base.restrictedCall();
        derived.restrictedCall();
        base.openCall();
        derived.openCall();
        IntSupplier b1 = base::restrictedCall;
        IntSupplier d1 = derived::restrictedCall;
        IntSupplier b2 = base::openCall;
        IntSupplier d2 = derived::openCall;

        Object e1 = ((String[]) (base.restrictedElements()))[0];
        Object e2 = derived.restrictedElements()[0];
        base.openElements()[0] = "";
        derived.openElements()[0] = "";
        Supplier<Object[]> ref = base::restrictedElements;
        int length = derived.openElements().length;
    }

    void records(Implicit implicit, Explicit explicit) {
        IntSupplier ref = implicit::value;
        int value = implicit.value();
        int length = implicit.elements().length;
        implicit.elements()[0]++;
        implicit.both()[0] = 1;
        int bothLength = implicit.both().length;  // Only the call warns
        explicit.open()[0]++;
        explicit.restricted()[0]++;
    }

    record Declared(@java.lang.invoke.ReflectiveAccessOnly int value) {
        public int value() { return value; }  // User-written access to the backing field
    }

    int declared(Declared r) {
        return r.value();                     // The explicit accessor is unrestricted
    }

    @SuppressWarnings("reflective-access-only")
    void suppressed(Implicit rec) {
        value++;
        rec.both()[0] = rec.value();
    }

    @interface Code { int value(); }

    @Code(Constants.CODE)
    static class Constants {
        @java.lang.invoke.ReflectiveAccessOnly static final int CODE = 42;
    }

    record Tagged(@Code(Constants.CODE) int value) {}  // One warning despite propagation

    @Target(RECORD_COMPONENT)
    @interface ComponentCode { int value(); }

    @Target(METHOD)
    @interface AccessorCode { int value(); }

    record Targeted(@ComponentCode(Constants.CODE)
                    @AccessorCode(Constants.CODE) int value) {}

    @SuppressWarnings("reflective-access-only")
    record Suppressed(@ComponentCode(Constants.CODE) @AccessorCode(Constants.CODE) int value) {}

    enum Direction { @java.lang.invoke.ReflectiveAccessOnly FORWARD, BACK }

    int step(Direction direction) {
        return switch (direction) {
            case FORWARD -> 1;
            case BACK -> -1;
        };
    }
}
