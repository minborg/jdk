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
 * @summary Field instructions resolve and validate their operands only when inspected
 * @run junit BoundFieldInstructionTest
 */

import java.lang.classfile.ClassFile;
import java.lang.classfile.Instruction;
import java.lang.classfile.Opcode;
import java.lang.classfile.attribute.CodeAttribute;
import java.lang.classfile.constantpool.ConstantPoolException;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

import static java.lang.constant.ConstantDescs.CD_int;
import static java.lang.constant.ConstantDescs.CD_void;
import static org.junit.jupiter.api.Assertions.*;

class BoundFieldInstructionTest {
    private static final ClassFile CF = ClassFile.of();
    private static final List<Opcode> OPCODES =
            List.of(Opcode.GETSTATIC, Opcode.PUTSTATIC, Opcode.GETFIELD, Opcode.PUTFIELD);

    private static byte[] fixture() {
        var owner = ClassDesc.of("FieldFixture");
        return CF.build(owner, cb -> cb
                .withField("s", CD_int, ClassFile.ACC_STATIC)
                .withField("v", CD_int, 0)
                .withMethodBody("copy", MethodTypeDesc.of(CD_void, owner), ClassFile.ACC_STATIC,
                        code -> code.getstatic(owner, "s", CD_int).putstatic(owner, "s", CD_int)
                                .aload(0).aload(0).getfield(owner, "v", CD_int)
                                .putfield(owner, "v", CD_int).return_()));
    }

    private static List<FieldInstruction> fields(byte[] bytes) {
        var code = CF.parse(bytes).methods().getFirst().code().orElseThrow();
        var result = new ArrayList<FieldInstruction>();
        code.forEach(element -> {
            if (element instanceof FieldInstruction field) result.add(field);
        });
        assertEquals(OPCODES, result.stream().map(Instruction::opcode).toList());
        return result;
    }

    @Test
    void validOperands() {
        var fields = fields(fixture());
        for (var field : fields) {
            var entry = field.field();
            assertEquals("FieldFixture", entry.owner().asInternalName());
            assertEquals(switch (field.opcode()) {
                case GETSTATIC, PUTSTATIC -> "s";
                case GETFIELD, PUTFIELD -> "v";
                default -> throw new AssertionError(field.opcode());
            }, entry.nameAndType().name().stringValue());
            assertEquals("I", entry.nameAndType().type().stringValue());
            assertSame(entry, field.field());
            assertSame(entry.owner(), field.owner());
            assertSame(entry.nameAndType().name(), field.name());
            assertSame(entry.nameAndType().type(), field.type());
        }
    }

    @Test
    void malformedOperands() {
        byte[] valid = fixture();
        var model = CF.parse(valid);
        var code = (CodeAttribute) model.methods().getFirst().code().orElseThrow();
        byte[] bytecode = code.codeArray();
        int start = findCode(valid, bytecode);
        for (int badIndex : new int[] {0, model.constantPool().size(), model.thisClass().index()}) {
            byte[] malformed = valid.clone();
            var patched = ByteBuffer.wrap(malformed);
            int position = start;
            for (var element : code) {
                if (element instanceof Instruction instruction) {
                    if (instruction instanceof FieldInstruction) {
                        patched.putShort(position + 1, (short) badIndex);
                    }
                    position += instruction.sizeInBytes();
                }
            }
            assertEquals(start + bytecode.length, position);
            // Parsing and enumerating the opcodes must succeed before any operand is resolved.
            for (var field : fields(malformed)) {
                assertThrows(ConstantPoolException.class, field::field);
                assertThrows(ConstantPoolException.class, field::owner);
                assertThrows(ConstantPoolException.class, field::name);
                assertThrows(ConstantPoolException.class, field::type);
                assertThrows(ConstantPoolException.class, field::field);
            }
        }
    }

    private static int findCode(byte[] bytes, byte[] code) {
        int start = -1;
        for (int i = 0; i <= bytes.length - code.length; i++) {
            if (Arrays.equals(bytes, i, i + code.length, code, 0, code.length)) {
                assertEquals(-1, start, "Fixture must have exactly one matching code array");
                start = i;
            }
        }
        assertTrue(start >= 0);
        return start;
    }
}
