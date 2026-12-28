package com.zdzy.licensed.core;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.PublicKey;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;

/**
 * 授权状态管理：读取许可证并验签，产品通过后在本进程内不再重复校验，并提醒即将到期，类加载器内共享实例
 *
 * @author 陶添浩
 * @since 2026/12/28 17:32:31
 */
public final class LicenseManager {

    public static final String PATH_PROPERTY = "license.path";
    public static final String PATH_ENV = "LICENSE_PATH";
    public static final String DEFAULT_PATH = "license.lic";

    private static final Logger LOG = Logger.getLogger(LicenseManager.class.getName());
    /** 到期前开始提醒的时长，固定值：供应方与客户续期约需一个月，且不希望客户自行关闭 */
    private static final long REMIND_BEFORE_MILLIS = TimeUnit.DAYS.toMillis(30);

    private static final LicenseManager INSTANCE = new LicenseManager(Clock.systemUTC(), new LocalMacAddresses());

    private final Clock clock;
    private final MacAddressProvider macAddressProvider;
    private final Set<String> verifiedProducts =
            Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());
    private final AtomicBoolean reminderStarted = new AtomicBoolean();
    /** 首次校验通过的许可证到期时间，0 表示尚未通过校验 */
    private volatile long expiresAtMillis;

    /**
     * 创建授权管理器（供默认实例与测试使用）
     */
    LicenseManager(Clock clock, MacAddressProvider macAddressProvider) {
        this.clock = clock;
        this.macAddressProvider = macAddressProvider;
    }

    /**
     * 返回类加载器内共享的授权管理器
     */
    public static LicenseManager getInstance() {
        return INSTANCE;
    }

    /**
     * 用指定公钥校验产品是否已授权；通过后本进程内直接放行并启动到期提醒，失败时抛出携带错误码的授权异常且不缓存结果。
     * 本方法会在业务类的静态初始化块中执行，不能加锁，否则可能与类初始化锁互相等待。
     */
    public void check(String productId, String publicKey) {
        if (productId == null || productId.trim().length() == 0) {
            LOG.warning("【授权校验流程】产品 ID 为空");
            throw new LicenseException(productId, LicenseErrorCode.LICENSE_PRODUCT_NOT_AUTHORIZED);
        }
        // 缓存须区分公钥，否则用另一公钥通过的同名产品会让原产品跳过校验
        String verified = productId + '\n' + publicKey;
        if (verifiedProducts.contains(verified)) {
            return;
        }
        String path = resolvePath();
        long nowMillis = clock.millis();
        LicenseInfo info;
        try {
            info = loadAndVerify(path, publicKey);
        } catch (LicenseException e) {
            String failure = "【授权校验流程】许可证加载失败, product=" + productId
                    + ", code=" + e.getErrorCode() + ", path=" + new File(path).getAbsolutePath();
            LOG.warning(failure);
            // 类初始化可能早于应用日志系统就绪，此时日志会被丢弃，须同时写到标准错误
            System.err.println(failure);
            throw new LicenseException(productId, e.getErrorCode());
        }
        LicenseErrorCode error = LicenseEvaluator.checkTimeAndProduct(info, productId, Instant.ofEpochMilli(nowMillis));
        if (error != null) {
            LOG.warning("【授权校验流程】授权校验失败, product=" + productId + ", code=" + error);
            throw new LicenseException(productId, error);
        }
        // 先记录再输出日志：日志组件本身可能是受保护依赖，记录在后会导致重复进入校验
        verifiedProducts.add(verified);
        LOG.warning("【授权校验流程】授权校验通过, product=" + productId
                + ", licenseId=" + info.getLicenseId()
                + ", expiresAt=" + Instant.ofEpochMilli(info.getExpiresAtMillis())
                + ", products=" + info.getProducts());
        // 本方法不能加锁，用原子标记保证提醒只启动一次
        if (reminderStarted.compareAndSet(false, true)) {
            expiresAtMillis = info.getExpiresAtMillis();
            remindExpiry();
            startReminderSchedule();
        }
    }

    /**
     * 许可证距到期不足 30 天或已到期时记录警告，不影响授权结果
     */
    public void remindExpiry() {
        String warning = expiryWarning();
        if (warning != null) {
            LOG.warning(warning);
        }
    }

    /**
     * 返回当前应提示的到期警告，无需提醒时返回 null
     */
    String expiryWarning() {
        long expiresAt = expiresAtMillis;
        long remaining = expiresAt - clock.millis();
        if (expiresAt == 0 || remaining > REMIND_BEFORE_MILLIS) {
            return null;
        }
        String time = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
                .format(Instant.ofEpochMilli(expiresAt).atZone(ZoneId.systemDefault()));
        if (remaining <= 0) {
            return "【授权到期提醒】许可证已过期, 到期时间=" + time
                    + "，请尽快续期并替换许可证";
        }
        long day = TimeUnit.DAYS.toMillis(1);
        return "【授权到期提醒】许可证即将到期, 剩余天数=" + (remaining + day - 1) / day + ", 到期时间=" + time
                + "，请联系供应方续期，替换许可证后重启生效";
    }

    /**
     * 用守护线程在到期时刻提示一次，并每天检查一次，不阻止应用退出
     */
    private void startReminderSchedule() {
        ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(new ThreadFactory() {
            /**
             * 创建到期提醒守护线程
             */
            @Override
            public Thread newThread(Runnable task) {
                Thread thread = new Thread(task, "license-expiry-reminder");
                thread.setDaemon(true);
                return thread;
            }
        });
        Runnable remind = new Runnable() {
            /**
             * 执行一次到期检查
             */
            @Override
            public void run() {
                remindExpiry();
            }
        };
        executor.scheduleAtFixedRate(remind, 1, 1, TimeUnit.DAYS);
        // 延后 1 秒触发，避免定时器略早于系统时钟时仍判定为未到期
        executor.schedule(remind, expiresAtMillis - clock.millis() + 1000, TimeUnit.MILLISECONDS);
    }

    /**
     * 读取许可证文件并完成格式、签名与 MAC 校验
     */
    private LicenseInfo loadAndVerify(String path, String publicKey) {
        File file = new File(path);
        if (!file.exists()) {
            throw new LicenseException(null, LicenseErrorCode.LICENSE_NOT_FOUND);
        }
        if (!file.isFile() || !file.canRead()) {
            throw new LicenseException(null, LicenseErrorCode.LICENSE_UNREADABLE);
        }
        byte[] bytes;
        InputStream in = null;
        try {
            in = new FileInputStream(file);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            bytes = out.toByteArray();
        } catch (IOException e) {
            throw new LicenseException(null, LicenseErrorCode.LICENSE_UNREADABLE);
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (IOException ignored) {
                    // 关闭失败不影响校验结论
                }
            }
        }
        LicenseFormat.SignedContent signed;
        try {
            signed = LicenseFormat.decodeLicenseFile(bytes);
        } catch (IllegalArgumentException e) {
            throw new LicenseException(null, LicenseErrorCode.LICENSE_MALFORMED);
        }
        if (publicKey == null || publicKey.trim().length() == 0) {
            throw new LicenseException(null, LicenseErrorCode.LICENSE_PUBLIC_KEY_MISSING);
        }
        PublicKey key;
        try {
            key = LicenseCrypto.parseRsaPublicKey(publicKey);
        } catch (IllegalArgumentException e) {
            throw new LicenseException(null, LicenseErrorCode.LICENSE_PUBLIC_KEY_INVALID);
        }
        byte[] payload = signed.getPayload();
        byte[] signature = signed.getSignature();
        if (!LicenseCrypto.verify(key, payload, signature)) {
            throw new LicenseException(null, LicenseErrorCode.LICENSE_SIGNATURE_INVALID);
        }
        LicenseInfo info;
        try {
            info = LicenseFormat.decodePayload(payload);
        } catch (IllegalArgumentException e) {
            throw new LicenseException(null, LicenseErrorCode.LICENSE_MALFORMED);
        }
        Set<String> localMacs = macAddressProvider.currentMacAddresses();
        LicenseErrorCode macError = LicenseEvaluator.checkMac(info, localMacs);
        if (macError != null) {
            throw new LicenseException(null, macError);
        }
        return info;
    }

    /**
     * 返回许可证查找路径：依次取系统属性、环境变量，均未配置时使用启动目录下的 license.lic
     */
    public static String resolvePath() {
        String property = System.getProperty(PATH_PROPERTY);
        if (property != null && property.trim().length() > 0) {
            return property.trim();
        }
        String env = System.getenv(PATH_ENV);
        if (env != null && env.trim().length() > 0) {
            return env.trim();
        }
        return DEFAULT_PATH;
    }
}
