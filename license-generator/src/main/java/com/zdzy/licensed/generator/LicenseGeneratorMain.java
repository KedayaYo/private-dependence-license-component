package com.zdzy.licensed.generator;

import java.io.PrintStream;
import java.time.Clock;

/**
 * 许可证签发工具进程入口
 */
public final class LicenseGeneratorMain {

    private LicenseGeneratorMain() {
    }

    /**
     * 执行命令行并设置退出码
     */
    public static void main(String[] args) {
        PrintStream out = System.out;
        PrintStream err = System.err;
        LicenseCli cli = new LicenseCli(Clock.systemUTC(), out, err, new PasswordReader.ConsolePasswordReader(err));
        int code = cli.run(args);
        if (code != 0) {
            System.exit(code);
        }
    }
}
