package com.zdzy.licensed.core;

/**
 * 授权依赖的统一检查入口，由打包插件注入到每个类的静态初始化块，启动校验也复用本入口
 *
 * @author 陶添浩
 * @since 2026/12/28 15:58:00
 */
public final class LicenseGuard {

    private LicenseGuard() {
    }

    /**
     * 使用封装时写入调用处的公钥校验指定产品当前是否获得有效授权，无效时抛出 LicenseException
     */
    public static void check(String productId, String publicKey) {
        LicenseManager.getInstance().check(productId, publicKey);
    }
}
