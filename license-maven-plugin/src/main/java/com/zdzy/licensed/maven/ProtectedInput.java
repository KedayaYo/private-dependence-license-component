package com.zdzy.licensed.maven;

/**
 * 受保护输入依赖坐标，格式 groupId:artifactId:type:classifier:version[:productId]
 */
public final class ProtectedInput {

    private final String groupId;
    private final String artifactId;
    private final String type;
    private final String classifier;
    private final String version;
    private final String productId;
    private final String rawCoordinates;

    private ProtectedInput(String groupId, String artifactId, String type, String classifier,
                           String version, String productId, String rawCoordinates) {
        this.groupId = groupId;
        this.artifactId = artifactId;
        this.type = type;
        this.classifier = classifier;
        this.version = version;
        this.productId = productId;
        this.rawCoordinates = rawCoordinates;
    }

    /**
     * 解析坐标字符串；省略 productId 时默认使用 artifactId
     */
    public static ProtectedInput parse(String coordinates) {
        if (coordinates == null || coordinates.trim().length() == 0) {
            throw new IllegalArgumentException("输入依赖坐标不能为空");
        }
        String trimmed = coordinates.trim();
        String[] parts = trimmed.split(":", -1);
        if (parts.length != 5 && parts.length != 6) {
            throw new IllegalArgumentException("输入依赖坐标格式应为 groupId:artifactId:type:classifier:version[:productId]，实际: " + trimmed);
        }
        String groupId = parts[0].trim();
        String artifactId = parts[1].trim();
        String type = parts[2].trim();
        String classifier = parts[3].trim();
        String version = parts[4].trim();
        String productId = parts.length == 6 && parts[5].trim().length() > 0 ? parts[5].trim() : artifactId;
        if (groupId.length() == 0 || artifactId.length() == 0 || type.length() == 0 || version.length() == 0) {
            throw new IllegalArgumentException("输入依赖坐标存在空字段: " + trimmed);
        }
        if ("jar".equals(type) == false) {
            throw new IllegalArgumentException("仅支持普通 jar 类型输入: " + trimmed);
        }
        if (!productId.matches("[A-Za-z0-9._-]+")) {
            throw new IllegalArgumentException("产品 ID 含非法字符: " + productId);
        }
        return new ProtectedInput(groupId, artifactId, type, classifier, version, productId, trimmed);
    }

    /**
     * 返回 groupId
     */
    public String getGroupId() {
        return groupId;
    }

    /**
     * 返回 artifactId
     */
    public String getArtifactId() {
        return artifactId;
    }

    /**
     * 返回类型
     */
    public String getType() {
        return type;
    }

    /**
     * 返回 classifier，可为空字符串
     */
    public String getClassifier() {
        return classifier;
    }

    /**
     * 返回版本
     */
    public String getVersion() {
        return version;
    }

    /**
     * 返回产品 ID
     */
    public String getProductId() {
        return productId;
    }

    /**
     * 返回原始坐标字符串
     */
    public String getRawCoordinates() {
        return rawCoordinates;
    }
}
