package com.zdzy.licensed.maven;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;

/**
 * 独立包共享运行库模式：每个输入生成独立授权 JAR 与配套 POM，并交付一份 license-core
 *
 * @author 陶添浩
 * @since 2026/12/28 11:48:00
 */
public final class SeparatePackagingStrategy implements PackagingStrategy {

    /**
     * 按输入坐标逐个生成授权包、配套 POM 与内部报告
     */
    @Override
    public List<PackageReport> execute(PackagingRequest request) throws Exception {
        Path outputDirectory = request.getOutputDirectory().toAbsolutePath().normalize();
        Path reportDirectory = request.getReportDirectory().toAbsolutePath().normalize();
        Path base = outputDirectory.getParent();
        if (base == null) {
            throw new IOException("输出目录缺少父目录: " + outputDirectory);
        }
        Files.createDirectories(base);
        Path staging = Files.createTempDirectory(base, ".license-delivery-staging-");
        Path reportStaging = Files.createTempDirectory(base, ".license-report-staging-");
        List<PackageReport> reports = new ArrayList<PackageReport>();
        request.getLog().warn("【私有依赖封装流程】开始封装, mode=" + PackagingMode.SEPARATE.value()
                + ", inputCount=" + request.getInputs().size() + ", versionSuffix=" + request.getVersionSuffix());
        try {
            ArtifactProvider provider = request.getArtifactProvider();
            JarProcessor jarProcessor = new JarProcessor();
            for (ProtectedInput input : request.getInputs()) {
                validateSegment(input.getArtifactId(), "artifactId");
                validateSegment(input.getVersion(), "version");
                if (input.getClassifier().length() > 0) {
                    validateSegment(input.getClassifier(), "classifier");
                }
                request.getLog().warn("【私有依赖封装流程】开始处理输入, coordinates=" + input.getRawCoordinates()
                        + ", productId=" + input.getProductId());
                Path inputJar = provider.resolveJar(input);
                Path inputPom = provider.resolvePom(input.getGroupId(), input.getArtifactId(), input.getVersion());
                String newVersion = input.getVersion() + request.getVersionSuffix();
                String jarName = input.getArtifactId() + "-" + newVersion
                        + (input.getClassifier().isEmpty() ? "" : "-" + input.getClassifier()) + ".jar";
                String pomName = input.getArtifactId() + "-" + newVersion + ".pom";
                Path productDir = staging.resolve(input.getArtifactId());
                Path outputJar = productDir.resolve(jarName);
                Path outputPom = productDir.resolve(pomName);

                JarProcessor.TransformResult transform = jarProcessor.transform(
                        inputJar, outputJar, input, request.getPublicKeyPem());
                request.getLog().warn("【字节码注入流程】注入完成, productId=" + input.getProductId()
                        + ", businessClasses=" + transform.getBusinessClassCount()
                        + ", protectedClasses=" + transform.getProtectedClassCount() + ", outputJar=" + jarName);

                PomGenerator.PomModel model;
                try {
                    model = PomGenerator.load(inputPom, new PomGenerator.ParentPomResolver() {
                        @Override
                        public Path resolve(String groupId, String artifactId, String version) {
                            try {
                                return request.getArtifactProvider().resolvePom(groupId, artifactId, version);
                            } catch (Exception e) {
                                return null;
                            }
                        }
                    }, request.getManagedVersions());
                } catch (IOException e) {
                    throw new IOException("解析输入 POM 失败 " + input.getRawCoordinates() + ": " + e.getMessage(), e);
                }
                String pomContent = PomGenerator.generate(model, newVersion, request.getVersionSuffix(),
                        request.getInputs(), request.getLicenseCoreVersion());
                Files.createDirectories(productDir);
                Files.write(outputPom, pomContent.getBytes(StandardCharsets.UTF_8));
                request.getLog().warn("【消费者POM生成流程】生成完成, productId=" + input.getProductId()
                        + ", version=" + newVersion + ", dependencyCount=" + model.dependencyCoordinates().size());

                String outputCoordinates = input.getGroupId() + ":" + input.getArtifactId()
                        + ":jar" + (input.getClassifier().isEmpty() ? "" : ":" + input.getClassifier())
                        + ":" + newVersion;
                PackageReport report = new PackageReport(PackagingMode.SEPARATE.value(), input.getProductId(),
                        input.getRawCoordinates(), transform.getInputSha256(), outputCoordinates,
                        input.getArtifactId() + "/" + jarName, input.getArtifactId() + "/" + pomName,
                        transform.getOutputSha256(), transform.getBusinessClassCount(),
                        transform.getProtectedClassCount(), transform.getSkippedTypes(),
                        transform.getResourceNames(), model.dependencyCoordinates(),
                        PomGenerator.LICENSE_CORE_GROUP_ID + ":" + PomGenerator.LICENSE_CORE_ARTIFACT_ID
                                + ":" + request.getLicenseCoreVersion());
                reports.add(report);
                request.getLog().warn("【私有依赖封装流程】已封装, input=" + input.getRawCoordinates()
                        + ", output=" + outputCoordinates
                        + ", protectedClasses=" + transform.getProtectedClassCount());
            }

            copyLicenseCore(request, staging);
            writeReports(reportStaging, reports);
            replaceDirectory(staging, outputDirectory);
            replaceDirectory(reportStaging, reportDirectory);
            request.getLog().warn("【私有依赖封装流程】封装完成, outputDirectory=" + outputDirectory
                    + ", reportDirectory=" + reportDirectory + ", reportCount=" + reports.size());
            return reports;
        } catch (Exception e) {
            request.getLog().warn("【私有依赖封装流程】封装失败, error=" + e.getMessage());
            deleteRecursively(staging);
            deleteRecursively(reportStaging);
            throw e;
        }
    }

