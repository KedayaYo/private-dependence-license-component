package com.zdzy.licensed.core;

import java.time.Instant;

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
}
