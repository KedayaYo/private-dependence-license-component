package com.zdzy.licensed.core;

import java.time.Instant;
import java.util.Set;

/**
 * 对已验签的许可证信息执行授权规则判断
 */
public final class LicenseEvaluator {

    private LicenseEvaluator() {
    }

    /**
     * 检查生效时间、到期时间与产品授权，返回失败错误码；通过返回 null
     */
    public static LicenseErrorCode checkTimeAndProduct(LicenseInfo info, String productId, Instant now) {
        long nowMillis = now.toEpochMilli();
        if (nowMillis < info.getNotBeforeMillis()) {
            return LicenseErrorCode.LICENSE_NOT_YET_VALID;
        }
        if (nowMillis >= info.getExpiresAtMillis()) {
            return LicenseErrorCode.LICENSE_EXPIRED;
        }
        if (!info.hasProduct(productId)) {
            return LicenseErrorCode.LICENSE_PRODUCT_NOT_AUTHORIZED;
        }
        return null;
    }

    /**
     * 检查许可证允许的 MAC 列表与本机网卡是否匹配，返回失败错误码；通过返回 null
     */
    public static LicenseErrorCode checkMac(LicenseInfo info, Set<String> localMacs) {
        if (localMacs == null || localMacs.isEmpty()) {
            return LicenseErrorCode.LICENSE_MAC_UNAVAILABLE;
        }
        if (info.getMacAddresses().isEmpty()) {
            return LicenseErrorCode.LICENSE_MAC_MISMATCH;
        }
        for (String allowed : info.getMacAddresses()) {
            String normalizedAllowed = LicenseCrypto.normalizeMac(allowed);
            if (normalizedAllowed == null) {
                continue;
            }
            for (String local : localMacs) {
                String normalizedLocal = LicenseCrypto.normalizeMac(local);
                if (normalizedLocal != null && normalizedAllowed.equals(normalizedLocal)) {
                    return null;
                }
            }
        }
        return LicenseErrorCode.LICENSE_MAC_MISMATCH;
    }
}
