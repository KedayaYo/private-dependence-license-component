package com.zdzy.licensed.generator;

import java.io.Console;
import java.io.PrintStream;

/**
 * 签发工具密码读取抽象，交互模式从控制台读取，测试可替换
 */
public interface PasswordReader {

    /**
     * 读取口令；返回 null 表示未提供
     */
    String readPassword(String prompt);

    /**
     * 默认控制台口令读取器
     */
    final class ConsolePasswordReader implements PasswordReader {
        private final PrintStream err;

        /**
         * 使用指定错误输出创建控制台读取器
         */
        public ConsolePasswordReader(PrintStream err) {
            this.err = err;
        }

        @Override
        public String readPassword(String prompt) {
            Console console = System.console();
            if (console != null) {
                char[] value = console.readPassword(prompt);
                return value == null ? null : new String(value);
            }
            err.println("未检测到交互式终端，请通过 --storepass 或注册测试读取器提供口令");
            return null;
        }
    }
}
