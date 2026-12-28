package com.zdzy.licensed.maven;

import com.zdzy.licensed.core.LicenseProductRegistry;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

/**
 * 读取输入 JAR，校验安全性条件，给类注入授权校验并写入新增资源
 *
 * @author 陶添浩
 * @since 2026/12/28 15:58:00
 */
public final class JarProcessor {

    public static final String PRODUCTS_RESOURCE = LicenseProductRegistry.PRODUCTS_RESOURCE;

    /**
     * 处理输入 JAR 并写入输出 JAR，接口与 module-info 之外的类全部加入授权校验
     */
    public TransformResult transform(Path inputJar, Path outputJar, ProtectedInput input,
                                     String publicKeyPem) throws IOException {
        if (!Files.isRegularFile(inputJar)) {
            throw new IOException("输入 JAR 不存在: " + inputJar);
        }
        int businessClassCount = 0;
        int protectedClassCount = 0;
        List<String> skippedTypes = new ArrayList<String>();
        List<String> resourceNames = new ArrayList<String>();
        String inputSha = sha256(Files.readAllBytes(inputJar));
        String publicKey = publicKeyPem.replaceAll("-----[^-]+-----|\\s", "");

        Path parent = outputJar.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        JarFile jarFile = new JarFile(inputJar.toFile());
        try {
            validateEntries(jarFile);
            Manifest originalManifest = jarFile.getManifest();
            Manifest manifest = cleanManifest(originalManifest);
            Set<String> written = new HashSet<String>();
            OutputStream fileOut = Files.newOutputStream(outputJar);
            JarOutputStream jarOut = new JarOutputStream(fileOut);
            try {
                writeEntry(jarOut, written, "META-INF/MANIFEST.MF", manifestBytes(manifest));
                Enumeration<JarEntry> entries = jarFile.entries();
                while (entries.hasMoreElements()) {
                    JarEntry entry = entries.nextElement();
                    String name = entry.getName();
                    if (entry.isDirectory()) {
                        // 保留空目录条目，否则 Spring 组件扫描无法发现 JAR 内的类
                        writeEntry(jarOut, written, name, new byte[0]);
                        continue;
                    }
                    if ("META-INF/MANIFEST.MF".equals(name) || isSignatureFile(name)) {
                        continue;
                    }
                    byte[] bytes = readAll(jarFile.getInputStream(entry));
                    if (name.endsWith(".class")) {
                        businessClassCount++;
                        byte[] guarded = BytecodeInjector.instrument(bytes, input.getProductId(), publicKey);
                        if (guarded == null) {
                            skippedTypes.add(name.substring(0, name.length() - ".class".length()).replace('/', '.'));
                        } else {
                            protectedClassCount++;
                            bytes = guarded;
                        }
                    } else {
                        resourceNames.add(name);
                    }
                    writeEntry(jarOut, written, name, bytes);
                }
                if (protectedClassCount == 0) {
                    throw new IOException("产品 " + input.getProductId() + " 没有可加入校验的类: " + input.getRawCoordinates());
                }
                writeEntry(jarOut, written, PRODUCTS_RESOURCE,
                        (LicenseProductRegistry.PRODUCT_ID_KEY + "=" + input.getProductId() + "\n"
                                + LicenseProductRegistry.PUBLIC_KEY_KEY + "=" + publicKey + "\n")
                                .getBytes(StandardCharsets.UTF_8));
            } finally {
                jarOut.close();
            }
        } finally {
            jarFile.close();
        }
        String outputSha = sha256(Files.readAllBytes(outputJar));
        return new TransformResult(inputSha, outputSha, businessClassCount, protectedClassCount,
                skippedTypes, resourceNames);
    }

