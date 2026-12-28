package com.zdzy.licensed.generator;

import com.zdzy.licensed.core.LicenseCrypto;
import com.zdzy.licensed.core.LicenseEvaluator;
import com.zdzy.licensed.core.LicenseFormat;
import com.zdzy.licensed.core.LicenseInfo;
import com.zdzy.licensed.core.LocalMacAddresses;

import java.io.FileInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermission;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.Base64;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.logging.Logger;

/**
 * 许可证签发工具命令行实现：密钥生成、签发、核验与查看
 *
 * @author 陶添浩
 * @since 2026/12/28 09:28:40
 */
public final class LicenseCli {

    private static final Logger LOG = Logger.getLogger(LicenseCli.class.getName());
    private static final String DEFAULT_ALIAS = "signing";
    private static final int DEFAULT_KEY_SIZE = 3072;
    private static final DateTimeFormatter LOCAL_TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss");

    private final Clock clock;
    private final PrintStream out;
    private final PrintStream err;
    private final PasswordReader passwordReader;

    /**
     * 创建命令行实例
     */
    public LicenseCli(Clock clock, PrintStream out, PrintStream err, PasswordReader passwordReader) {
        this.clock = clock;
        this.out = out;
        this.err = err;
        this.passwordReader = passwordReader;
    }

    /**
     * 执行命令并返回退出码
     */
    public int run(String[] args) {
        if (args == null || args.length == 0 || isHelp(args[0])) {
            printUsage(out);
            return args == null || args.length == 0 ? 1 : 0;
        }
        String command = args[0];
        LOG.warning("【许可证签发流程】开始执行命令, command=" + command);
        try {
            Map<String, String> options = parseOptions(args, 1);
            if (options.containsKey("help")) {
                printUsage(out);
                return 0;
            }
            if ("keygen".equals(command)) {
                return keygen(options);
            }
            if ("issue".equals(command)) {
                return issue(options);
            }
            if ("verify".equals(command)) {
                return verify(options);
            }
            if ("inspect".equals(command)) {
                return inspect(options);
            }
            LOG.warning("【许可证签发流程】不支持的命令, command=" + command);
            err.println("错误: 不支持的命令 " + command);
            printUsage(err);
            return 1;
        } catch (CliException e) {
            LOG.warning("【许可证签发流程】执行失败, command=" + command + ", error=" + e.getMessage());
            err.println("错误: " + e.getMessage());
            return 1;
        } catch (Exception e) {
            LOG.warning("【许可证签发流程】执行异常, command=" + command + ", error=" + safeMessage(e));
            err.println("错误: " + safeMessage(e));
            return 1;
        }
    }

    private boolean isHelp(String value) {
        return "--help".equals(value) || "-h".equals(value) || "help".equals(value);
    }

    /**
     * 生成 RSA 密钥对并写入 PKCS#12 密钥库与 PEM 公钥；--quiet 时成功不输出
     */
    private int keygen(Map<String, String> options) throws Exception {
        String keystorePath = require(options, "keystore");
        String publicKeyPath = require(options, "public-key");
        String alias = options.getOrDefault("alias", DEFAULT_ALIAS);
        int keySize = parseKeySize(options.get("key-size"));
        boolean force = options.containsKey("force");
        LOG.warning("【密钥生成流程】开始生成密钥, alias=" + alias + ", keySize=" + keySize);
        Path keystore = Paths.get(keystorePath);
        Path publicKeyFile = Paths.get(publicKeyPath);
        if (Files.exists(keystore) && !force) {
            throw new CliException("密钥库已存在，拒绝覆盖: " + keystorePath + "（如确认覆盖请加 --force）");
        }
        char[] password = resolvePassword(options);
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(keySize, new SecureRandom());
        KeyPair pair = generator.generateKeyPair();
        java.security.cert.X509Certificate certificate = SelfSignedCertificateGenerator.generate(
                pair.getPrivate(), pair.getPublic(), "license");
        KeyStore keyStore = KeyStore.getInstance("PKCS12");
        keyStore.load(null, null);
        keyStore.setKeyEntry(alias, pair.getPrivate(), password, new java.security.cert.Certificate[]{certificate});
        createParent(keystore);
        Path tempKeyStore = tempSibling(keystore);
        java.io.OutputStream keyOut = Files.newOutputStream(tempKeyStore);
        try {
            keyStore.store(keyOut, password);
        } finally {
            keyOut.close();
        }
        moveReplacing(tempKeyStore, keystore);
        restrictPermissions(keystore);

        createParent(publicKeyFile);
        Files.write(publicKeyFile, encodePublicKeyPem(pair.getPublic()).getBytes(StandardCharsets.UTF_8));

        String fingerprint = sha256Hex(pair.getPublic().getEncoded());
        LOG.warning("【密钥生成流程】密钥生成完成, alias=" + alias + ", fingerprint=" + fingerprint);
        if (options.containsKey("quiet")) {
            return 0;
        }
        out.println("keygen=OK");
        out.println("keystore=" + keystore.toAbsolutePath().normalize());
        out.println("alias=" + alias);
        out.println("publicKey=" + publicKeyFile.toAbsolutePath().normalize());
        out.println("fingerprintSha256=" + fingerprint);
        out.println("提示: 私钥仅保存在密钥库中，请妥善保管，不要提交到代码仓库或交付给客户");
        return 0;
    }

