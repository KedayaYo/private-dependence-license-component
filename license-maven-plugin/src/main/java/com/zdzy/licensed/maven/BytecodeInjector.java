package com.zdzy.licensed.maven;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.commons.SerialVersionUIDAdder;

/**
 * 使用 ASM 在类的静态初始化块开头插入授权校验调用，保持原类名、方法签名、注解与序列化版本号不变
 *
 * @author 陶添浩
 * @since 2026/12/28 15:58:00
 */
public final class BytecodeInjector {

    public static final String GUARD_OWNER = "com/zdzy/licensed/core/LicenseGuard";
    public static final String GUARD_METHOD = "check";
    public static final String GUARD_DESCRIPTOR = "(Ljava/lang/String;Ljava/lang/String;)V";

    private static final String STATIC_INITIALIZER = "<clinit>";

    private BytecodeInjector() {
    }

    /**
     * 对单个类文件注入类初始化校验，产品 ID 与公钥作为常量写入调用处；接口（含注解、package-info）与 module-info 不处理，返回 null
     */
    public static byte[] instrument(byte[] classBytes, String productId, String publicKey) {
        ClassReader reader = new ClassReader(classBytes);
        if ((reader.getAccess() & (Opcodes.ACC_INTERFACE | Opcodes.ACC_MODULE)) != 0) {
            return null;
        }
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        boolean initializerExists = hasStaticInitializer(reader);
        ClassVisitor visitor = new GuardVisitor(writer, productId, publicKey, initializerExists);
        if (!initializerExists) {
            // 新增静态初始化块会改变默认 serialVersionUID，须在注入前按原类结构算出并固定
            visitor = new SerialVersionUIDAdder(visitor);
        }
        reader.accept(visitor, 0);
        return writer.toByteArray();
    }

    /**
     * 判断类是否已声明静态初始化块
     */
    private static boolean hasStaticInitializer(ClassReader reader) {
        final boolean[] found = new boolean[1];
        reader.accept(new ClassVisitor(Opcodes.ASM9) {
            /**
             * 记录静态初始化块是否存在
             */
            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor,
                                             String signature, String[] exceptions) {
                if (STATIC_INITIALIZER.equals(name)) {
                    found[0] = true;
                }
                return null;
            }
        }, ClassReader.SKIP_CODE);
        return found[0];
    }

    /**
     * 在已有静态初始化块开头插入校验，没有静态初始化块时新增一个
     *
     * @author 陶添浩
     * @since 2026/12/28 15:58:00
     */
    private static final class GuardVisitor extends ClassVisitor {
        private final String productId;
        private final String publicKey;
        private final boolean initializerExists;

        /**
         * 创建注入访问器
         */
        private GuardVisitor(ClassVisitor delegate, String productId, String publicKey,
                             boolean initializerExists) {
            super(Opcodes.ASM9, delegate);
            this.productId = productId;
            this.publicKey = publicKey;
            this.initializerExists = initializerExists;
        }

        /**
         * 对静态初始化块返回插入校验调用的访问器
         */
        @Override
        public MethodVisitor visitMethod(int access, String name, String descriptor,
                                         String signature, String[] exceptions) {
            MethodVisitor delegate = super.visitMethod(access, name, descriptor, signature, exceptions);
            if (!STATIC_INITIALIZER.equals(name)) {
                return delegate;
            }
            return new MethodVisitor(Opcodes.ASM9, delegate) {
                /**
                 * 在方法体起始处插入授权校验调用
                 */
                @Override
                public void visitCode() {
                    super.visitCode();
                    insertCheck(this);
                }
            };
        }

        /**
         * 原类没有静态初始化块时新增仅含授权校验的静态初始化块
         */
        @Override
        public void visitEnd() {
            if (!initializerExists) {
                MethodVisitor method = super.visitMethod(Opcodes.ACC_STATIC, STATIC_INITIALIZER, "()V", null, null);
                method.visitCode();
                insertCheck(method);
                method.visitInsn(Opcodes.RETURN);
                method.visitMaxs(0, 0);
                method.visitEnd();
            }
            super.visitEnd();
        }

        /**
         * 写入授权校验调用指令
         */
        private void insertCheck(MethodVisitor method) {
            method.visitLdcInsn(productId);
            method.visitLdcInsn(publicKey);
            method.visitMethodInsn(Opcodes.INVOKESTATIC, GUARD_OWNER, GUARD_METHOD, GUARD_DESCRIPTOR, false);
        }
    }
}
