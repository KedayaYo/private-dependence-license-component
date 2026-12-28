package com.zdzy.licensed.maven;

import com.zdzy.licensed.core.LicenseCrypto;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugins.annotations.Component;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.project.MavenProject;
import org.eclipse.aether.RepositorySystem;
import org.eclipse.aether.RepositorySystemSession;
import org.eclipse.aether.artifact.Artifact;
import org.eclipse.aether.artifact.DefaultArtifact;
import org.eclipse.aether.repository.RemoteRepository;
import org.eclipse.aether.resolution.ArtifactRequest;
import org.eclipse.aether.resolution.ArtifactResolutionException;
import org.eclipse.aether.resolution.ArtifactResult;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 私有依赖自动封装插件入口：读取输入 JAR、注入授权校验并生成交付 POM 与报告
 *
 * @author 陶添浩
 * @since 2026/12/28 11:48:00
 */
@Mojo(name = "package", defaultPhase = LifecyclePhase.PACKAGE, requiresProject = true, threadSafe = true)
public class PackageLicensesMojo extends AbstractMojo {

    /**
     * 封装模式：separate（默认）或 bundle（一期预留，未实现）
     */
    @Parameter(defaultValue = "separate")
    private String mode;

    /**
     * 输入依赖坐标列表，格式 groupId:artifactId:type:classifier:version[:productId]
     */
    @Parameter(required = true)
    private List<String> inputs;

    /**
     * 公司验签公钥文件路径（PEM 或 Base64 X.509）
     */
    @Parameter(required = true)
    private String publicKey;

    /**
     * 交付目录，包含授权 JAR、配套 POM 和公共运行库
     */
    @Parameter(defaultValue = "${project.build.directory}/delivery")
    private File outputDirectory;

    /**
     * 内部检查报告目录，不随交付目录下发
     */
    @Parameter(defaultValue = "${project.build.directory}/license-reports")
    private File reportDirectory;

    /**
     * 授权版版本后缀
     */
    @Parameter(defaultValue = "-licensed-v1.1")
    private String versionSuffix;

    /**
     * 共享授权运行库版本
     */
    @Parameter(defaultValue = "1.0.0")
    private String licenseCoreVersion;

    @Parameter(defaultValue = "${project}", readonly = true, required = true)
    private MavenProject project;

    @Component
    private RepositorySystem repositorySystem;

    @Parameter(defaultValue = "${repositorySystemSession}", readonly = true, required = true)
    private RepositorySystemSession repositorySession;

    @Parameter(defaultValue = "${project.remoteProjectRepositories}", readonly = true)
    private List<RemoteRepository> remoteRepositories;

    /**
     * 校验插件配置并执行私有依赖封装
     */
    @Override
    public void execute() throws MojoExecutionException, MojoFailureException {
        PackagingMode packagingMode;
        try {
            packagingMode = PackagingMode.from(mode);
        } catch (IllegalArgumentException e) {
            getLog().warn("【私有依赖封装流程】封装模式无效, mode=" + mode + ", error=" + e.getMessage());
            throw new MojoFailureException(e.getMessage());
        }
        getLog().warn("【私有依赖封装流程】开始执行封装任务, mode=" + packagingMode.value()
                + ", inputs=" + inputs + ", versionSuffix=" + versionSuffix);
        PackagingStrategy strategy = createStrategy(packagingMode);
        if (packagingMode == PackagingMode.BUNDLE) {
            try {
                strategy.execute(null);
            } catch (UnsupportedOperationException e) {
                getLog().warn("【私有依赖封装流程】bundle 模式暂未实现, mode=bundle");
                throw new MojoFailureException(e.getMessage());
            } catch (MojoFailureException e) {
                throw e;
            } catch (Exception e) {
                throw new MojoExecutionException(e.getMessage(), e);
            }
            return;
        }
        if (inputs == null || inputs.isEmpty()) {
            throw new MojoFailureException("inputs 不能为空，至少配置一个输入依赖坐标");
        }
        if (versionSuffix == null || !versionSuffix.matches("-[A-Za-z0-9._-]+")) {
            throw new MojoFailureException("versionSuffix 必须以 - 开头且只包含字母数字与 ._-，例如 -licensed-v1.1");
        }
        if (licenseCoreVersion == null || !licenseCoreVersion.matches("[A-Za-z0-9._-]+")) {
            throw new MojoFailureException("licenseCoreVersion 无效: " + licenseCoreVersion);
        }
        List<ProtectedInput> parsedInputs = new ArrayList<ProtectedInput>();
        Set<String> productIds = new HashSet<String>();
        try {
            for (String raw : inputs) {
                ProtectedInput input = ProtectedInput.parse(raw);
                if (!productIds.add(input.getProductId())) {
                    throw new IllegalArgumentException("产品 ID 重复: " + input.getProductId());
                }
                parsedInputs.add(input);
            }
        } catch (IllegalArgumentException e) {
            throw new MojoFailureException(e.getMessage());
        }

        Path baseDir = project.getBasedir().toPath();
        Path publicKeyPath = resolveFile(baseDir, publicKey);
        String publicKeyPem;
        try {
            publicKeyPem = new String(Files.readAllBytes(publicKeyPath), StandardCharsets.UTF_8);
            LicenseCrypto.parseRsaPublicKey(publicKeyPem);
        } catch (IOException e) {
            throw new MojoFailureException("公钥文件不可读: " + publicKeyPath);
        } catch (IllegalArgumentException e) {
            throw new MojoFailureException("公钥文件无效: " + publicKeyPath + ": " + e.getMessage());
        }
        final PackagingLog log = new PackagingLog() {
            @Override
            public void info(String message) {
                getLog().info(message);
            }

            @Override
            public void warn(String message) {
                getLog().warn(message);
            }
        };
        ArtifactProvider provider = new AetherArtifactProvider();
        java.util.Map<String, String> managedVersions = new java.util.HashMap<String, String>();
        org.apache.maven.model.DependencyManagement templateDependencyManagement = project.getDependencyManagement();
        if (templateDependencyManagement != null && templateDependencyManagement.getDependencies() != null) {
            for (org.apache.maven.model.Dependency dependency : templateDependencyManagement.getDependencies()) {
                if (dependency.getGroupId() != null && dependency.getArtifactId() != null
                        && dependency.getVersion() != null && dependency.getVersion().trim().length() > 0) {
                    managedVersions.put(dependency.getGroupId() + ":" + dependency.getArtifactId(),
                            dependency.getVersion().trim());
                }
            }
        }
        PackagingRequest request = new PackagingRequest(parsedInputs, publicKeyPem,
                outputDirectory.toPath(), reportDirectory.toPath(), versionSuffix, licenseCoreVersion,
                managedVersions, provider, log);
        try {
            List<PackageReport> reports = strategy.execute(request);
            for (PackageReport report : reports) {
                log.warn("【私有依赖封装流程】交付物就绪, pom=" + report.getOutputPomRelative()
                        + ", report=" + report.getProductId() + "-license-report.json");
            }
            log.warn("【私有依赖封装流程】任务完成, delivery=" + outputDirectory.toPath().toAbsolutePath().normalize());
        } catch (MojoFailureException e) {
            log.warn("【私有依赖封装流程】任务失败, error=" + e.getMessage());
            throw e;
        } catch (UnsupportedOperationException e) {
            log.warn("【私有依赖封装流程】任务失败, error=" + e.getMessage());
            throw new MojoFailureException(e.getMessage());
        } catch (IllegalArgumentException e) {
            log.warn("【私有依赖封装流程】任务失败, error=" + e.getMessage());
            throw new MojoFailureException(e.getMessage());
        } catch (Exception e) {
            log.warn("【私有依赖封装流程】任务异常, error=" + e.getMessage());
            throw new MojoExecutionException("私有依赖封装失败: " + e.getMessage(), e);
        }
    }