    /**
     * 按申请文件签发离线许可证；--quiet 时成功不输出
     */
    private int issue(Map<String, String> options) throws Exception {
        String requestPath = require(options, "request");
        String keystorePath = require(options, "keystore");
        String outPath = require(options, "out");
        String alias = options.getOrDefault("alias", DEFAULT_ALIAS);
        boolean force = options.containsKey("force");
        Path output = Paths.get(outPath);
        if (Files.exists(output) && !force) {
            throw new CliException("许可证文件已存在，拒绝覆盖: " + outPath + "（如确认覆盖请加 --force）");
        }
        Properties request = new Properties();
        InputStream in = new FileInputStream(requestPath);
        try {
            request.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        } finally {
            in.close();
        }
        LicenseInfo info = buildLicenseInfo(request);
        LOG.warning("【许可证签发流程】开始签发, licenseId=" + info.getLicenseId()
                + ", customer=" + info.getCustomer() + ", products=" + info.getProducts()
                + ", expiresAt=" + Instant.ofEpochMilli(info.getExpiresAtMillis()));
        Path keystore = Paths.get(keystorePath);
        if (!Files.isRegularFile(keystore)) {
            throw new CliException("密钥库不存在: " + keystorePath);
        }
        char[] password = resolvePassword(options);
        KeyStore keyStore = KeyStore.getInstance("PKCS12");
        InputStream keyIn = Files.newInputStream(keystore);
        try {
            keyStore.load(keyIn, password);
        } finally {
            keyIn.close();
        }
        if (!keyStore.containsAlias(alias)) {
            throw new CliException("密钥库中不存在别名: " + alias);
        }
        java.security.Key key = keyStore.getKey(alias, password);
        if (!(key instanceof PrivateKey)) {
            throw new CliException("密钥库条目不是 RSA 私钥: " + alias);
        }
        byte[] payload = LicenseFormat.encodePayload(info);
        Signature signer = Signature.getInstance(LicenseCrypto.SIGNATURE_ALGORITHM);
        signer.initSign((PrivateKey) key);
        signer.update(payload);
        byte[] signature = signer.sign();
        String content = LicenseFormat.encodeLicenseFile(payload, signature);
        createParent(output);
        Path temp = tempSibling(output);
        Files.write(temp, content.getBytes(StandardCharsets.UTF_8));
        moveReplacing(temp, output);
        LOG.warning("【许可证签发流程】签发完成, licenseId=" + info.getLicenseId()
                + ", file=" + output.toAbsolutePath().normalize());

        if (options.containsKey("quiet")) {
            return 0;
        }
        out.println("issue=OK");
        out.println("file=" + output.toAbsolutePath().normalize());
        printInfo(info);
        return 0;
    }

