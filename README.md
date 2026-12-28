# 私有依赖授权组件使用指南

给私有 JAR 加上离线授权校验：客户拿到的依赖只有在许可证有效、产品匹配、机器 MAC 匹配时才能运行。保护范围是整个依赖，不需要配置方法。依赖只封装一次，所有项目共用，许可证按项目签发。

## 快速开始

```sh
./license.sh init                         # 首次：构建 + 密钥
./license.sh package                      # 按 license.conf 的清单封装并安装到本地仓库
./license.sh upload                       # 检查无误后上传私服
./license.sh issue xsszdn                 # 签发（交互问答）；再次执行可覆盖重签
./license.sh renew xsszdn 2028-12-31      # 续期
```

客户侧：改依赖版本号，把 `license.lic` 放到应用启动目录，照常 `java -jar application.jar`。

| 操作 | 命令 | 何时执行 |
| --- | --- | --- |
| 准备 | `init` | 首次使用，或本工程代码变更后；换项目、添加依赖时不需要；不覆盖已有密钥和配置 |
| 封装 | `package` | 首次使用、私有依赖升级，或增加要封装的依赖 |
| 上传私服 | `upload`，或 `package --deploy` | 检查封装结果后 |
| 签发 | `issue <项目>` | 首次签发，或改客户名称、MAC、产品范围后覆盖重签；须先封装 |
| 续期 | `renew <项目> <日期>` | 延长有效期 |
| 重新生成 | `renew <项目>` | 按 `request.properties` 原样重新生成 |

项目名只用作许可证目录名，不参与校验；只能用小写字母、数字和连字符，且以字母或数字开头。MAC、公钥相同且产品已授权时，一份许可证可以用于多个项目。

**环境**：macOS / Linux、JDK 8+、Maven 3.5+

**密钥库口令**：首次 `init` 生成密钥时由你设定（只输入一次，屏幕不显示），之后每次 `issue`、`renew` 都要输入。口令无法找回，丢失只能换密钥并重新封装全部依赖。

## 本机配置

首次 `init` 会从 [license.conf.example](license.conf.example) 生成 `license.conf`（不提交 git）。

| 配置 | 说明 |
| --- | --- |
| `LC_HOME` | V1/V2 公共数据根目录，位于代码仓库之外；V1 使用其中的 v1/ 子目录 |
| `MVN_SETTINGS`、`MVN_LOCAL_REPO` | 与 IDEA 保持一致；本地仓库不一定是 `~/.m2` |
| `PACKAGE_INPUTS` | 要封装的依赖清单，全局一份，取各项目所需依赖的合集 |
| `VERSION_SUFFIX` | 授权版版本后缀，不填时为 `-licensed-v1.1` |
| `DEPLOY_REPO_ID`、`DEPLOY_REPO_URL` | 上传私服时填写；ID 与 settings 中的 server id 一致，地址须为 hosted 仓库 |

```text
$LC_HOME/v1/
├── keys/                        # 所有项目共用，不要删除
│   ├── signing.p12              # 私钥，绝对不能外发，需与口令分开备份
│   └── license.pub              # 公钥，封装时写入 JAR，签发后用它核验
├── package/                     # 所有项目共用，封装成功后整体替换
│   ├── delivery/                # 授权 JAR 与 POM
│   └── license-reports/         # 检查报告，仅内部使用
└── licenses/xsszdn/             # 首次 issue 时创建
    ├── request.properties       # 授权申请，续签时复用
    ├── license.lic              # 当前许可证，发给客户
    └── history/                 # 历史许可证
```

## 封装

1. 在 `license.conf` 的 `PACKAGE_INPUTS` 中确认依赖坐标，每行一个。
2. 执行 `./license.sh package`。产品 ID 默认取 `artifactId`，版本号加 `VERSION_SUFFIX`，如 `v1.1.3-licensed-v1.1`。
3. 查看 `$LC_HOME/v1/package/license-reports/`，`skippedTypes` 中的接口和注解不受保护。

重新封装会直接覆盖本地仓库中的同名版本。私服拒绝覆盖，或其他机器已缓存旧内容时，见[私有依赖封装手册](docs/私有依赖封装手册.md)。

## 添加授权依赖

不需要重新 `init`：

1. 在 `PACKAGE_INPUTS` 中加一行坐标，执行 `./license.sh package`（其他机器要用时再 `upload`）。
2. 主程序中该依赖的版本号改为 `<原版本>-licensed-v1.1`。
3. 对用到它的项目执行 `./license.sh issue <项目>`，在产品一项填入包含新产品的完整列表，替换 `license.lic` 后重启。

漏做第 3 步时启动报 `LICENSE_PRODUCT_NOT_AUTHORIZED`。

## 签发与续签

```text
$ ./license.sh issue xsszdn
客户名称: 客户A
MAC 地址（逗号分隔）: 4C:EA:41:60:A0:DA
生效时间 [2026-12-28 00:00:00]:
到期时间 [2026-12-28 23:59:59]: 2027-12-31
产品 [csoft-common,csoft-logger]:
PKCS#12 口令:
```

时间可填 `yyyy-MM-dd` 或 `yyyy-MM-dd HH:mm:ss`。只填日期时，到期补 `23:59:59`，生效补 `00:00:00`；不填为当天。

续签只换 `license.lic`，不用重新封装，也不用更新私服。新许可证核验通过后才替换旧文件。

MAC 须填客户机器**实际联网的网卡**，有多个时都填上。同一项目部署在多台机器上时共用一份许可证。产品默认是清单中的全部依赖，只授权一部分时手动填写。

## 主程序接入

```xml
<dependency>
    <groupId>csoft.framework</groupId>
    <artifactId>csoft-common</artifactId>
    <version>v1.1.3-licensed-v1.1</version>
    <classifier>plain</classifier>
</dependency>
```

每个封装过的依赖都要改版本号，`license-core` 会自动传递引入。在执行过 `package` 的机器上，授权版已在 `MVN_LOCAL_REPO` 中；其他机器须先 `upload` 到私服。

许可证查找顺序：`-Dlicense.path` → 环境变量 `LICENSE_PATH` → 启动目录下的 `license.lic`。

日志出现“【启动授权校验流程】全部产品授权校验通过”即成功。

校验通过后，运行中到期不影响业务，下次重启时拒绝启动。替换许可证后须重启才生效。

距到期不足 30 天时，启动日志打印“【授权到期提醒】”警告和剩余天数；运行中到期时刻提示一次，此外每天检查一次，快到期或已到期时记录同样的警告，只记日志。

启动目录指运行 `java` 命令时所在的目录；IDEA 运行时默认是项目根目录。MAC 必须取**运行应用的那台机器**，部署到服务器时要按服务器的 MAC 另行签发。

## 详细手册

- [私有依赖封装手册](docs/私有依赖封装手册.md)
- [许可证签发手册](docs/许可证签发手册.md)
- [客户接入手册](docs/客户接入手册.md)
