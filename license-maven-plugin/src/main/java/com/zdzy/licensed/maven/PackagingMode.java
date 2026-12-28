package com.zdzy.licensed.maven;

/**
 * 封装模式：一期完整实现 separate，bundle 仅预留接口
 */
public enum PackagingMode {
    SEPARATE("separate"),
    BUNDLE("bundle");

    private final String value;

    PackagingMode(String value) {
        this.value = value;
    }

    /**
     * 返回配置取值
     */
    public String value() {
        return value;
    }

    /**
     * 解析配置取值，未知取值抛出 IllegalArgumentException
     */
    public static PackagingMode from(String value) {
        if (value == null) {
            throw new IllegalArgumentException("mode 不能为空");
        }
        for (PackagingMode mode : values()) {
            if (mode.value.equalsIgnoreCase(value.trim())) {
                return mode;
            }
        }
        throw new IllegalArgumentException("不支持的封装模式: " + value + "（可选值: separate, bundle）");
    }
}
