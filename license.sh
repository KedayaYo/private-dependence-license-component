#!/usr/bin/env bash
# 私有依赖授权组件操作入口（macOS / Linux）。签名与封装逻辑由签发工具和 Maven 插件完成。
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
CONF="${LC_CONF:-$ROOT/license.conf}"
GENERATOR="$ROOT/license-generator/target/license-generator.jar"

usage() {
    cat <<'EOF'
用法:
  ./license.sh init                       首次：构建 + 密钥
  ./license.sh package [--deploy [--with-core]]
                                          封装并安装到本地仓库；--deploy 接着上传私服
  ./license.sh upload [--with-core]
                                          上传私服；--with-core 同时上传 license-core 与父 POM
  ./license.sh issue <项目>               签发（交互问答）并核验；已签发过则覆盖，回车保留原值
  ./license.sh renew <项目> [到期时间]    续期；不带时间则按申请文件重新生成
                                          时间为 yyyy-MM-dd 或 "yyyy-MM-dd HH:mm:ss"
EOF
}

die() {
    echo "错误: $*" >&2
    exit 1
}

load_conf() {
    [ -f "$CONF" ] || die "缺少 $CONF，请先执行 ./license.sh init"
    # shellcheck source=license.conf.example
    . "$CONF"
    KEYS="$LC_HOME/v1/keys"
    PACKAGE_DIR="$LC_HOME/v1/package"
    DELIVERY="$PACKAGE_DIR/delivery"
    LICENSES="$LC_HOME/v1/licenses"
    VERSION_SUFFIX="${VERSION_SUFFIX:--licensed-v1.1}"
}

# 项目名只用作许可证目录名，不参与校验；不允许大写，避免 macOS 目录混淆
check_project() {
    local allowed=abcdefghijklmnopqrstuvwxyz0123456789
    case "$1" in
        "" | [!$allowed]* | *[!$allowed-]*) die "项目名只能用小写字母、数字和连字符，且以字母或数字开头: $1" ;;
    esac
}

load_project() {
    check_project "$1"
    load_conf
    PROJECT_DIR="$LICENSES/$1"
}

run_mvn() {
    mvn ${MVN_SETTINGS:+-s "$MVN_SETTINGS"} ${MVN_LOCAL_REPO:+"-Dmaven.repo.local=$MVN_LOCAL_REPO"} "$@"
}

# 构建日志写入临时文件，成功即删，失败时显示错误行并保留
build() {
    local log
    log="$(mktemp "${TMPDIR:-/tmp}/license-build.XXXXXX")"
    if ! run_mvn "$@" > "$log" 2>&1; then
        local errors
        errors="$(sed -n '/To see the full stack trace/q;/\[ERROR\] ./p' "$log" | head -20)"
        echo "${errors:-$(tail -20 "$log")}" >&2
        die "构建失败，完整日志: $log"
    fi
    rm -f "$log"
}

# 关闭签发工具的过程日志，只保留结果与错误；标准输出不能重定向，否则无法读取口令
license_cli() {
    java -Djava.util.logging.config.file=/dev/null -jar "$GENERATOR" "$@"
}

