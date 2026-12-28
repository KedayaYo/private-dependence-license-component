package com.zdzy.licensed.maven;

import java.nio.file.Path;

/**
 * 构件解析提供者，由 Maven 插件用仓库解析实现，测试可提供本地文件实现
 */
public interface ArtifactProvider {

    /**
     * 解析输入业务 JAR
     */
    Path resolveJar(ProtectedInput input) throws Exception;

    /**
     * 解析指定坐标的 POM 文件
     */
    Path resolvePom(String groupId, String artifactId, String version) throws Exception;

    /**
     * 解析共享授权运行库 JAR
     */
    Path resolveLicenseCoreJar(String version) throws Exception;

    /**
     * 解析共享授权运行库 POM
     */
    Path resolveLicenseCorePom(String version) throws Exception;
}