    private LicenseInfo buildLicenseInfo(Properties request) {
        String customer = trimToNull(request.getProperty("customer"));
        if (customer == null) {
            throw new CliException("授权申请缺少 customer");
        }
        if (customer.length() > 200) {
            throw new CliException("customer 长度超出限制");
        }
        Set<String> products = parseProducts(request.getProperty("products"));
        List<String> macs = parseMacAddresses(request.getProperty("macAddresses"));
        long notBefore = parseInstant(request.getProperty("notBefore"), "notBefore");
        long expiresAt = parseInstant(request.getProperty("expiresAt"), "expiresAt");
        if (expiresAt <= notBefore) {
            throw new CliException("expiresAt 必须晚于 notBefore");
        }
        String licenseId = trimToNull(request.getProperty("licenseId"));
        if (licenseId == null) {
            licenseId = generateLicenseId();
        }
        if (licenseId.length() > 100) {
            throw new CliException("licenseId 长度超出限制");
        }
        long issuedAt = clock.millis();
        return new LicenseInfo(LicenseFormat.FORMAT_VERSION, licenseId, customer, issuedAt,
                notBefore, expiresAt, new ArrayList<String>(products), macs);
    }

    private Set<String> parseProducts(String value) {
        if (value == null || value.trim().length() == 0) {
            throw new CliException("授权申请缺少 products");
        }
        Set<String> productSet = new TreeSet<String>();
        for (String item : value.split(",")) {
            String product = item.trim();
            if (product.length() == 0) {
                continue;
            }
            if (!product.matches("[A-Za-z0-9._-]+")) {
                throw new CliException("产品 ID 含非法字符: " + product);
            }
            productSet.add(product);
        }
        if (productSet.isEmpty()) {
            throw new CliException("products 至少需要一个产品 ID");
        }
        return productSet;
    }

    private List<String> parseMacAddresses(String value) {
        if (value == null || value.trim().length() == 0) {
            throw new CliException("授权申请缺少 macAddresses，且至少需要填写一个 MAC 地址");
        }
        Set<String> macSet = new TreeSet<String>();
        for (String item : value.split(",")) {
            String raw = item.trim();
            if (raw.length() == 0) {
                continue;
            }
            String normalized = LicenseCrypto.normalizeMac(raw);
            if (normalized == null) {
                throw new CliException("MAC 地址格式无效: " + raw);
            }
            macSet.add(normalized);
        }
        if (macSet.isEmpty()) {
            throw new CliException("macAddresses 至少需要填写一个有效 MAC 地址");
        }
        return new ArrayList<String>(macSet);
    }