    private PackagingStrategy createStrategy(PackagingMode packagingMode) {
        if (packagingMode == PackagingMode.BUNDLE) {
            return new BundlePackagingStrategy();
        }
        return new SeparatePackagingStrategy();
    }

    private Path resolveFile(Path baseDir, String value) {
        Path path = Paths.get(value);
        return path.isAbsolute() ? path : baseDir.resolve(path).normalize();
    }

    private final class AetherArtifactProvider implements ArtifactProvider {
        @Override
        public Path resolveJar(ProtectedInput input) throws Exception {
            Artifact artifact = new DefaultArtifact(input.getGroupId(), input.getArtifactId(),
                    input.getClassifier() == null ? "" : input.getClassifier(), input.getType(), input.getVersion());
            return resolve(artifact, input.getRawCoordinates());
        }

        @Override
        public Path resolvePom(String groupId, String artifactId, String version) throws Exception {
            Artifact artifact = new DefaultArtifact(groupId, artifactId, "", "pom", version);
            return resolve(artifact, groupId + ":" + artifactId + ":pom:" + version);
        }

        @Override
        public Path resolveLicenseCoreJar(String version) throws Exception {
            Artifact artifact = new DefaultArtifact(PomGenerator.LICENSE_CORE_GROUP_ID,
                    PomGenerator.LICENSE_CORE_ARTIFACT_ID, "", "jar", version);
            return resolve(artifact, PomGenerator.LICENSE_CORE_GROUP_ID + ":"
                    + PomGenerator.LICENSE_CORE_ARTIFACT_ID + ":jar:" + version);
        }

        @Override
        public Path resolveLicenseCorePom(String version) throws Exception {
            Artifact artifact = new DefaultArtifact(PomGenerator.LICENSE_CORE_GROUP_ID,
                    PomGenerator.LICENSE_CORE_ARTIFACT_ID, "", "pom", version);
            return resolve(artifact, PomGenerator.LICENSE_CORE_GROUP_ID + ":"
                    + PomGenerator.LICENSE_CORE_ARTIFACT_ID + ":pom:" + version);
        }

        private Path resolve(Artifact artifact, String description) throws IOException {
            ArtifactRequest request = new ArtifactRequest();
            request.setArtifact(artifact);
            request.setRepositories(remoteRepositories == null ? Collections.<RemoteRepository>emptyList() : remoteRepositories);
            try {
                ArtifactResult result = repositorySystem.resolveArtifact(repositorySession, request);
                File file = result.getArtifact().getFile();
                if (file == null || !file.isFile()) {
                    getLog().warn("【构件解析流程】构件文件无效, coordinates=" + description);
                    throw new IOException("无法解析构件: " + description);
                }
                return file.toPath();
            } catch (ArtifactResolutionException e) {
                getLog().warn("【构件解析流程】构件解析失败, coordinates=" + description + ", error=" + e.getMessage());
                throw new IOException("无法解析构件 " + description + "，请确认本地仓库或私服可用: " + e.getMessage(), e);
            }
        }
    }
}
