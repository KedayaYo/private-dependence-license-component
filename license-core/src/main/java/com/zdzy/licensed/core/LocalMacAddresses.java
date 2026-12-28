package com.zdzy.licensed.core;

import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 通过 Java NetworkInterface 读取本机当前可见的网卡 MAC 地址
 */
public final class LocalMacAddresses implements MacAddressProvider {

    @Override
    public Set<String> currentMacAddresses() {
        Set<String> result = new LinkedHashSet<String>();
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            if (interfaces == null) {
                return result;
            }
            for (NetworkInterface nic : Collections.list(interfaces)) {
                try {
                    if (!nic.isUp() || nic.isLoopback() || nic.isVirtual()) {
                        continue;
                    }
                    if (nic.getInetAddresses() == null || !nic.getInetAddresses().hasMoreElements()) {
                        continue;
                    }
                    byte[] hardware = nic.getHardwareAddress();
                    if (hardware == null || hardware.length != 6) {
                        continue;
                    }
                    String normalized = LicenseCrypto.normalizeMac(format(hardware));
                    if (normalized != null) {
                        result.add(normalized);
                    }
                } catch (SocketException ignored) {
                    // 单个网卡不可读时跳过，不影响其他网卡
                }
            }
        } catch (SocketException ignored) {
            // 网卡列表不可读时返回空集合，由上层判定 MAC_UNAVAILABLE
        }
        return result;
    }

    private static String format(byte[] hardware) {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < hardware.length; i++) {
            if (i > 0) {
                builder.append(':');
            }
            builder.append(String.format("%02X", hardware[i] & 0xFF));
        }
        return builder.toString();
    }
}
