package com.craftstudio.hostagent;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.nio.charset.StandardCharsets;
import java.security.ProtectionDomain;

/**
 * CS Launcher Plus host agent. The Java edition's integrated server builds its player list as
 * {@code new IntegratedPlayerList(server, registries, storage)} whose constructor calls
 * {@code super(server, registries, storage, 8)}: the LAN world takes 8 players, full stop. This
 * agent finds that class by shape (no mappings: it is the only class with a 3-object
 * constructor that pushes the literal 8 into a 4-argument super constructor and also declares a
 * {@code (SocketAddress, GameProfile)} login check) and replaces the 8 with
 * {@code Integer.getInteger("cs.host.maxPlayers", 8)}. Nothing else is touched; a class that
 * does not match is returned untransformed (null).
 */
public final class HostAgent {
    public static final String PROPERTY = "cs.host.maxPlayers";
    private static final byte[] NEEDLE = "java/net/SocketAddress".getBytes(StandardCharsets.US_ASCII);

    private HostAgent() {}

    public static void premain(String args, Instrumentation inst) {
        inst.addTransformer(new ClassFileTransformer() {
            @Override
            public byte[] transform(ClassLoader loader, String name, Class<?> redefined, ProtectionDomain pd, byte[] bytes) {
                try {
                    if (name == null || name.startsWith("java/") || name.startsWith("sun/") || name.startsWith("jdk/")) return null;
                    if (PIPELINE_VALIDATOR.equals(name)) {
                        byte[] out = patchValidateSPIRV(name, bytes);
                        if (out != null) return out;
                    }
                    if (VULKAN_GPU_SURFACE.equals(name)) {
                        byte[] out = patchPreTransform(name, bytes);
                        if (out != null) return out;
                    }
                    if (contains(bytes, PUBLISH_NEEDLE)) {
                        byte[] out = patchPublish(name, bytes);
                        if (out != null) return out;
                    }
                    if (!contains(bytes, NEEDLE)) return null;
                    return patch(name, bytes);
                } catch (Throwable t) {
                    System.err.println("[cs-host-agent] skipped " + name + ": " + t);
                    return null;
                }
            }
        }, false);
        System.out.println("[cs-host-agent] ready, " + PROPERTY + "=" + System.getProperty(PROPERTY, "(unset: 8)"));
    }

    // ---- 26.x: the Multiplayer Options screen opens the world without a log line ----
    //
    // Up to 25.x "Open to LAN" logged "Started serving on <port>" and echoed "Local game hosted on
    // port <port>" in chat; the launcher reads that line to start e4mc. Since 26.2 the Multiplayer
    // Options screen shows the port on the screen itself (a text widget) and the server logs
    // nothing, so the launcher never learned the port. The 26.x client is unobfuscated: the
    // integrated server declares an int field "publishedPort" and boolean methods named
    // "publishServer"; this patch appends one line to stdout when they return, and one when the
    // world is unpublished:
    //     [cs-host] published=true port=25565
    //     [cs-host] Stopping server publish
    private static final byte[] PUBLISH_NEEDLE = "publishedPort".getBytes(StandardCharsets.US_ASCII);
    public static final String PUBLISH_LINE = "[cs-host] published=";
    public static final String UNPUBLISH_LINE = "[cs-host] Stopping server publish";

