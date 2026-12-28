package com.zdzy.licensed.core;

import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

/**
 * 密钥解析与签名校验工具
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
}
