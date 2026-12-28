package com.zdzy.licensed.maven;

import java.util.List;

/**
 * 封装策略接口：separate 为一期实现，bundle 预留
 */
public interface PackagingStrategy {

    /**
     * 执行封装并返回报告列表
     */
    List<PackageReport> execute(PackagingRequest request) throws Exception;
}
