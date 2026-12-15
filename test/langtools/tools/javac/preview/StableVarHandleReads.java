/*
 * @test /nodynamiccopyright/
 * @summary Both stable VarHandle reads and their access modes require preview
 * @compile/fail/ref=StableVarHandleReads.out -XDrawDiagnostics StableVarHandleReads.java
 * @compile --enable-preview --source ${jdk.version} StableVarHandleReads.java
 */

import java.lang.invoke.VarHandle;
import java.util.function.ToIntFunction;

class StableVarHandleReads {
    int read(VarHandle handle, int[] array, int index) {
        return (int) handle.getStable(array, index);
    }

    Object readAcquire(VarHandle handle, Object receiver) {
        return handle.getStableAcquire(receiver);
    }

    ToIntFunction<Object> reference(VarHandle handle) {
        return handle::getStable;
    }

    ToIntFunction<Object> referenceAcquire(VarHandle handle) {
        return handle::getStableAcquire;
    }

    void checkModes(VarHandle handle) {
        handle.isAccessModeSupported(VarHandle.AccessMode.GET_STABLE);
        handle.isAccessModeSupported(VarHandle.AccessMode.GET_STABLE_ACQUIRE);
    }
}
