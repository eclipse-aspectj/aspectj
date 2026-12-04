/* *******************************************************************
 * Copyright (c) 2026 Contributors
 * All rights reserved.
 * This program and the accompanying materials are made available
 * under the terms of the Eclipse Public License v 2.0
 * which accompanies this distribution and is available at
 * https://www.eclipse.org/org/documents/epl-2.0/EPL-2.0.txt
 * ******************************************************************/
package org.aspectj.weaver.bcel.asm;

import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicInteger;

import org.aspectj.weaver.BCException;
import org.aspectj.weaver.bcel.BcelWorld;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import junit.framework.TestCase;

public class StackMapAdderTest extends TestCase {

	private final BcelWorld world = new BcelWorld();

	/**
	 * ASM 9.11 limits the work done to compute the frames of one method. Weaving can make a method much bigger than it was in the
	 * source, so the limits must not stop valid code from being woven (GitHub issue 393). With the default limits this method
	 * is too much for ASM: frame computation fails with 'Too many operations'.
	 */
	public void testMethodNeedingMoreThanTheDefaultAsmLimits() throws Exception {
		int locals = 250, branches = 3000;
		byte[] unframed = classWithComputeMethod("Big", locals, branches);

		byte[] framed = StackMapAdder.addStackMaps(world, "Big", unframed);

		assertTrue("stackmap frames expected", countFrames(framed) > 0);
		// The JVM verifies the class when it is first used, which fails without correct frames
		assertEquals(expectedResult(1, locals, branches), compute(framed, "Big", 1));
		assertEquals(expectedResult(0xFFFF, locals, branches), compute(framed, "Big", 0xFFFF));
	}

	/**
	 * A class that cannot be processed must not stop other classes getting stackmaps: the failure is reported for that class
	 * only (and it is not returned without stackmaps, which would fail verification later).
	 */
	public void testFailureForOneClassDoesNotAffectOthers() throws Exception {
		try {
			StackMapAdder.addStackMaps(world, "Broken", new byte[] { 1, 2, 3 });
			fail("expected a BCException for a class that cannot be read");
		} catch (BCException expected) {
			assertTrue(expected.getMessage(), expected.getMessage().contains("'Broken'"));
		}
		assertTrue("ASM is still available", AsmDetector.isAsmAround);

		byte[] framed = StackMapAdder.addStackMaps(world, "Small", classWithComputeMethod("Small", 2, 4));

		assertTrue("stackmap frames expected", countFrames(framed) > 0);
		assertEquals(expectedResult(3, 2, 4), compute(framed, "Small", 3));
	}

	/**
	 * Generates a class with 'public static int compute(int seed)', which has the given number of local variables and branches,
	 * and no stackmap frames.
	 */
	private static byte[] classWithComputeMethod(String name, int locals, int branches) {
		ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
		cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, name, null, "java/lang/Object", null);
		MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "compute", "(I)I", null, null);
		mv.visitCode();
		for (int i = 0; i < locals; i++) { // int v_i = seed + i
			mv.visitVarInsn(Opcodes.ILOAD, 0);
			mv.visitIntInsn(Opcodes.SIPUSH, i);
			mv.visitInsn(Opcodes.IADD);
			mv.visitVarInsn(Opcodes.ISTORE, 1 + i);
		}
		for (int j = 0; j < branches; j++) { // if ((seed & mask) != 0) v_k += n
			Label skip = new Label();
			mv.visitVarInsn(Opcodes.ILOAD, 0);
			mv.visitIntInsn(Opcodes.SIPUSH, 1 << (j % 16));
			mv.visitInsn(Opcodes.IAND);
			mv.visitJumpInsn(Opcodes.IFEQ, skip);
			mv.visitIincInsn(1 + j % locals, j % 7 + 1);
			mv.visitLabel(skip);
		}
		mv.visitInsn(Opcodes.ICONST_0); // r ^= v_i
		for (int i = 0; i < locals; i++) {
			mv.visitVarInsn(Opcodes.ILOAD, 1 + i);
			mv.visitInsn(Opcodes.IXOR);
		}
		mv.visitInsn(Opcodes.IRETURN);
		mv.visitMaxs(0, 0);
		mv.visitEnd();
		cw.visitEnd();
		return cw.toByteArray();
	}

	private static int expectedResult(int seed, int locals, int branches) {
		int[] v = new int[locals];
		for (int i = 0; i < locals; i++) {
			v[i] = seed + i;
		}
		for (int j = 0; j < branches; j++) {
			if ((seed & (1 << (j % 16))) != 0) {
				v[j % locals] += j % 7 + 1;
			}
		}
		int r = 0;
		for (int value : v) {
			r ^= value;
		}
		return r;
	}

	private static int countFrames(byte[] classFile) {
		AtomicInteger frames = new AtomicInteger();
		new ClassReader(classFile).accept(new ClassVisitor(Opcodes.ASM9) {
			@Override
			public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
				return new MethodVisitor(Opcodes.ASM9) {
					@Override
					public void visitFrame(int type, int numLocal, Object[] local, int numStack, Object[] stack) {
						frames.incrementAndGet();
					}
				};
			}
		}, 0);
		return frames.get();
	}

	private static int compute(byte[] classFile, String name, int seed) throws Exception {
		ClassLoader loader = new ClassLoader(StackMapAdderTest.class.getClassLoader()) {
			@Override
			protected Class<?> findClass(String className) throws ClassNotFoundException {
				if (className.equals(name)) {
					return defineClass(name, classFile, 0, classFile.length);
				}
				throw new ClassNotFoundException(className);
			}
		};
		Method compute = loader.loadClass(name).getMethod("compute", int.class);
		return (Integer) compute.invoke(null, seed);
	}
}
