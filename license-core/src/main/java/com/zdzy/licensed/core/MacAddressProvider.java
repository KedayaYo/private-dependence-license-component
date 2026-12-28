package com.zdzy.licensed.core;

import java.util.Set;

/**
 * 本机 MAC 地址提供者抽象，便于测试替换
 */
public interface MacAddressProvider {

    /**
     * 返回当前 JVM 可见的已启用非回环网卡 MAC 地址集合（规范格式）
     */
    Set<String> currentMacAddresses();
}
