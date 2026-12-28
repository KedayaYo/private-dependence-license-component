package com.zdzy.licensed.maven;

import java.util.ArrayList;
import java.util.List;

/**
 * 单个封装的内部检查报告，不含私钥、原始 MAC 或许可证正文
 *
 * @author 陶添浩
 * @since 2026/12/28 11:48:00
 */
public final class PackageReport {

    private final String mode;
    private final String productId;
    private final String inputCoordinates;
    private final String inputSha256;
    private final String outputCoordinates;
    private final String outputJarRelative;
    private final String outputPomRelative;
    private final String outputJarSha256;
    private final int businessClassCount;
    private final int protectedClassCount;
    private final List<String> skippedTypes;
    private final List<String> resources;
    private final List<String> dependencies;
    private final String licenseCore;

    /**
     * 创建报告
     */
    public PackageReport(String mode, String productId, String inputCoordinates, String inputSha256,
                         String outputCoordinates, String outputJarRelative, String outputPomRelative,
                         String outputJarSha256, int businessClassCount, int protectedClassCount,
                         List<String> skippedTypes, List<String> resources, List<String> dependencies,
                         String licenseCore) {
        this.mode = mode;
        this.productId = productId;
        this.inputCoordinates = inputCoordinates;
        this.inputSha256 = inputSha256;
        this.outputCoordinates = outputCoordinates;
        this.outputJarRelative = outputJarRelative;
        this.outputPomRelative = outputPomRelative;
        this.outputJarSha256 = outputJarSha256;
        this.businessClassCount = businessClassCount;
        this.protectedClassCount = protectedClassCount;
        this.skippedTypes = new ArrayList<String>(skippedTypes);
        this.resources = new ArrayList<String>(resources);
        this.dependencies = new ArrayList<String>(dependencies);
        this.licenseCore = licenseCore;
    }

    /**
     * 返回产品 ID
     */
    public String getProductId() {
        return productId;
    }

    /**
     * 返回相对交付目录的 POM 路径
     */
    public String getOutputPomRelative() {
        return outputPomRelative;
    }

    /**
     * 返回报告 JSON 文本
     */
    public String toJson() {
        StringBuilder json = new StringBuilder();
        json.append("{\n");
        appendField(json, "mode", mode, true);
        appendField(json, "productId", productId, true);
        json.append("  \"input\": {\n");
        appendField(json, "coordinates", inputCoordinates, true, 4);
        appendField(json, "sha256", inputSha256, false, 4);
        json.append("  },\n");
        json.append("  \"output\": {\n");
        appendField(json, "coordinates", outputCoordinates, true, 4);
        appendField(json, "jar", outputJarRelative, true, 4);
        appendField(json, "pom", outputPomRelative, true, 4);
        appendField(json, "sha256", outputJarSha256, false, 4);
        json.append("  },\n");
        json.append("  \"businessClassCount\": ").append(businessClassCount).append(",\n");
        json.append("  \"protectedClassCount\": ").append(protectedClassCount).append(",\n");
        appendArray(json, "skippedTypes", skippedTypes, true);
        appendArray(json, "resources", resources, true);
        appendArray(json, "dependencies", dependencies, true);
        appendField(json, "licenseCore", licenseCore, false);
        json.append("}\n");
        return json.toString();
    }

    private static void appendField(StringBuilder json, String name, String value, boolean comma) {
        appendField(json, name, value, comma, 2);
    }

    private static void appendField(StringBuilder json, String name, String value, boolean comma, int indent) {
        indent(json, indent);
        json.append('"').append(escape(name)).append("\": \"").append(escape(value == null ? "" : value)).append('"');
        if (comma) {
            json.append(',');
        }
        json.append('\n');
    }

    private static void appendArray(StringBuilder json, String name, List<String> values, boolean comma) {
        json.append("  \"").append(escape(name)).append("\": [");
        if (!values.isEmpty()) {
            json.append('\n');
            for (int i = 0; i < values.size(); i++) {
                json.append("    \"").append(escape(values.get(i))).append('"');
                if (i < values.size() - 1) {
                    json.append(',');
                }
                json.append('\n');
            }
            json.append("  ");
        }
        json.append(']');
        if (comma) {
            json.append(',');
        }
        json.append('\n');
    }

    private static void indent(StringBuilder json, int count) {
        for (int i = 0; i < count; i++) {
            json.append(' ');
        }
    }

    private static String escape(String value) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '\\':
                    out.append("\\\\");
                    break;
                case '"':
                    out.append("\\\"");
                    break;
                case '\n':
                    out.append("\\n");
                    break;
                case '\r':
                    out.append("\\r");
                    break;
                case '\t':
                    out.append("\\t");
                    break;
                default:
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
            }
        }
        return out.toString();
    }
}
