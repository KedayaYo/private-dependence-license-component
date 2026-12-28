package com.zdzy.licensed.generator;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * 生成 PKCS#12 密钥库所需的自签名 X.509 证书
 */
final class SelfSignedCertificateGenerator {

    private static final byte[] SHA256_WITH_RSA_OID = new byte[]{0x2A, (byte) 0x86, 0x48, (byte) 0x86, (byte) 0xF7, 0x0D, 0x01, 0x01, 0x0B};
    private static final byte[] CN_OID = new byte[]{0x55, 0x04, 0x03};

    private SelfSignedCertificateGenerator() {
    }

    /**
     * 使用私钥与公钥生成 CN=license 的自签名证书
     */
    static X509Certificate generate(PrivateKey privateKey, PublicKey publicKey, String commonName) throws Exception {
        byte[] issuer = name(commonName);
        byte[] algorithm = sequence(oid(SHA256_WITH_RSA_OID), new byte[]{0x05, 0x00});
        byte[] validity = sequence(utcTime(new Date(System.currentTimeMillis() - 24L * 3600L * 1000L)),
                utcTime(new Date(System.currentTimeMillis() + 3650L * 24L * 3600L * 1000L)));
        byte[] subjectPublicKeyInfo = publicKey.getEncoded();

        byte[] serialBytes = new byte[8];
        new java.security.SecureRandom().nextBytes(serialBytes);
        serialBytes[0] = (byte) (serialBytes[0] & 0x7F);
        if (serialBytes[0] == 0) {
            serialBytes[0] = 1;
        }
        byte[] version = tagged((byte) 0xA0, integer(new BigInteger(1, new byte[]{2})));
        byte[] tbs = sequence(version, integer(new BigInteger(1, serialBytes)), algorithm,
                issuer, validity, issuer, subjectPublicKeyInfo);

        Signature signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(privateKey);
        signer.update(tbs);
        byte[] signatureBytes = signer.sign();
        byte[] certificate = sequence(tbs, algorithm, bitString(signatureBytes));
        return parse(certificate);
    }

    private static X509Certificate parse(byte[] der) throws CertificateException {
        java.io.ByteArrayInputStream in = new java.io.ByteArrayInputStream(der);
        try {
            java.security.cert.CertificateFactory factory = java.security.cert.CertificateFactory.getInstance("X.509");
            return (X509Certificate) factory.generateCertificate(in);
        } catch (CertificateException e) {
            throw e;
        } catch (Exception e) {
            throw new CertificateException("自签名证书生成失败", e);
        }
    }

    private static byte[] name(String commonName) throws IOException {
        byte[] attribute = sequence(oid(CN_OID), utf8String(commonName));
        byte[] rdn = set(attribute);
        return sequence(rdn);
    }

    private static byte[] sequence(byte[]... parts) {
        return tagged((byte) 0x30, concat(parts));
    }

    private static byte[] set(byte[]... parts) {
        return tagged((byte) 0x31, concat(parts));
    }

    private static byte[] oid(byte[] encoded) {
        return tagged((byte) 0x06, encoded);
    }

    private static byte[] integer(BigInteger value) {
        return tagged((byte) 0x02, value.toByteArray());
    }

    private static byte[] bitString(byte[] value) {
        byte[] content = new byte[value.length + 1];
        content[0] = 0;
        System.arraycopy(value, 0, content, 1, value.length);
        return tagged((byte) 0x03, content);
    }

    private static byte[] utf8String(String value) throws IOException {
        return tagged((byte) 0x0C, value.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] utcTime(Date date) {
        SimpleDateFormat format = new SimpleDateFormat("yyMMddHHmmss'Z'", Locale.ROOT);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        return tagged((byte) 0x17, format.format(date).getBytes(StandardCharsets.US_ASCII));
    }

    private static byte[] tagged(byte tag, byte[] content) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(tag);
        int length = content.length;
        if (length < 128) {
            out.write(length);
        } else if (length < 256) {
            out.write(0x81);
            out.write(length);
        } else if (length < 65536) {
            out.write(0x82);
            out.write((length >> 8) & 0xFF);
            out.write(length & 0xFF);
        } else {
            out.write(0x83);
            out.write((length >> 16) & 0xFF);
            out.write((length >> 8) & 0xFF);
            out.write(length & 0xFF);
        }
        out.write(content, 0, content.length);
        return out.toByteArray();
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            out.write(part, 0, part.length);
        }
        return out.toByteArray();
    }
}
