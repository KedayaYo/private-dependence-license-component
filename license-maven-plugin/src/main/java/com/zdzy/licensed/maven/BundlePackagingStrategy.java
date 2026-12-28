package com.zdzy.licensed.maven;

import java.util.List;

/**
 * bundle 合包模式预留实现：一期明确拒绝，避免错误生成交付产物
 */
public final class BundlePackagingStrategy implements PackagingStrategy {

    @Override
    public List<PackageReport> execute(PackagingRequest request) throws Exception {
        throw new UnsupportedOperationException("bundle 模式为一期预留接口，当前版本尚未实现；请使用 mode=separate");
    }
}
