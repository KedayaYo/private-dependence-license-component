package com.zdzy.licensed.core;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;

/**
 * 许可证文件与二进制载荷编解码，不负责签名校验
 */
public final class LicenseFormat {

    public static final int FORMAT_VERSION = 1;
    public static final String FILE_HEADER = "LICENSE-V1";
    public static final int MAGIC = 0x434C4943;

    private static final int MAX_STRING_BYTES = 8192;
    private static final int MAX_LIST_SIZE = 1024;

    private LicenseFormat() {
    }

    /**
     * 将授权信息编码为待签名载荷字节
     */
    public static byte[] encodePayload(LicenseInfo info) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeInt(MAGIC);
            out.writeByte(FORMAT_VERSION);
            writeString(out, info.getLicenseId());
            writeString(out, info.getCustomer());
            out.writeLong(info.getIssuedAtMillis());
            out.writeLong(info.getNotBeforeMillis());
            out.writeLong(info.getExpiresAtMillis());
            writeList(out, info.getProducts());
            writeList(out, info.getMacAddresses());
            out.flush();
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("授权载荷编码失败", e);
        }
    }

    /**
     * 解码载荷字节；应在验签通过后调用
     */
    public static LicenseInfo decodePayload(byte[] payload) {
        if (payload == null) {
            throw new IllegalArgumentException("载荷为空");
        }
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload));
            int magic = in.readInt();
            if (magic != MAGIC) {
                throw new IllegalArgumentException("载荷标识不正确");
            }
            int version = in.readUnsignedByte();
            if (version != FORMAT_VERSION) {
                throw new IllegalArgumentException("不支持的载荷版本: " + version);
            }
            String licenseId = readString(in);
            String customer = readString(in);
            long issuedAt = in.readLong();
            long notBefore = in.readLong();
            long expiresAt = in.readLong();
            List<String> products = readList(in);
            List<String> macAddresses = readList(in);
            if (in.read() != -1) {
                throw new IllegalArgumentException("载荷存在多余数据");
            }
            List<String> normalizedMacs = new ArrayList<String>(macAddresses.size());
            for (String mac : macAddresses) {
                String normalized = LicenseCrypto.normalizeMac(mac);
                if (normalized == null) {
                    throw new IllegalArgumentException("载荷包含无效 MAC 地址");
                }
                normalizedMacs.add(normalized);
            }
            return new LicenseInfo(version, licenseId, customer, issuedAt, notBefore, expiresAt, products, normalizedMacs);
        } catch (IOException e) {
            throw new IllegalArgumentException("载荷格式无效", e);
        }
    }

    /**
     * 将载荷与签名编码为文本许可证文件内容
     */
    public static String encodeLicenseFile(byte[] payload, byte[] signature) {
        Base64.Encoder encoder = Base64.getEncoder();
        return FILE_HEADER + "\n"
                + encoder.encodeToString(payload) + "\n"
                + encoder.encodeToString(signature) + "\n";
    }

    /**
     * 将许可证文本文件解码为原始载荷与签名字节，不解读载荷字段
     */
    public static SignedContent decodeLicenseFile(byte[] fileBytes) {
        String text;
        try {
            text = new String(fileBytes, StandardCharsets.UTF_8);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("许可证不是有效文本");
        }
        String[] rawLines = text.split("\r?\n", -1);
        List<String> lines = new ArrayList<String>();
        for (String line : rawLines) {
            String trimmed = line.trim();
            if (trimmed.length() > 0) {
                lines.add(trimmed);
            }
        }
        if (lines.size() != 3 || !FILE_HEADER.equals(lines.get(0))) {
            throw new IllegalArgumentException("许可证文件头或行数不正确");
        }
        try {
            byte[] payload = Base64.getDecoder().decode(lines.get(1));
            byte[] signature = Base64.getDecoder().decode(lines.get(2));
            if (payload.length == 0 || signature.length == 0) {
                throw new IllegalArgumentException("许可证内容为空");
            }
            return new SignedContent(payload, signature);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("许可证不是有效的 Base64 内容");
        }
    }

    private static void writeString(DataOutputStream out, String value) throws IOException {
        if (value == null) {
            throw new IllegalArgumentException("字段不能为 null");
        }
        byte[] data = value.getBytes(StandardCharsets.UTF_8);
        if (data.length > MAX_STRING_BYTES) {
            throw new IllegalArgumentException("字段长度超出限制");
        }
        out.writeInt(data.length);
        out.write(data);
    }

    private static String readString(DataInputStream in) throws IOException {
        int length = in.readInt();
        if (length < 0 || length > MAX_STRING_BYTES) {
            throw new IllegalArgumentException("字段长度无效");
        }
        byte[] data = new byte[length];
        in.readFully(data);
        return new String(data, StandardCharsets.UTF_8);
    }

    private static void writeList(DataOutputStream out, List<String> values) throws IOException {
        if (values == null || values.size() > MAX_LIST_SIZE) {
            throw new IllegalArgumentException("列表无效");
        }
        out.writeInt(values.size());
        for (String value : values) {
            writeString(out, value);
        }
    }

    private static List<String> readList(DataInputStream in) throws IOException {
        int count = in.readInt();
        if (count < 0 || count > MAX_LIST_SIZE) {
            throw new IllegalArgumentException("列表数量无效");
        }
        List<String> values = new ArrayList<String>(count);
        for (int i = 0; i < count; i++) {
            values.add(readString(in));
        }
        return Collections.unmodifiableList(values);
    }

    /**
     * 许可证文件中解码出的原始载荷与签名
     */
    public static final class SignedContent {
        private final byte[] payload;
        private final byte[] signature;

        /**
         * 创建原始内容对象
         */
        public SignedContent(byte[] payload, byte[] signature) {
            this.payload = payload.clone();
            this.signature = signature.clone();
        }

        /**
         * 返回原始载荷字节
         */
        public byte[] getPayload() {
            return payload.clone();
        }

        /**
         * 返回签名字节
         */
        public byte[] getSignature() {
            return signature.clone();
        }
    }
}