    /**
     * 解析时间字段，支持带时区的 ISO-8601 格式及按本机时区解释的 yyyy-MM-dd HH:mm:ss 格式
     */
    private long parseInstant(String value, String field) {
        String raw = trimToNull(value);
        if (raw == null) {
            throw new CliException("授权申请缺少 " + field);
        }
        try {
            return OffsetDateTime.parse(raw).toInstant().toEpochMilli();
        } catch (DateTimeParseException ignored) {
            // 继续尝试 Instant 格式
        }
        try {
            return Instant.parse(raw).toEpochMilli();
        } catch (DateTimeParseException ignored) {
            // 继续尝试本地时间格式
        }
        try {
            LocalDateTime local = LocalDateTime.parse(raw,
                    DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss").withResolverStyle(ResolverStyle.STRICT));
            return local.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
        } catch (DateTimeParseException e) {
            throw new CliException(field + " 需要 yyyy-MM-dd HH:mm:ss 或 ISO-8601 带时区时间，例如 2027-01-01 00:00:00");
        }
    }

    private String generateLicenseId() {
        String stamp = java.time.format.DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
                .withZone(java.time.ZoneOffset.UTC).format(clock.instant());
        byte[] random = new byte[3];
        new SecureRandom().nextBytes(random);
        StringBuilder hex = new StringBuilder();
        for (byte b : random) {
            hex.append(String.format("%02x", b & 0xFF));
        }
        return "LIC-" + stamp + "-" + hex;
    }

    /**
     * 验签并核验许可证清单与有效期状态
     */
    private int verify(Map<String, String> options) throws Exception {
        Path file = Paths.get(require(options, "file"));
        Path publicKeyFile = Paths.get(require(options, "public-key"));
        LicenseFormat.SignedContent signed = readSigned(file);
        PublicKey publicKey;
        try {
            publicKey = LicenseCrypto.parseRsaPublicKey(readText(publicKeyFile));
        } catch (IllegalArgumentException e) {
            throw new CliException("公钥无效: " + e.getMessage());
        }
        boolean valid = LicenseCrypto.verify(publicKey, signed.getPayload(), signed.getSignature());
        out.println("signature=" + (valid ? "VALID" : "INVALID"));
        if (!valid) {
            LOG.warning("【许可证校验流程】签名校验失败, file=" + file.toAbsolutePath().normalize());
            err.println("错误: 许可证签名校验失败");
            return 1;
        }
        LicenseInfo info = decodePayload(signed);
        printInfo(info);
        Instant now = clock.instant();
        String status;
        if (now.toEpochMilli() < info.getNotBeforeMillis()) {
            status = "NOT_YET_VALID";
        } else if (now.toEpochMilli() >= info.getExpiresAtMillis()) {
            status = "EXPIRED";
        } else {
            status = "VALID";
        }
        out.println("timeStatus=" + status);
        LOG.warning("【许可证校验流程】校验完成, licenseId=" + info.getLicenseId() + ", timeStatus=" + status);
        if (options.containsKey("check-local-mac")) {
            Set<String> localMacs = new LocalMacAddresses().currentMacAddresses();
            com.zdzy.licensed.core.LicenseErrorCode macError = LicenseEvaluator.checkMac(info, localMacs);
            out.println("localMac=" + (macError == null ? "MATCH" : macError.name()));
            if (macError != null) {
                LOG.warning("【许可证校验流程】本机 MAC 校验失败, licenseId=" + info.getLicenseId()
                        + ", code=" + macError);
                return 2;
            }
        }
        return 0;
    }

    /**
     * 查看许可证内容，提供公钥时同时验签
     */
    private int inspect(Map<String, String> options) throws Exception {
        Path file = Paths.get(require(options, "file"));
        LicenseFormat.SignedContent signed = readSigned(file);
        if (options.containsKey("public-key")) {
            PublicKey publicKey;
            try {
                publicKey = LicenseCrypto.parseRsaPublicKey(readText(Paths.get(options.get("public-key"))));
            } catch (IllegalArgumentException e) {
                throw new CliException("公钥无效: " + e.getMessage());
            }
            boolean valid = LicenseCrypto.verify(publicKey, signed.getPayload(), signed.getSignature());
            out.println("signature=" + (valid ? "VALID" : "INVALID"));
            if (!valid) {
                LOG.warning("【许可证查看流程】签名校验失败, file=" + file.toAbsolutePath().normalize());
                return 1;
            }
        } else {
            out.println("signature=UNVERIFIED");
        }
        LicenseInfo info = decodePayload(signed);
        printInfo(info);
        LOG.warning("【许可证查看流程】查看完成, licenseId=" + info.getLicenseId());
        return 0;
    }

    private LicenseFormat.SignedContent readSigned(Path file) {
        if (!Files.isRegularFile(file)) {
            throw new CliException("许可证文件不存在: " + file);
        }
        try {
            byte[] bytes = Files.readAllBytes(file);
            return LicenseFormat.decodeLicenseFile(bytes);
        } catch (IllegalArgumentException e) {
            throw new CliException("许可证格式无效: " + e.getMessage());
        } catch (java.io.IOException e) {
            throw new CliException("许可证不可读: " + file);
        }
    }

    private LicenseInfo decodePayload(LicenseFormat.SignedContent signed) {
        try {
            return LicenseFormat.decodePayload(signed.getPayload());
        } catch (IllegalArgumentException e) {
            throw new CliException("许可证载荷无效: " + e.getMessage());
        }
    }

    /**
     * 将时间戳格式化为本机时区的可读时间
     */
    private static String localTime(long millis) {
        return LOCAL_TIME.format(LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), ZoneId.systemDefault()));
    }

    /**
     * 输出许可证内容，时间按本机时区显示
     */
    private void printInfo(LicenseInfo info) {
        out.println("licenseId=" + info.getLicenseId());
        out.println("customer=" + info.getCustomer());
        out.println("issuedAt=" + localTime(info.getIssuedAtMillis()));
        out.println("notBefore=" + localTime(info.getNotBeforeMillis()));
        out.println("expiresAt=" + localTime(info.getExpiresAtMillis()));
        out.println("products=" + String.join(",", info.getProducts()));
        out.println("macAddresses=" + String.join(",", info.getMacAddresses()));
    }

    private char[] resolvePassword(Map<String, String> options) {
        String value = options.get("storepass");
        if (value == null) {
            value = passwordReader.readPassword("PKCS#12 口令: ");
        }
        if (value == null || value.length() == 0) {
            throw new CliException("未提供 PKCS#12 口令");
        }
        return value.toCharArray();
    }

    private int parseKeySize(String value) {
        if (value == null) {
            return DEFAULT_KEY_SIZE;
        }
        try {
            int size = Integer.parseInt(value.trim());
            if (size < 2048 || size > 8192 || size % 256 != 0) {
                throw new CliException("key-size 必须在 2048 到 8192 之间且为 256 的倍数");
            }
            return size;
        } catch (NumberFormatException e) {
            throw new CliException("key-size 不是有效整数");
        }
    }

    private String require(Map<String, String> options, String name) {
        String value = trimToNull(options.get(name));
        if (value == null) {
            throw new CliException("缺少必填参数 --" + name);
        }
        return value;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() == 0 ? null : trimmed;
    }

    /**
     * 解析命令行参数，开关参数不带取值
     */
    private Map<String, String> parseOptions(String[] args, int start) {
        Map<String, String> options = new HashMap<String, String>();
        int i = start;
        while (i < args.length) {
            String arg = args[i];
            if ("--help".equals(arg) || "-h".equals(arg)) {
                options.put("help", "true");
                i++;
                continue;
            }
            if (!arg.startsWith("--") || arg.length() <= 2) {
                throw new CliException("无法识别的参数: " + arg);
            }
            String name = arg.substring(2);
            if ("force".equals(name) || "check-local-mac".equals(name) || "quiet".equals(name)) {
                options.put(name, "true");
                i++;
                continue;
            }
            if (i + 1 >= args.length) {
                throw new CliException("参数缺少取值: " + arg);
            }
            options.put(name, args[i + 1]);
            i += 2;
        }
        return options;
    }

    private static String encodePublicKeyPem(PublicKey publicKey) {
        String base64 = Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(publicKey.getEncoded());
        return "-----BEGIN PUBLIC KEY-----\n" + base64 + "\n-----END PUBLIC KEY-----\n";
    }

    private static String readText(Path path) {
        try {
            return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            throw new CliException("文件不可读: " + path);
        }
    }

    private static void createParent(Path file) throws java.io.IOException {
        Path parent = file.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
    }

    private static Path tempSibling(Path target) throws java.io.IOException {
        Path parent = target.toAbsolutePath().getParent();
        String prefix = target.getFileName().toString();
        if (prefix.length() < 3) {
            prefix = "tmp" + prefix;
        }
        return Files.createTempFile(parent, prefix, ".tmp");
    }

    private static void moveReplacing(Path source, Path target) throws java.io.IOException {
        try {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (java.nio.file.AtomicMoveNotSupportedException e) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void restrictPermissions(Path file) {
        try {
            Set<PosixFilePermission> permissions = EnumSet.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE);
            Files.setPosixFilePermissions(file, permissions);
        } catch (Exception ignored) {
            // 非 POSIX 文件系统不处理
        }
    }

    private static String sha256Hex(byte[] data) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(data);
        StringBuilder builder = new StringBuilder();
        for (byte b : digest) {
            builder.append(String.format("%02x", b & 0xFF));
        }
        return builder.toString();
    }

    private static String safeMessage(Exception e) {
        String message = e.getMessage();
        if (message == null || message.length() == 0) {
            return e.getClass().getSimpleName();
        }
        return message;
    }

    /**
     * 输出命令用法
     */
    private static void printUsage(PrintStream stream) {
        stream.println("license 许可证签发工具");
        stream.println();
        stream.println("用法:");
        stream.println("  java -jar license-generator.jar keygen --keystore signing.p12 --public-key license.pub [--alias signing] [--key-size 3072] [--force]");
        stream.println("  java -jar license-generator.jar issue --request request.properties --keystore signing.p12 --out license.lic [--alias signing] [--force]");
        stream.println("  java -jar license-generator.jar verify --public-key license.pub --file license.lic [--check-local-mac]");
        stream.println("  java -jar license-generator.jar inspect --file license.lic [--public-key license.pub]");
        stream.println();
        stream.println("口令通过交互输入，或在可信脚本中使用 --storepass 传入。");
    }

    /**
     * 命令行错误
     */
    static final class CliException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        CliException(String message) {
            super(message);
        }
    }
}