cmd_init() {
    [ $# -eq 0 ] || die "init 不接受参数"
    if [ ! -f "$CONF" ]; then
        cp "$ROOT/license.conf.example" "$CONF"
        echo "已生成本机配置: $CONF"
    fi
    load_conf
    echo "构建中..."
    build -f "$ROOT/pom.xml" clean install
    mkdir -p "$KEYS" "$LICENSES"
    chmod 700 "$KEYS"
    if [ -f "$KEYS/signing.p12" ]; then
        echo "密钥已存在，保留: $KEYS/signing.p12"
    else
        license_cli keygen --keystore "$KEYS/signing.p12" --public-key "$KEYS/license.pub" --quiet
        echo "密钥已生成: $KEYS/signing.p12"
    fi
    echo "初始化完成。下一步: ./license.sh package"
}

# 对交付目录中的每个构件调用回调: <文件> <POM> <classifier> <packaging>
each_artifact() {
    local callback=$1 pom dir base jar name classifier
    for pom in "$DELIVERY"/*/*.pom; do
        dir="$(dirname "$pom")"
        case "$dir" in
            */license-core | */license-parent) [ "$WITH_CORE" = 1 ] || continue ;;
        esac
        base="$(basename "$pom" .pom)"
        if ! ls "$dir"/*.jar >/dev/null 2>&1; then
            "$callback" "$pom" "$pom" "" pom
            continue
        fi
        for jar in "$dir"/*.jar; do
            name="$(basename "$jar" .jar)"
            classifier="${name#"$base"}"
            "$callback" "$jar" "$pom" "${classifier#-}" jar
        done
    done
}

# 在交付目录中执行，避免当前目录的 pom.xml 干扰
install_artifact() {
    (cd "$DELIVERY" && run_mvn -q install:install-file \
        -Dfile="$1" -DpomFile="$2" -Dpackaging="$4" ${3:+"-Dclassifier=$3"})
    echo "已安装: ${1#"$DELIVERY"/}"
}

list_artifact() {
    echo "  ${1#"$DELIVERY"/}"
}

deploy_artifact() {
    local name="${1#"$DELIVERY"/}"
    if (cd "$DELIVERY" && run_mvn -q deploy:deploy-file \
        -Dfile="$1" -DpomFile="$2" -Dpackaging="$4" ${3:+"-Dclassifier=$3"} \
        -DrepositoryId="$DEPLOY_REPO_ID" -Durl="$DEPLOY_REPO_URL"); then
        UPLOADED="$UPLOADED  $name"$'\n'
    else
        FAILED="$FAILED  $name"$'\n'
    fi
}

cmd_package() {
    local deploy=0
    if [ "${1:-}" = "--deploy" ]; then
        deploy=1
        shift
    fi
    # 参数错误须在构建前拒绝；--deploy 之后只接受 --with-core
    case "$deploy:$*" in
        0: | 1: | 1:--with-core) ;;
        *) die "用法: ./license.sh package [--deploy [--with-core]]" ;;
    esac
    load_conf
    case "$VERSION_SUFFIX" in
        -licensed.[0-9]* | -licensed-v2.*) die "V1 仅接受 V1 版本后缀，请在 license.conf 中使用 -licensed-v1.1" ;;
    esac
    [ -f "$KEYS/license.pub" ] || die "缺少公钥 $KEYS/license.pub，请先执行 ./license.sh init"
    local inputs
    inputs="$(printf '%s' "${PACKAGE_INPUTS:-}" | tr -s ' \t\r\n,' '\n' \
        | awk 'NF { printf "%s%s", separator, $0; separator = "," }')"
    [ -n "$inputs" ] || die "请先在 $CONF 中填写 PACKAGE_INPUTS"
    # 插件成功后才替换交付物，封装失败时保留上次结果
    echo "封装中..."
    build -f "$ROOT/license-packaging/pom.xml" verify \
        "-Dlicense.inputs=$inputs" \
        "-Dlicense.versionSuffix=$VERSION_SUFFIX" \
        "-Dlicense.publicKey=$KEYS/license.pub" \
        "-Dlicense.packageDir=$PACKAGE_DIR"
    WITH_CORE=1
    each_artifact install_artifact
    if [ "$deploy" = 1 ]; then
        cmd_upload "$@"
    fi
}

cmd_upload() {
    WITH_CORE=0
    if [ "${1:-}" = "--with-core" ]; then
        WITH_CORE=1
        shift
    fi
    [ $# -eq 0 ] || die "用法: ./license.sh upload [--with-core]"
    load_conf
    [ -n "${DEPLOY_REPO_ID:-}" ] && [ -n "${DEPLOY_REPO_URL:-}" ] \
        || die "请先在 $CONF 中填写 DEPLOY_REPO_ID 和 DEPLOY_REPO_URL"
    [ -d "$DELIVERY" ] || die "没有交付物，请先执行 ./license.sh package"
    echo "目标仓库: $DEPLOY_REPO_ID $DEPLOY_REPO_URL"
    each_artifact list_artifact
    local answer=""
    read -r -p "确认上传以上构件? [y/N] " answer || true
    [ "$answer" = y ] || die "已取消上传"
    UPLOADED=""
    FAILED=""
    each_artifact deploy_artifact
    printf '上传成功:\n%s' "$UPLOADED"
    [ -z "$FAILED" ] || die "以下构件上传失败，处理后重新执行 upload:"$'\n'"$FAILED"
}

# 清理暂存文件；首次签发失败时一并删除空的项目目录
cleanup_staged() {
    rm -f "$PROJECT_DIR/.request.properties.new" "$PROJECT_DIR/.license.lic.new"
    rmdir "$PROJECT_DIR" 2>/dev/null || true
}

# 按暂存的申请文件签发并核验，通过后归档旧许可证并替换；失败时原文件不变
sign_and_replace() {
    local request="$PROJECT_DIR/.request.properties.new" staged="$PROJECT_DIR/.license.lic.new" report
    license_cli issue --request "$request" --keystore "$KEYS/signing.p12" --out "$staged" --force --quiet
    report="$(license_cli verify --public-key "$KEYS/license.pub" --file "$staged")"
    case "$report" in
        *timeStatus=EXPIRED*) die "到期时间早于当前时间，未签发新许可证" ;;
    esac
    if [ -f "$PROJECT_DIR/license.lic" ]; then
        mkdir -p "$PROJECT_DIR/history"
        cp "$PROJECT_DIR/license.lic" "$PROJECT_DIR/history/license-$(date +%Y%m%d%H%M%S)-$$.lic"
    fi
    mv "$staged" "$PROJECT_DIR/license.lic"
    mv "$request" "$PROJECT_DIR/request.properties"
    print_license "$report"
}

# 按核验结果输出许可证摘要，时间为本机时区
print_license() {
    local key value
    echo "签发成功: $PROJECT_DIR/license.lic"
    while IFS='=' read -r key value; do
        case "$key" in
            products) echo "  授权产品: $value" ;;
            macAddresses) echo "  绑定 MAC: $value" ;;
            notBefore) echo "  生效时间: $value" ;;
            expiresAt) echo "  到期时间: $value" ;;
        esac
    done <<< "$1"
}

# 只填日期时补全默认时刻，完整的 yyyy-MM-dd HH:mm:ss 原样保留: <名称> <输入> <默认时刻>
full_time() {
    case "$2" in
        [0-9][0-9][0-9][0-9]-[0-9][0-9]-[0-9][0-9]) echo "$2 $3" ;;
        [0-9][0-9][0-9][0-9]-[0-9][0-9]-[0-9][0-9]" "[0-9][0-9]:[0-9][0-9]:[0-9][0-9]) echo "$2" ;;
        *) die "$1格式应为 yyyy-MM-dd 或 yyyy-MM-dd HH:mm:ss: $2" ;;
    esac
}

# 读取项目现有申请文件中的字段，未签发过时为空: <键>
previous() {
    [ -f "$PROJECT_DIR/request.properties" ] || return 0
    sed -n "s/^[[:space:]]*$1[[:space:]]*[=:][[:space:]]*//p" "$PROJECT_DIR/request.properties" | tail -1
}