    /** The patched integrated server, or null when {@code bytes} is some other class. */
    static byte[] patchPublish(String name, byte[] bytes) {
        ClassNode cn = new ClassNode();
        new ClassReader(bytes).accept(cn, 0);
        boolean portField = false;
        for (org.objectweb.asm.tree.FieldNode f : cn.fields) if ("publishedPort".equals(f.name) && "I".equals(f.desc)) portField = true;
        if (!portField) return null;
        boolean hasGetPort = false;
        for (MethodNode m : cn.methods) if ("getPort".equals(m.name) && "()I".equals(m.desc)) hasGetPort = true;
        int patched = 0;
        for (MethodNode m : cn.methods) {
            if ((m.access & Opcodes.ACC_STATIC) != 0 || (m.access & Opcodes.ACC_ABSTRACT) != 0) continue;
            if ("publishServer".equals(m.name) && m.desc.endsWith(")Z")) {
                InsnList insns = m.instructions;
                for (AbstractInsnNode n = insns.getFirst(); n != null; n = n.getNext()) {
                    if (n.getOpcode() != Opcodes.IRETURN) continue;
                    // stack: [Z] -> "[cs-host] published=" + Z + " port=" + getPort()  (no branches: no new frames)
                    InsnList add = new InsnList();
                    add.add(new InsnNode(Opcodes.DUP));
                    add.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/String", "valueOf", "(Z)Ljava/lang/String;", false));
                    add.add(new LdcInsnNode(PUBLISH_LINE));
                    add.add(new InsnNode(Opcodes.SWAP));
                    add.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/String", "concat", "(Ljava/lang/String;)Ljava/lang/String;", false));
                    add.add(new LdcInsnNode(" port="));
                    add.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/String", "concat", "(Ljava/lang/String;)Ljava/lang/String;", false));
                    add.add(new org.objectweb.asm.tree.VarInsnNode(Opcodes.ALOAD, 0));
                    add.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, cn.name, "getPort", "()I", false));
                    add.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/Integer", "toString", "(I)Ljava/lang/String;", false));
                    add.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/String", "concat", "(Ljava/lang/String;)Ljava/lang/String;", false));
                    add.add(new org.objectweb.asm.tree.FieldInsnNode(Opcodes.GETSTATIC, "java/lang/System", "out", "Ljava/io/PrintStream;"));
                    add.add(new InsnNode(Opcodes.SWAP));
                    add.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/io/PrintStream", "println", "(Ljava/lang/String;)V", false));
                    insns.insertBefore(n, add);
                    patched++;
                }
            } else if ("unpublishServer".equals(m.name) || "teardownPublishedState".equals(m.name)) {
                InsnList add = new InsnList();
                add.add(new org.objectweb.asm.tree.FieldInsnNode(Opcodes.GETSTATIC, "java/lang/System", "out", "Ljava/io/PrintStream;"));
                add.add(new LdcInsnNode(UNPUBLISH_LINE));
                add.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/io/PrintStream", "println", "(Ljava/lang/String;)V", false));
                m.instructions.insert(add);
                patched++;
            }
        }
        if (patched == 0 || !hasGetPort) {
            if (patched > 0) System.out.println("[cs-host-agent] " + name + " has publishServer but no getPort(): left alone");
            return null;
        }
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cn.accept(cw);
        System.out.println("[cs-host-agent] publish hook installed in " + name);
        return cw.toByteArray();
    }

    // ---- 26.x: SPIRV validation needs SPIRV-Tools, which the Android shaderc build lacks ----
    //
    // Minecraft.loadCriticalShaders compiles the UI shaders through shaderc and then runs each
    // SPIR-V module through PipelineValidator.validateSPIRV -> SPV.spvContextCreate/spvValidateBinary.
    // The shaderc library the Android stack loads exports the full shaderc_* API but not
    // SPIRV-Tools' spv* symbols, so SPV$Functions' clinit dies with "A required function is
    // missing: spvSoftwareVersionString" before the game can reach the menu. Validation is
    // advisory — a genuinely broken SPIR-V would still fail later at pipeline creation — so the
    // method body is replaced with a plain return; everything else in the class is untouched.
    private static final String PIPELINE_VALIDATOR = "com/mojang/renderpearl/frontend/shaders/PipelineValidator";

    /** PipelineValidator with validateSPIRV() gutted, or null when the method is not there. */
    static byte[] patchValidateSPIRV(String name, byte[] bytes) {
        ClassNode cn = new ClassNode();
        new ClassReader(bytes).accept(cn, 0);
        boolean patched = false;
        for (MethodNode m : cn.methods) {
            if (!"validateSPIRV".equals(m.name)) continue;
            if (!m.desc.startsWith("(Ljava/lang/String;Ljava/nio/ByteBuffer;")) continue;
            m.instructions.clear();
            m.tryCatchBlocks = null;
            m.localVariables = null;
            m.visibleLocalVariableAnnotations = null;
            m.invisibleLocalVariableAnnotations = null;
            m.instructions.add(new InsnNode(Opcodes.RETURN));
            patched = true;
        }
        if (!patched) return null;
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cn.accept(cw);
        System.out.println("[cs-host-agent] SPIRV validation skipped in " + name);
        return cw.toByteArray();
    }

    // ---- 26.x: Android's swapchain transform rotated the whole game 90° ----
    //
    // VulkanGpuSurface copies VkSurfaceCapabilitiesKHR.currentTransform into the swapchain's
    // preTransform — correct on desktop (always IDENTITY) but wrong here: on a portrait-natural
    // phone held in landscape the TextureView-backed surface reports ROTATE_90/270, MC does not
    // pre-rotate its rendering to match, and the SurfaceTexture then rotates every frame90°
    // (portrait-looking menu, hotbar on the right edge). MC's content is already in display
    // space (the window is sized from the landscape GameView), so the swapchain must simply
    // promise VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR and leave the frame as rendered.
    private static final String VULKAN_GPU_SURFACE = "com/mojang/renderpearl/backend/vulkan/VulkanGpuSurface";

    /** VulkanGpuSurface with preTransform forced to IDENTITY, or null when the pattern is absent. */
    static byte[] patchPreTransform(String name, byte[] bytes) {
        ClassNode cn = new ClassNode();
        new ClassReader(bytes).accept(cn, 0);
        int patched = 0;
        for (MethodNode m : cn.methods) {
            for (AbstractInsnNode n = m.instructions.getFirst(); n != null; n = n.getNext()) {
                if (!(n instanceof MethodInsnNode)) continue;
                MethodInsnNode call = (MethodInsnNode) n;
                if (!"currentTransform".equals(call.name)) continue;
                AbstractInsnNode next = n.getNext();
                if (!(next instanceof MethodInsnNode) || !"preTransform".equals(((MethodInsnNode) next).name)) continue;
                // currentTransform()I pops the VkSurfaceCapabilitiesKHR ref and pushes the int that
                // preTransform(I)V takes. Replace it with POP + ICONST_1 (IDENTITY) so the stack
                // evolution — and therefore every StackMapTable frame — stays exactly as before.
                InsnList repl = new InsnList();
                repl.add(new InsnNode(Opcodes.POP));
                repl.add(new InsnNode(Opcodes.ICONST_1));
                m.instructions.insert(n, repl);
                m.instructions.remove(n);
                patched++;
            }
        }
        if (patched == 0) return null;
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cn.accept(cw);
        System.out.println("[cs-host-agent] swapchain preTransform forced to IDENTITY (" + patched + " site) in " + name);
        return cw.toByteArray();
    }

    /** The patched class, or null when {@code bytes} is not the integrated player list. */
    static byte[] patch(String name, byte[] bytes) {
        ClassNode cn = new ClassNode();
        new ClassReader(bytes).accept(cn, 0);
        boolean loginCheck = false;
        for (MethodNode m : cn.methods) {
            if (m.desc.startsWith("(Ljava/net/SocketAddress;L") && (m.access & Opcodes.ACC_STATIC) == 0) loginCheck = true;
        }
        if (!loginCheck) return null;
        int patched = 0;
        for (MethodNode m : cn.methods) {
            if (!"<init>".equals(m.name)) continue;
            InsnList insns = m.instructions;
            for (AbstractInsnNode n = insns.getFirst(); n != null; n = n.getNext()) {
                if (n.getOpcode() != Opcodes.BIPUSH || ((IntInsnNode) n).operand != 8) continue;
                AbstractInsnNode next = n.getNext();
                if (!(next instanceof MethodInsnNode)) continue;
                MethodInsnNode call = (MethodInsnNode) next;
                if (call.getOpcode() != Opcodes.INVOKESPECIAL || !"<init>".equals(call.name)) continue;
                if (!call.desc.endsWith("I)V") || cn.name.equals(call.owner) || !call.owner.equals(cn.superName)) continue;
                if (countArgs(call.desc) != 4) continue;
                InsnList repl = new InsnList();
                repl.add(new LdcInsnNode(PROPERTY));
                repl.add(new IntInsnNode(Opcodes.BIPUSH, 8));
                repl.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/Integer", "getInteger", "(Ljava/lang/String;I)Ljava/lang/Integer;", false));
                repl.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/Integer", "intValue", "()I", false));
                repl.add(new InsnNode(Opcodes.NOP));
                AbstractInsnNode last = repl.getLast();
                insns.insertBefore(n, repl);
                insns.remove(n);
                n = last;
                patched++;
            }
        }
        if (patched == 0) return null;
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cn.accept(cw);
        System.out.println("[cs-host-agent] player limit lifted in " + name + " (" + PROPERTY + "=" + System.getProperty(PROPERTY, "8") + ")");
        return cw.toByteArray();
    }

    /** Parameter count of a method descriptor. */
    static int countArgs(String desc) {
        int n = 0;
        int i = 1;
        while (desc.charAt(i) != ')') {
            char c = desc.charAt(i);
            if (c == 'L') { i = desc.indexOf(';', i) + 1; n++; }
            else if (c == '[') { i++; }
            else { i++; n++; }
        }
        return n;
    }

    static boolean contains(byte[] hay, byte[] needle) {
        outer:
        for (int i = 0; i <= hay.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) if (hay[i + j] != needle[j]) continue outer;
            return true;
        }
        return false;
    }
}
