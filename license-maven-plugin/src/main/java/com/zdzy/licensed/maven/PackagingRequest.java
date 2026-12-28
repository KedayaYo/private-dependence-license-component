package com.zdzy.licensed.maven;

import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 封装请求参数集合
 *
 * @author 陶添浩
 * @since 2026/12/28 11:48:00
 */
public final class PackagingRequest {

    private final List<ProtectedInput> inputs;
    private final String publicKeyPem;
    private final Path outputDirectory;
    private final Path reportDirectory;
    private final String versionSuffix;
    private final String licenseCoreVersion;
    private final Map<String, String> managedVersions;
    private final ArtifactProvider artifactProvider;
    private final PackagingLog log;

    /**
     * 创建封装请求（无模板依赖管理版本补全）
     */
    public PackagingRequest(List<ProtectedInput> inputs, String publicKeyPem,
                            Path outputDirectory, Path reportDirectory, String versionSuffix,
                            String licenseCoreVersion, ArtifactProvider artifactProvider, PackagingLog log) {
        this(inputs, publicKeyPem, outputDirectory, reportDirectory, versionSuffix,
                licenseCoreVersion, Collections.<String, String>emptyMap(), artifactProvider, log);
    }

    /**
     * 创建封装请求，可携带模板依赖管理提供的版本补全表（键为 groupId:artifactId）
     */
    public PackagingRequest(List<ProtectedInput> inputs, String publicKeyPem,
                            Path outputDirectory, Path reportDirectory, String versionSuffix,
                            String licenseCoreVersion, Map<String, String> managedVersions,
                            ArtifactProvider artifactProvider, PackagingLog log) {
        this.inputs = inputs;
        this.publicKeyPem = publicKeyPem;
        this.outputDirectory = outputDirectory;
        this.reportDirectory = reportDirectory;
        this.versionSuffix = versionSuffix;
        this.licenseCoreVersion = licenseCoreVersion;
        this.managedVersions = managedVersions == null
                ? new LinkedHashMap<String, String>() : new LinkedHashMap<String, String>(managedVersions);
        this.artifactProvider = artifactProvider;
        this.log = log;
    }

    /**
     * 返回模板依赖管理版本补全表
     */
    public Map<String, String> getManagedVersions() {
        return managedVersions;
    }

    /**
     * 返回输入列表
     */
    public List<ProtectedInput> getInputs() {
        return inputs;
    }

    /**
     * 返回公钥 PEM 内容
     */
    public String getPublicKeyPem() {
        return publicKeyPem;
    }

    /**
     * 返回交付输出目录
     */
    public Path getOutputDirectory() {
        return outputDirectory;
    }

    /**
     * 返回内部报告目录
     */
    public Path getReportDirectory() {
        return reportDirectory;
    }

    /**
     * 返回版本后缀
     */
    public String getVersionSuffix() {
        return versionSuffix;
    }

    /**
     * 返回授权运行库版本
     */
    public String getLicenseCoreVersion() {
        return licenseCoreVersion;
    }

    /**
     * 返回构件解析提供者
     */
    public ArtifactProvider getArtifactProvider() {
        return artifactProvider;
    }

    /**
     * 返回日志
     */
    public PackagingLog getLog() {
        return log;
    }
}
