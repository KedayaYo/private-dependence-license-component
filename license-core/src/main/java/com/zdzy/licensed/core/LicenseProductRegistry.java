package com.zdzy.licensed.core;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.util.AbstractMap;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

/**
 * 扫描受保护 JAR 的产品描述文件，供 Spring Boot 启动统一校验
 *
 * @author 陶添浩
 * @since 2026/12/28 15:58:00
 */
public final class LicenseProductRegistry {

    public static final String PRODUCTS_RESOURCE = "META-INF/license/products.properties";
    public static final String PRODUCT_ID_KEY = "productId";
    public static final String PUBLIC_KEY_KEY = "publicKey";

    private LicenseProductRegistry() {
    }

    /**
     * 发现当前类加载器可见的全部受保护产品，返回产品 ID 与其验签公钥
     */
    public static Set<Map.Entry<String, String>> discover(ClassLoader classLoader) {
        Set<Map.Entry<String, String>> products = new LinkedHashSet<Map.Entry<String, String>>();
        try {
            Enumeration<URL> urls = classLoader.getResources(PRODUCTS_RESOURCE);
            while (urls.hasMoreElements()) {
                URL url = urls.nextElement();
                InputStream in = url.openStream();
                try {
                    Properties properties = new Properties();
                    properties.load(in);
                    String productId = properties.getProperty(PRODUCT_ID_KEY);
                    String publicKey = properties.getProperty(PUBLIC_KEY_KEY);
                    if (productId == null || productId.trim().length() == 0
                            || publicKey == null || publicKey.trim().length() == 0) {
                        throw new LicenseException(null, LicenseErrorCode.LICENSE_PRODUCT_DESCRIPTOR_INVALID);
                    }
                    products.add(new AbstractMap.SimpleImmutableEntry<String, String>(
                            productId.trim(), publicKey.trim()));
                } finally {
                    in.close();
                }
            }
        } catch (IOException e) {
            throw new LicenseException(null, LicenseErrorCode.LICENSE_PRODUCT_DESCRIPTOR_INVALID);
        }
        return Collections.unmodifiableSet(products);
    }
}