cmd_issue() {
    [ $# -eq 1 ] || die "用法: ./license.sh issue <项目>"
    load_project "$1"
    local products="" report customer="" macs="" expires="" input="" start="" today
    for report in "$PACKAGE_DIR"/license-reports/*-license-report.json; do
        [ -f "$report" ] || continue
        products="${products:+$products,}$(basename "$report" -license-report.json)"
    done
    [ -n "$products" ] || die "尚未封装，请先执行: ./license.sh package"
    today="$(date +%F)"
    # 重新签发时以上次的值作为默认值
    local old_customer old_macs old_expires old_products old_start
    old_customer="$(previous customer)"
    old_macs="$(previous macAddresses)"
    old_expires="$(previous expiresAt)"
    old_products="$(previous products)"
    old_start="$(previous notBefore)"
    if [ -f "$PROJECT_DIR/request.properties" ]; then
        echo "项目已签发过，本次覆盖原许可证（旧文件移入 history/），回车保留原值"
        echo "可授权产品: $products"
    fi

    read -r -p "客户名称${old_customer:+ [$old_customer]}: " customer
    read -r -p "MAC 地址（逗号分隔）${old_macs:+ [$old_macs]}: " macs
    read -r -p "生效时间 [${old_start:-$today 00:00:00}]: " start
    if [ -n "$start" ]; then
        start="$(full_time "生效时间" "$start" 00:00:00)"
    else
        start="${old_start:-$today 00:00:00}"
    fi
    read -r -p "到期时间 [${old_expires:-$today 23:59:59}]: " expires
    if [ -n "$expires" ]; then
        expires="$(full_time "到期时间" "$expires" 23:59:59)"
    else
        expires="${old_expires:-$today 23:59:59}"
    fi
    read -r -p "产品 [${old_products:-$products}]: " input

    trap cleanup_staged EXIT
    mkdir -p "$PROJECT_DIR"
    printf 'customer=%s\nproducts=%s\nmacAddresses=%s\nnotBefore=%s\nexpiresAt=%s\n' \
        "${customer:-$old_customer}" "${input:-${old_products:-$products}}" "${macs:-$old_macs}" "$start" "$expires" \
        > "$PROJECT_DIR/.request.properties.new"
    sign_and_replace
}

cmd_renew() {
    [ $# -eq 1 ] || [ $# -eq 2 ] || die "用法: ./license.sh renew <项目> [到期时间]"
    load_project "$1"
    local current="$PROJECT_DIR/request.properties" expires="${2:-}"
    [ -f "$current" ] || die "项目尚未签发，请先执行: ./license.sh issue $1"
    trap cleanup_staged EXIT
    if [ -z "$expires" ]; then
        cp "$current" "$PROJECT_DIR/.request.properties.new"
    else
        expires="$(full_time "到期时间" "$expires" 23:59:59)"
        {
            grep -v '^[[:space:]]*expiresAt[[:space:]]*[=:]' "$current" || true
            echo "expiresAt=$expires"
        } > "$PROJECT_DIR/.request.properties.new"
    fi
    sign_and_replace
}

command="${1:-}"
[ $# -eq 0 ] || shift
case "$command" in
    init) cmd_init "$@" ;;
    package) cmd_package "$@" ;;
    upload) cmd_upload "$@" ;;
    issue) cmd_issue "$@" ;;
    renew) cmd_renew "$@" ;;
    -h | --help | help) usage ;;
    *)
        usage >&2
        exit 1
        ;;
esac