    /**
     * 解析并复制共享授权运行库及其父 POM 到交付暂存目录
     */
    private void copyLicenseCore(PackagingRequest request, Path staging) throws Exception {
        String version = request.getLicenseCoreVersion();
        validateSegment(version, "licenseCoreVersion");
        Path jar = request.getArtifactProvider().resolveLicenseCoreJar(version);
        Path pom = request.getArtifactProvider().resolveLicenseCorePom(version);
        if (jar == null || !Files.isRegularFile(jar) || pom == null || !Files.isRegularFile(pom)) {
            throw new IOException("无法解析 " + PomGenerator.LICENSE_CORE_GROUP_ID + ":"
                    + PomGenerator.LICENSE_CORE_ARTIFACT_ID + ":" + version
                    + "，请先在内部工程执行 mvn clean install 安装授权运行库");
        }
        Path dir = staging.resolve(PomGenerator.LICENSE_CORE_ARTIFACT_ID);
        Files.createDirectories(dir);
        Files.copy(jar, dir.resolve(PomGenerator.LICENSE_CORE_ARTIFACT_ID + "-" + version + ".jar"),
                StandardCopyOption.REPLACE_EXISTING);
        Files.copy(pom, dir.resolve(PomGenerator.LICENSE_CORE_ARTIFACT_ID + "-" + version + ".pom"),
                StandardCopyOption.REPLACE_EXISTING);
        Path parentPom = request.getArtifactProvider().resolvePom(
                PomGenerator.LICENSE_CORE_GROUP_ID, PomGenerator.LICENSE_PARENT_ARTIFACT_ID, version);
        Path parentDir = staging.resolve(PomGenerator.LICENSE_PARENT_ARTIFACT_ID);
        Files.createDirectories(parentDir);
        Files.copy(parentPom, parentDir.resolve(PomGenerator.LICENSE_PARENT_ARTIFACT_ID + "-" + version + ".pom"),
                StandardCopyOption.REPLACE_EXISTING);
        request.getLog().warn("【共享运行库交付流程】运行库与父 POM 已写入交付目录, version=" + version);
    }

    /**
     * 将内部检查报告写入报告暂存目录
     */
    private void writeReports(Path reportStaging, List<PackageReport> reports) throws IOException {
        Files.createDirectories(reportStaging);
        for (PackageReport report : reports) {
            String fileName = report.getProductId() + "-license-report.json";
            Files.write(reportStaging.resolve(fileName), report.toJson().getBytes(StandardCharsets.UTF_8));
        }
    }

    private void replaceDirectory(Path staging, Path target) throws IOException {
        Path parent = target.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        deleteRecursively(target);
        try {
            Files.move(staging, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (java.nio.file.AtomicMoveNotSupportedException e) {
            Files.move(staging, target);
        }
    }

    private void deleteRecursively(Path path) throws IOException {
        if (path == null || !Files.exists(path)) {
            return;
        }
        Files.walkFileTree(path, new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.deleteIfExists(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path dir, IOException exc) throws IOException {
                Files.deleteIfExists(dir);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private void validateSegment(String value, String name) {
        if (value == null || !value.matches("[A-Za-z0-9._-]+")) {
            throw new IllegalArgumentException(name + " 含非法字符: " + value);
        }
    }
}