    private void validateEntries(JarFile jarFile) throws IOException {
        Set<String> names = new HashSet<String>();
        Enumeration<JarEntry> entries = jarFile.entries();
        while (entries.hasMoreElements()) {
            JarEntry entry = entries.nextElement();
            String name = entry.getName();
            if (!names.add(name)) {
                throw new IOException("输入 JAR 存在重复条目: " + name);
            }
            String upper = name.toUpperCase(Locale.ROOT);
            if (isSignatureFile(name)) {
                throw new IOException("输入 JAR 已带数字签名，禁止加工签名 JAR: " + name);
            }
            if (upper.startsWith("BOOT-INF/") || upper.startsWith("WEB-INF/")) {
                throw new IOException("输入为嵌套可执行 JAR/归档，停止构建: " + name);
            }
            if (upper.endsWith(".JAR")) {
                throw new IOException("输入包含嵌套 JAR，停止构建: " + name);
            }
            if (PRODUCTS_RESOURCE.equals(name)) {
                throw new IOException("输入 JAR 已包含授权描述文件，疑似已封装的产物，禁止重复加工: " + name);
            }
        }
    }

    private boolean isSignatureFile(String name) {
        String upper = name.toUpperCase(Locale.ROOT);
        if (!upper.startsWith("META-INF/")) {
            return false;
        }
        String rest = upper.substring("META-INF/".length());
        if (rest.indexOf('/') >= 0) {
            return false;
        }
        return rest.endsWith(".SF") || rest.endsWith(".DSA") || rest.endsWith(".RSA") || rest.endsWith(".EC");
    }

    private Manifest cleanManifest(Manifest original) {
        Manifest manifest = new Manifest();
        Attributes target = manifest.getMainAttributes();
        target.putValue(Attributes.Name.MANIFEST_VERSION.toString(), "1.0");
        if (original != null) {
            for (java.util.Map.Entry<Object, Object> entry : original.getMainAttributes().entrySet()) {
                String key = String.valueOf(entry.getKey());
                String upper = key.toUpperCase(Locale.ROOT);
                if (upper.contains("DIGEST") || upper.equals("SIGNATURE-VERSION") || upper.equals("MAGIC")) {
                    continue;
                }
                if (Attributes.Name.MANIFEST_VERSION.toString().equalsIgnoreCase(key)) {
                    continue;
                }
                target.putValue(key, String.valueOf(entry.getValue()));
            }
        }
        return manifest;
    }

    private byte[] manifestBytes(Manifest manifest) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        manifest.write(out);
        return out.toByteArray();
    }

    private void writeEntry(JarOutputStream out, Set<String> written, String name, byte[] bytes) throws IOException {
        if (!written.add(name)) {
            throw new IOException("输出 JAR 出现重复条目: " + name);
        }
        JarEntry entry = new JarEntry(name);
        entry.setTime(0L);
        out.putNextEntry(entry);
        out.write(bytes);
        out.closeEntry();
    }

    private byte[] readAll(InputStream in) throws IOException {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        } finally {
            in.close();
        }
    }

    /**
     * 计算字节数组 SHA-256 十六进制摘要
     */
    public static String sha256(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder builder = new StringBuilder();
            for (byte b : digest) {
                builder.append(String.format("%02x", b & 0xFF));
            }
            return builder.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    /**
     * JAR 处理结果
     */
    public static final class TransformResult {
        private final String inputSha256;
        private final String outputSha256;
        private final int businessClassCount;
        private final int protectedClassCount;
        private final List<String> skippedTypes;
        private final List<String> resourceNames;

        /**
         * 创建处理结果
         */
        public TransformResult(String inputSha256, String outputSha256, int businessClassCount,
                               int protectedClassCount, List<String> skippedTypes, List<String> resourceNames) {
            this.inputSha256 = inputSha256;
            this.outputSha256 = outputSha256;
            this.businessClassCount = businessClassCount;
            this.protectedClassCount = protectedClassCount;
            this.skippedTypes = skippedTypes;
            this.resourceNames = resourceNames;
        }

        /**
         * 返回输入摘要
         */
        public String getInputSha256() {
            return inputSha256;
        }

        /**
         * 返回输出摘要
         */
        public String getOutputSha256() {
            return outputSha256;
        }

        /**
         * 返回业务类数量
         */
        public int getBusinessClassCount() {
            return businessClassCount;
        }

        /**
         * 返回加入授权校验的类数量
         */
        public int getProtectedClassCount() {
            return protectedClassCount;
        }

        /**
         * 返回未处理的类型名称
         */
        public List<String> getSkippedTypes() {
            return skippedTypes;
        }

        /**
         * 返回保留的资源条目名称
         */
        public List<String> getResourceNames() {
            return resourceNames;
        }
    }
}
