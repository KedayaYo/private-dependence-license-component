package com.zdzy.licensed.maven;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 解析输入有效 POM 的部分模型并生成独立消费者 POM（保留原外部依赖、排除规则并追加授权运行库）
 *
 * @author 陶添浩
 * @since 2026/12/25 17:36:05
 */
public final class PomGenerator {

    public static final String LICENSE_CORE_GROUP_ID = "com.zdzy.licensed";
    public static final String LICENSE_CORE_ARTIFACT_ID = "license-core";
    public static final String LICENSE_PARENT_ARTIFACT_ID = "license-parent";

    private PomGenerator() {
    }

    /**
     * 解析 POM，继承父 POM 的属性、依赖管理、依赖与许可证声明
     */
    public static PomModel load(Path pomFile, ParentPomResolver parentResolver) throws IOException {
        return load(pomFile, parentResolver, new LinkedHashMap<String, String>());
    }

    /**
     * 解析 POM，并使用打包模板的依赖管理（如导入的 BOM）补全缺失版本
     */
    public static PomModel load(Path pomFile, ParentPomResolver parentResolver,
                                Map<String, String> fallbackManagedVersions) throws IOException {
        return load(pomFile, parentResolver, new HashSet<String>(), 0, fallbackManagedVersions);
    }

    private static PomModel load(Path pomFile, ParentPomResolver parentResolver, Set<String> visiting,
                                 int depth, Map<String, String> fallbackManagedVersions) throws IOException {
        if (depth > 10) {
            throw new IOException("POM 继承层级过深: " + pomFile);
        }
        Document document = parseXml(Files.readAllBytes(pomFile));
        Element root = document.getDocumentElement();
        String groupId = childText(root, "groupId");
        String artifactId = childText(root, "artifactId");
        String version = childText(root, "version");
        Element parent = child(root, "parent");
        PomModel model = new PomModel();
        model.fallbackManagedVersions.putAll(fallbackManagedVersions == null
                ? new LinkedHashMap<String, String>() : fallbackManagedVersions);
        if (parent != null) {
            String parentGroup = childText(parent, "groupId");
            String parentArtifact = childText(parent, "artifactId");
            String parentVersion = childText(parent, "version");
            if (groupId == null) {
                groupId = parentGroup;
            }
            if (version == null) {
                version = parentVersion;
            }
            String key = parentGroup + ":" + parentArtifact + ":" + parentVersion;
            if (!visiting.add(key)) {
                throw new IOException("POM 父链存在循环: " + key);
            }
            Path parentFile = parentResolver.resolve(parentGroup, parentArtifact, parentVersion);
            if (parentFile == null || !Files.isRegularFile(parentFile)) {
                throw new IOException("无法解析父 POM: " + key);
            }
            PomModel parentModel = load(parentFile, parentResolver, visiting, depth + 1, fallbackManagedVersions);
            model.mergeParent(parentModel);
            model.properties.put("project.parent.groupId", parentGroup);
            model.properties.put("project.parent.artifactId", parentArtifact);
            model.properties.put("project.parent.version", parentVersion);
            visiting.remove(key);
        }
        model.groupId = groupId;
        model.artifactId = artifactId;
        model.version = version;
        for (Element props : children(child(root, "properties"))) {
            model.properties.put(localName(props), props.getTextContent().trim());
        }
        model.properties.put("project.groupId", groupId == null ? "" : groupId);
        model.properties.put("project.artifactId", artifactId == null ? "" : artifactId);
        model.properties.put("project.version", version == null ? "" : version);
        Element dependencyManagement = child(root, "dependencyManagement");
        if (dependencyManagement != null) {
            for (Element deps : children(child(dependencyManagement, "dependencies"))) {
                Dependency dependency = parseDependency(deps);
                model.dependencyManagement.put(dependency.managementKey(), dependency);
            }
        }
        for (Element deps : children(child(root, "dependencies"))) {
            Dependency dependency = parseDependency(deps);
            model.dependencies.put(dependency.managementKey(), dependency);
        }
        Element licenses = child(root, "licenses");
        if (licenses != null) {
            model.licensesXml = serializeNode(licenses);
        }
        model.resolve(parentResolver, visiting, depth);
        return model;
    }

