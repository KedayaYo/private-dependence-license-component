package com.zdzy.licensed.core.spring;

import com.zdzy.licensed.core.LicenseErrorCode;
import com.zdzy.licensed.core.LicenseException;
import com.zdzy.licensed.core.LicenseManager;
import org.springframework.boot.diagnostics.AbstractFailureAnalyzer;
import org.springframework.boot.diagnostics.FailureAnalysis;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;

import java.io.File;

/**
 * 把授权校验导致的启动失败转成 Spring Boot 的失败说明，替代冗长的异常堆栈
 *
 * @author 陶添浩
 * @since 2026/12/28 12:01:42
 */
@Order(Ordered.HIGHEST_PRECEDENCE)
public class LicenseFailureAnalyzer extends AbstractFailureAnalyzer<LicenseException> {

    /**
     * 根据错误码生成失败原因与处理方法
     */
    @Override
    protected FailureAnalysis analyze(Throwable rootFailure, LicenseException cause) {
        String reason;
        String action;
        LicenseErrorCode code = cause.getErrorCode();
        switch (code) {
            case LICENSE_NOT_FOUND:
                reason = "未找到许可证文件";
                action = "请联系供应商提供 license.lic。";
                break;
            case LICENSE_UNREADABLE:
                reason = "许可证文件无法读取";
                action = "检查该路径是否为文件，以及运行账号是否有读取权限。";
                break;
            case LICENSE_MALFORMED:
                reason = "许可证文件格式错误";
                action = "换用完整的原始许可证文件，不要手工修改内容。";
                break;
            case LICENSE_SIGNATURE_INVALID:
                reason = "许可证签名无效";
                action = "许可证被改动，或与当前依赖版本不配套，请联系供应方重新签发。";
                break;
            case LICENSE_NOT_YET_VALID:
                reason = "许可证尚未生效";
                action = "检查系统时间，或联系供应方确认生效时间。";
                break;
            case LICENSE_EXPIRED:
                reason = "许可证已过期";
                action = "联系供应方续期并替换许可证。";
                break;
            case LICENSE_PRODUCT_NOT_AUTHORIZED:
                reason = "许可证未授权该产品";
                action = "联系供应方签发包含该产品的许可证。";
                break;
            case LICENSE_MAC_UNAVAILABLE:
                reason = "无法读取本机 MAC 地址";
                action = "检查网卡状态与运行环境的网络权限。";
                break;
            case LICENSE_MAC_MISMATCH:
                reason = "许可证与本机 MAC 地址不匹配";
                action = "把本机实际联网网卡的 MAC 地址提供给供应方，重新签发许可证。";
                break;
            default:
                reason = "授权依赖内的授权信息缺失或损坏";
                action = "重新安装正确的授权版依赖。";
                break;
        }
        String description = "授权校验失败：" + reason
                + "\n\n    产品: " + cause.getProductId()
                + "\n    错误码: " + code
                + "\n    许可证路径: " + new File(LicenseManager.resolvePath()).getAbsolutePath();
        return new FailureAnalysis(description, action, cause);
    }
}
