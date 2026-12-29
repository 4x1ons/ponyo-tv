package com.github.catvod.crawler;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ProtectedInitJarTest {

    @Test
    public void isProcessExitMethod_detectsAllProcessKillVariants() {
        assertTrue(ProtectedInitJar.isProcessExitMethod("Landroid/os/Process;", "killProcess"));
        assertTrue(ProtectedInitJar.isProcessExitMethod("Landroid/os/Process;", "sendSignal"));
        assertTrue(ProtectedInitJar.isProcessExitMethod("Ljava/lang/System;", "exit"));
        assertTrue(ProtectedInitJar.isProcessExitMethod("Ljava/lang/Runtime;", "exit"));
        assertTrue(ProtectedInitJar.isProcessExitMethod("Ljava/lang/Runtime;", "halt"));

        assertFalse(ProtectedInitJar.isProcessExitMethod("Ljava/lang/System;", "currentTimeMillis"));
        assertFalse(ProtectedInitJar.isProcessExitMethod("Landroid/os/Process;", "myPid"));
        assertFalse(ProtectedInitJar.isProcessExitMethod("Ljava/lang/Runtime;", "getRuntime"));
        assertFalse(ProtectedInitJar.isProcessExitMethod(null, "exit"));
        assertFalse(ProtectedInitJar.isProcessExitMethod("Ljava/lang/System;", null));
    }

    @Test
    public void hasProcessExitDex_detectsInvokeStaticSystemExit() {
        byte[] dex = buildMinimalDex("Ljava/lang/System;", "exit", 0x71);
        assertTrue(ProtectedInitJar.hasProcessExitDex(dex));
    }

    @Test
    public void hasProcessExitDex_detectsInvokeStaticRangeRuntimeHalt() {
        byte[] dex = buildMinimalDex("Ljava/lang/Runtime;", "halt", 0x77);
        assertTrue(ProtectedInitJar.hasProcessExitDex(dex));
    }

    @Test
    public void hasProcessExitDex_ignoresBenignSystemCall() {
        byte[] dex = buildMinimalDex("Ljava/lang/System;", "currentTimeMillis", 0x71);
        assertFalse(ProtectedInitJar.hasProcessExitDex(dex));
    }

    /**
     * Build a minimal valid DEX byte array with one class, one direct method, and a single
     * invoke opcode targeting {@code targetClass->targetMethod}.
     */
    private static byte[] buildMinimalDex(String targetClass, String targetMethod, int invokeOpcode) {
        List<String> strings = Arrays.asList("Lcom/test/Sample;", targetClass, "run", targetMethod);
        int headerSize = 0x70;
        int stringIdsOff = headerSize;
        int stringIdsSize = strings.size();
        int typeIdsOff = stringIdsOff + stringIdsSize * 4;
        int typeIdsSize = 2; // 0: Sample, 1: targetClass
        int methodIdsOff = typeIdsOff + typeIdsSize * 4;
        int methodIdsSize = 2; // 0: Sample->run, 1: targetClass->targetMethod
        int classDefsOff = methodIdsOff + methodIdsSize * 8;
        int classDefsSize = 1;

        ByteArrayOutputStream tail = new ByteArrayOutputStream();
        int tailBase = classDefsOff + classDefsSize * 32;

        int[] stringDataOffs = new int[stringIdsSize];
        for (int i = 0; i < stringIdsSize; i++) {
            stringDataOffs[i] = tailBase + tail.size();
            byte[] utf = strings.get(i).getBytes(StandardCharsets.UTF_8);
            tail.write(utf.length);
            tail.write(utf, 0, utf.length);
            tail.write(0);
        }

        // Align to 4 bytes for code_item
        while (tail.size() % 4 != 0) tail.write(0);
        int codeOff = tailBase + tail.size();
        ByteBuffer code = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN);
        code.putShort((short) 2); // registers_size
        code.putShort((short) 0); // ins_size
        code.putShort((short) 1); // outs_size
        code.putShort((short) 0); // tries_size
        code.putInt(0);           // debug_info_off
        code.putInt(4);           // insns_size (4 16-bit code units)
        code.put((byte) invokeOpcode);
        code.put((byte) 0x00);
        code.putShort((short) 1); // method_idx = 1 (targetClass->targetMethod)
        code.putShort((short) 0); // register arg
        code.putShort((short) 0x000e); // return-void
        tail.write(code.array(), 0, code.capacity());

        int classDataOff = tailBase + tail.size();
        tail.write(0); // static_fields_size
        tail.write(0); // instance_fields_size
        tail.write(1); // direct_methods_size
        tail.write(0); // virtual_methods_size
        tail.write(0); // method_idx_diff = 0
        tail.write(1); // access_flags = PUBLIC
        writeUleb(tail, codeOff);

        byte[] tailBytes = tail.toByteArray();
        ByteBuffer buf = ByteBuffer.allocate(tailBase + tailBytes.length).order(ByteOrder.LITTLE_ENDIAN);
        buf.put(new byte[]{'d', 'e', 'x', '\n', '0', '3', '5', 0});
        buf.putInt(0x38, stringIdsSize);
        buf.putInt(0x3c, stringIdsOff);
        buf.putInt(0x40, typeIdsSize);
        buf.putInt(0x44, typeIdsOff);
        buf.putInt(0x58, methodIdsSize);
        buf.putInt(0x5c, methodIdsOff);
        buf.putInt(0x60, classDefsSize);
        buf.putInt(0x64, classDefsOff);

        for (int i = 0; i < stringIdsSize; i++) {
            buf.putInt(stringIdsOff + i * 4, stringDataOffs[i]);
        }
        buf.putInt(typeIdsOff, 0);     // Sample
        buf.putInt(typeIdsOff + 4, 1); // targetClass

        // method 0: Sample->run
        buf.putShort(methodIdsOff, (short) 0);
        buf.putShort(methodIdsOff + 2, (short) 0);
        buf.putInt(methodIdsOff + 4, 2);
        // method 1: targetClass->targetMethod
        buf.putShort(methodIdsOff + 8, (short) 1);
        buf.putShort(methodIdsOff + 10, (short) 0);
        buf.putInt(methodIdsOff + 12, 3);

        // class_def 0: Sample
        buf.putInt(classDefsOff, 0);
        buf.putInt(classDefsOff + 24, classDataOff);

        buf.position(tailBase);
        buf.put(tailBytes);
        return buf.array();
    }

    private static void writeUleb(ByteArrayOutputStream out, int value) {
        int v = value;
        do {
            int b = v & 0x7f;
            v >>>= 7;
            if (v != 0) b |= 0x80;
            out.write(b);
        } while (v != 0);
    }
}