    private static Document parseXml(byte[] bytes) throws IOException {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            DocumentBuilder builder = factory.newDocumentBuilder();
            return builder.parse(new InputSource(new StringReader(new String(bytes, StandardCharsets.UTF_8))));
        } catch (Exception e) {
            throw new IOException("POM XML 解析失败: " + e.getMessage(), e);
        }
    }

    private static Dependency parseDependency(Element element) {
        Dependency dependency = new Dependency();
        dependency.groupId = trim(childText(element, "groupId"));
        dependency.artifactId = trim(childText(element, "artifactId"));
        dependency.version = trim(childText(element, "version"));
        dependency.type = trim(childText(element, "type"));
        dependency.classifier = trim(childText(element, "classifier"));
        dependency.scope = trim(childText(element, "scope"));
        String optional = trim(childText(element, "optional"));
        dependency.optional = "true".equalsIgnoreCase(optional);
        Element exclusions = child(element, "exclusions");
        if (exclusions != null) {
            for (Element exclusionElement : children(exclusions)) {
                String exGroup = trim(childText(exclusionElement, "groupId"));
                String exArtifact = trim(childText(exclusionElement, "artifactId"));
                if (exGroup != null && exArtifact != null) {
                    dependency.exclusions.add(new String[]{exGroup, exArtifact});
                }
            }
        }
        return dependency;
    }

    /**
     * 生成独立消费者 POM 内容
     */
    public static String generate(PomModel source, String newVersion, String versionSuffix,
                                  List<ProtectedInput> protectedInputs, String licenseCoreVersion) {
        Map<String, ProtectedInput> protectedMap = new LinkedHashMap<String, ProtectedInput>();
        for (ProtectedInput input : protectedInputs) {
            protectedMap.put(input.getGroupId() + ":" + input.getArtifactId(), input);
        }
        StringBuilder xml = new StringBuilder();
        xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        xml.append("<project xmlns=\"http://maven.apache.org/POM/4.0.0\"\n");
        xml.append("         xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\"\n");
        xml.append("         xsi:schemaLocation=\"http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd\">\n");
        xml.append("    <modelVersion>4.0.0</modelVersion>\n");
        appendElement(xml, 4, "groupId", source.groupId);
        appendElement(xml, 4, "artifactId", source.artifactId);
        appendElement(xml, 4, "version", newVersion);
        appendElement(xml, 4, "packaging", "jar");
        if (source.licensesXml != null && source.licensesXml.trim().length() > 0) {
            xml.append("    ").append(source.licensesXml.trim()).append("\n");
        }
        xml.append("    <dependencies>\n");
        boolean hasLicenseCore = false;
        for (Dependency dependency : source.dependencies.values()) {
            String key = dependency.groupId + ":" + dependency.artifactId;
            ProtectedInput protectedInput = protectedMap.get(key);
            if (protectedInput != null) {
                appendDependency(xml, dependency, protectedInput.getVersion() + versionSuffix, null);
            } else {
                appendDependency(xml, dependency, dependency.version, null);
            }
            if (LICENSE_CORE_GROUP_ID.equals(dependency.groupId) && LICENSE_CORE_ARTIFACT_ID.equals(dependency.artifactId)) {
                hasLicenseCore = true;
            }
        }
        if (!hasLicenseCore) {
            Dependency licenseCore = new Dependency();
            licenseCore.groupId = LICENSE_CORE_GROUP_ID;
            licenseCore.artifactId = LICENSE_CORE_ARTIFACT_ID;
            licenseCore.scope = "runtime";
            appendDependency(xml, licenseCore, licenseCoreVersion, null);
        }
        xml.append("    </dependencies>\n");
        xml.append("</project>\n");
        return xml.toString();
    }

    private static void appendDependency(StringBuilder xml, Dependency dependency, String version, String scopeOverride) {
        xml.append("        <dependency>\n");
        appendElement(xml, 12, "groupId", dependency.groupId);
        appendElement(xml, 12, "artifactId", dependency.artifactId);
        if (version != null && version.length() > 0) {
            appendElement(xml, 12, "version", version);
        }
        if (dependency.type != null && !"jar".equals(dependency.type)) {
            appendElement(xml, 12, "type", dependency.type);
        }
        if (dependency.classifier != null && dependency.classifier.length() > 0) {
            appendElement(xml, 12, "classifier", dependency.classifier);
        }
        String scope = scopeOverride != null ? scopeOverride : dependency.scope;
        if (scope != null && scope.length() > 0 && !"compile".equals(scope)) {
            appendElement(xml, 12, "scope", scope);
        }
        if (dependency.optional) {
            appendElement(xml, 12, "optional", "true");
        }
        if (!dependency.exclusions.isEmpty()) {
            xml.append("            <exclusions>\n");
            for (String[] exclusion : dependency.exclusions) {
                xml.append("                <exclusion>\n");
                appendElement(xml, 20, "groupId", exclusion[0]);
                appendElement(xml, 20, "artifactId", exclusion[1]);
                xml.append("                </exclusion>\n");
            }
            xml.append("            </exclusions>\n");
        }
        xml.append("        </dependency>\n");
    }

    private static void appendElement(StringBuilder xml, int indent, String name, String value) {
        if (value == null) {
            return;
        }
        for (int i = 0; i < indent; i++) {
            xml.append(' ');
        }
        xml.append('<').append(name).append('>').append(escapeXml(value)).append("</").append(name).append(">\n");
    }

    private static String escapeXml(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&apos;");
    }

    private static String serializeNode(Node node) {
        try {
            Transformer transformer = TransformerFactory.newInstance().newTransformer();
            transformer.setOutputProperty(javax.xml.transform.OutputKeys.OMIT_XML_DECLARATION, "yes");
            transformer.setOutputProperty(javax.xml.transform.OutputKeys.INDENT, "no");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            transformer.transform(new DOMSource(node), new StreamResult(out));
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    private static Element child(Element parent, String localName) {
        if (parent == null) {
            return null;
        }
        NodeList children = parent.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node node = children.item(i);
            if (node.getNodeType() == Node.ELEMENT_NODE && localName(node).equals(localName)) {
                return (Element) node;
            }
        }
        return null;
    }

    private static List<Element> children(Element parent) {
        List<Element> result = new ArrayList<Element>();
        if (parent == null) {
            return result;
        }
        NodeList nodes = parent.getChildNodes();
        for (int i = 0; i < nodes.getLength(); i++) {
            Node node = nodes.item(i);
            if (node.getNodeType() == Node.ELEMENT_NODE) {
                result.add((Element) node);
            }
        }
        return result;
    }

    private static String childText(Element parent, String localName) {
        Element element = child(parent, localName);
        if (element == null) {
            return null;
        }
        String text = element.getTextContent();
        return text == null ? null : text.trim();
    }

    private static String localName(Node node) {
        String name = node.getLocalName();
        if (name == null) {
            name = node.getNodeName();
            int colon = name.indexOf(':');
            if (colon >= 0) {
                name = name.substring(colon + 1);
            }
        }
        return name;
    }

    private static String trim(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() == 0 ? null : trimmed;
    }

    /**
     * 父 POM 解析回调
     */
    public interface ParentPomResolver {
        /**
         * 返回父 POM 文件路径；不存在时返回 null
         */
        Path resolve(String groupId, String artifactId, String version);
    }

    /**
     * POM 模型
     */
    public static final class PomModel {
        private String groupId;
        private String artifactId;
        private String version;
        private String licensesXml;
        private final Map<String, String> properties = new LinkedHashMap<String, String>();
        private final Map<String, String> fallbackManagedVersions = new LinkedHashMap<String, String>();
        private final Map<String, Dependency> dependencyManagement = new LinkedHashMap<String, Dependency>();
        private final Map<String, Dependency> dependencies = new LinkedHashMap<String, Dependency>();

        /**
         * 返回解析后的依赖坐标描述列表
         */
        public List<String> dependencyCoordinates() {
            List<String> result = new ArrayList<String>();
            for (Dependency dependency : dependencies.values()) {
                result.add(dependency.coordinates());
            }
            return result;
        }

        private void mergeParent(PomModel parent) {
            properties.putAll(parent.properties);
            dependencyManagement.putAll(parent.dependencyManagement);
            dependencies.putAll(parent.dependencies);
        }

        private void resolve(ParentPomResolver parentResolver, Set<String> visiting, int depth) throws IOException {
            Map<String, Dependency> managed = new LinkedHashMap<String, Dependency>();
            for (Dependency entry : dependencyManagement.values()) {
                Dependency resolved = new Dependency();
                resolved.groupId = interpolate(entry.groupId, this, "dependencyManagement.groupId");
                resolved.artifactId = interpolate(entry.artifactId, this, "dependencyManagement.artifactId");
                resolved.version = entry.version == null ? null : interpolate(entry.version, this, "dependencyManagement.version");
                resolved.type = entry.type;
                resolved.classifier = entry.classifier;
                resolved.scope = entry.scope;
                resolved.optional = entry.optional;
                resolved.exclusions.addAll(entry.exclusions);
                managed.put(resolved.managementKey(), resolved);
            }
            for (Dependency dependency : dependencies.values()) {
                dependency.groupId = interpolate(dependency.groupId, this, "dependency.groupId");
                dependency.artifactId = interpolate(dependency.artifactId, this, "dependency.artifactId");
                dependency.type = dependency.type == null ? "jar" : interpolate(dependency.type, this, "dependency.type");
                if (dependency.classifier != null) {
                    dependency.classifier = interpolate(dependency.classifier, this, "dependency.classifier");
                }
                if (dependency.scope != null) {
                    dependency.scope = interpolate(dependency.scope, this, "dependency.scope");
                }
                if (dependency.version == null || dependency.version.length() == 0) {
                    Dependency managedDependency = lookupManaged(managed, dependency);
                    if (managedDependency != null && managedDependency.version != null) {
                        dependency.version = managedDependency.version;
                        if (dependency.scope == null) {
                            dependency.scope = managedDependency.scope;
                        }
                    } else {
                        String fallback = fallbackManagedVersions.get(dependency.groupId + ":" + dependency.artifactId);
                        if (fallback != null && fallback.trim().length() > 0) {
                            dependency.version = fallback.trim();
                        }
                    }
                    // 仍未解析到的依赖保持无版本声明，由使用方 BOM/父 POM 管理（与原 POM 语义一致）
                } else {
                    dependency.version = interpolate(dependency.version, this, "dependency.version");
                }
                List<String[]> resolvedExclusions = new ArrayList<String[]>();
                for (String[] exclusion : dependency.exclusions) {
                    resolvedExclusions.add(new String[]{
                            interpolate(exclusion[0], this, "exclusion.groupId"),
                            interpolate(exclusion[1], this, "exclusion.artifactId")});
                }
                dependency.exclusions.clear();
                dependency.exclusions.addAll(resolvedExclusions);
            }
            dependencyManagement.clear();
            dependencyManagement.putAll(managed);
        }

        private Dependency lookupManaged(Map<String, Dependency> managed, Dependency dependency) {
            String specific = dependency.groupId + ":" + dependency.artifactId + ":" + dependency.type + ":" + (dependency.classifier == null ? "" : dependency.classifier);
            if (managed.containsKey(specific)) {
                return managed.get(specific);
            }
            String fallback = dependency.groupId + ":" + dependency.artifactId;
            return managed.get(fallback);
        }

        private String interpolate(String value, PomModel model, String fieldName) throws IOException {
            if (value == null) {
                return null;
            }
            String current = value;
            for (int round = 0; round < 10; round++) {
                int start = current.indexOf("${");
                if (start < 0) {
                    return current;
                }
                int end = current.indexOf('}', start + 2);
                if (end < 0) {
                    throw new IOException(fieldName + " 存在未闭合属性占位符: " + value);
                }
                String propertyName = current.substring(start + 2, end).trim();
                String replacement = model.properties.get(propertyName);
                if (replacement == null) {
                    throw new IOException(fieldName + " 无法解析属性 ${" + propertyName + "}（原值: " + value + "）");
                }
                current = current.substring(0, start) + replacement + current.substring(end + 1);
            }
            throw new IOException(fieldName + " 属性递归解析层数过多: " + value);
        }
    }

    /**
     * 依赖声明
     */
    public static final class Dependency {
        private String groupId;
        private String artifactId;
        private String version;
        private String type = "jar";
        private String classifier;
        private String scope;
        private boolean optional;
        private final List<String[]> exclusions = new ArrayList<String[]>();

        /**
         * 返回管理键 groupId:artifactId:type:classifier
         */
        public String managementKey() {
            return groupId + ":" + artifactId + ":" + (type == null ? "jar" : type) + ":" + (classifier == null ? "" : classifier);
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
         * 返回版本
         */
        public String getVersion() {
            return version;
        }

        /**
         * 返回类型
         */
        public String getType() {
            return type;
        }

        /**
         * 返回 classifier
         */
        public String getClassifier() {
            return classifier;
        }

        /**
         * 返回坐标字符串
         */
        public String coordinates() {
            StringBuilder builder = new StringBuilder();
            builder.append(groupId).append(':').append(artifactId).append(':');
            if (type != null && !"jar".equals(type)) {
                builder.append(type).append(':');
            }
            if (classifier != null && classifier.length() > 0) {
                builder.append(classifier).append(':');
            }
            if (version != null) {
                builder.append(version);
            } else {
                builder.append("(由使用方BOM管理)");
            }
            if (scope != null && scope.length() > 0 && !"compile".equals(scope)) {
                builder.append(" (").append(scope).append(')');
            }
            return builder.toString();
        }
    }
}
