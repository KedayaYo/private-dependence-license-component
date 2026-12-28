package com.zdzy.licensed.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 已通过签名校验的许可证载荷信息
 */
public final class LicenseInfo {

    private final int formatVersion;
    private final String licenseId;
    private final String customer;
    private final long issuedAtMillis;
    private final long notBeforeMillis;
    private final long expiresAtMillis;
    private final List<String> products;
    private final List<String> macAddresses;

    /**
     * 创建授权信息对象
     */
    public LicenseInfo(int formatVersion, String licenseId, String customer, long issuedAtMillis,
                       long notBeforeMillis, long expiresAtMillis, List<String> products,
                       List<String> macAddresses) {
        this.formatVersion = formatVersion;
        this.licenseId = licenseId;
        this.customer = customer;
        this.issuedAtMillis = issuedAtMillis;
        this.notBeforeMillis = notBeforeMillis;
        this.expiresAtMillis = expiresAtMillis;
        this.products = Collections.unmodifiableList(new ArrayList<String>(products));
        this.macAddresses = Collections.unmodifiableList(new ArrayList<String>(macAddresses));
    }

    /**
     * 返回格式版本
     */
    public int getFormatVersion() {
        return formatVersion;
    }

    /**
     * 返回授权编号
     */
    public String getLicenseId() {
        return licenseId;
    }

    /**
     * 返回客户标识
     */
    public String getCustomer() {
        return customer;
    }

    /**
     * 返回签发时间（毫秒时间戳）
     */
    public long getIssuedAtMillis() {
        return issuedAtMillis;
    }

    /**
     * 返回生效时间（毫秒时间戳，包含）
     */
    public long getNotBeforeMillis() {
        return notBeforeMillis;
    }

    /**
     * 返回到期时间（毫秒时间戳，到达即失效）
     */
    public long getExpiresAtMillis() {
        return expiresAtMillis;
    }

    /**
     * 返回已授权产品 ID 列表
     */
    public List<String> getProducts() {
        return products;
    }

    /**
     * 返回允许的 MAC 地址列表
     */
    public List<String> getMacAddresses() {
        return macAddresses;
    }

    /**
     * 判断产品是否在授权列表中
     */
    public boolean hasProduct(String productId) {
        return productId != null && products.contains(productId);
    }
}
