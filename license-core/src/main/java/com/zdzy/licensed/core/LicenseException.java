package com.zdzy.licensed.core;

/**
 * 授权校验失败异常，消息中只包含产品 ID 与错误码，避免泄露许可证内容或路径
 */
public class LicenseException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final String productId;
    private final LicenseErrorCode errorCode;

    /**
     * 创建授权异常
     */
    public LicenseException(String productId, LicenseErrorCode errorCode) {
        super("授权校验失败: product=" + (productId == null ? "" : productId) + ", code=" + errorCode);
        this.productId = productId;
        this.errorCode = errorCode;
    }

    /**
     * 返回校验失败的产品 ID
     */
    public String getProductId() {
        return productId;
    }

    /**
     * 返回校验失败错误码
     */
    public LicenseErrorCode getErrorCode() {
        return errorCode;
    }
}
