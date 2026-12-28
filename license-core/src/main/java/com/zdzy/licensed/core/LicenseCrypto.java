package com.zdzy.licensed.core;

import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.Locale;

/**
 * 密钥解析、签名校验与 MAC 地址规范化工具
 */
public final class LicenseCrypto {

    public static final String SIGNATURE_ALGORITHM = "SHA256withRSA";

    private LicenseCrypto() {
    }

    /**
     * 解析 PEM 或 Base64 编码的 X.509 RSA 公钥
     */
    public static PublicKey parseRsaPublicKey(String content) {
        if (content == null) {
            throw new IllegalArgumentException("公钥内容为空");
        }
        String base64 = content
                .replace("-----BEGIN PUBLIC KEY-----", "")
                .replace("-----END PUBLIC KEY-----", "")
                .replaceAll("\\s", "");
        if (base64.length() == 0) {
            throw new IllegalArgumentException("公钥内容为空");
        }
        byte[] der;
        try {
            der = Base64.getDecoder().decode(base64);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("公钥不是有效的 Base64 内容");
        }
        try {
            KeyFactory factory = KeyFactory.getInstance("RSA");
            return factory.generatePublic(new X509EncodedKeySpec(der));
        } catch (Exception e) {
            throw new IllegalArgumentException("公钥不是有效的 RSA X.509 公钥");
        }
    }

    /**
     * 使用指定公钥校验载荷签名
     */
    public static boolean verify(PublicKey publicKey, byte[] payload, byte[] signature) {
        try {
            Signature verifier = Signature.getInstance(SIGNATURE_ALGORITHM);
            verifier.initVerify(publicKey);
            verifier.update(payload);
            return verifier.verify(signature);
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 规范化 MAC 地址为两位大写十六进制、冒号分隔格式，非法地址返回 null
     */
    public static String normalizeMac(String mac) {
        if (mac == null) {
            return null;
        }
        String cleaned = mac.trim().replace('-', ':').replace(".", "").replace(" ", "");
        if (cleaned.length() == 12 && cleaned.indexOf(':') < 0) {
            StringBuilder grouped = new StringBuilder();
            for (int i = 0; i < 12; i += 2) {
                if (i > 0) {
                    grouped.append(':');
                }
                grouped.append(cleaned, i, i + 2);
            }
            cleaned = grouped.toString();
        }
        String[] parts = cleaned.split(":", -1);
        if (parts.length != 6) {
            return null;
        }
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            String part = parts[i];
            if (part.length() != 2 || !isHex(part)) {
                return null;
            }
            if (i > 0) {
                result.append(':');
            }
            result.append(part.toUpperCase(Locale.ROOT));
        }
        return result.toString();
    }

    private static boolean isHex(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
            if (!hex) {
                return false;
            }
        }
        return true;
    }
}
