package com.zdzy.licensed.maven;

/**
 * 打包过程日志抽象
 */
public interface PackagingLog {

    /**
     * 输出普通信息
     */
    void info(String message);

    /**
     * 输出警告信息
     */
    void warn(String message);
}
