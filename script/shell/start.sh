#!/bin/bash
#
# 启凌智搭 后端启动脚本 —— L0 形态：裸机 java -jar + 环境变量
#
# 用法：
#   script/shell/start.sh                 前台启动（Ctrl-C / SIGTERM 走优雅停机）
#   script/shell/start.sh --check         只跑启动前检查，不启动
#   script/shell/start.sh --print-env     只打印环境变量清单与「已设置/未设置」，不启动
#   script/shell/start.sh --help
#
# 🔴 本脚本刻意【前台运行，并用 exec 启动 java】：
#    exec 让 JVM 顶替掉 shell 进程本身，于是 systemd / docker / kill 发来的 SIGTERM
#    直接落到 JVM 上，application.yaml 里的 server.shutdown: graceful（L0-5）才有机会生效。
#    若写成 `java ... &` 再 `wait`，SIGTERM 只打到 shell，而 shell 默认不把信号转给子进程，
#    JVM 等到的是宽限期后的 SIGKILL —— 优雅停机就成了白配的。
#    要后台跑，请从【外面】包：systemd（Restart=always）、`nohup ... &`、docker run -d。
#    别在这个脚本里包。Jenkins 那套「备份 + 后台启动 + 健康检查」走同目录的 deploy.sh。
#
# ⚠️ 口令类的值一律不回显，--print-env 只报「已设置 / 未设置」：
#    这个脚本的输出会被 CI 日志、systemd journal、终端录屏原样收走。
#
# 行尾必须是 LF。仓库开着 core.autocrlf=true 且原先没有 .gitattributes，
# Windows 检出会把 *.sh 变成 CRLF，bash 会以 `$'\r': command not found` 报一堆莫名其妙的错。
# 已随本脚本补上 .gitattributes 的 `*.sh text eol=lf`。

set -euo pipefail

SELF_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
REPO_ROOT=$(cd "$SELF_DIR/../.." && pwd)

# 本脚本会读到的全部环境变量。集中列一份有两个用途：
#   ① 下面那次快照照着它遍历；
#   ② print_env_status 也照着它遍历 —— 免得同一批名字在两处各写一遍、改一处忘另一处。
# ⚠️ 新增一个可覆盖的变量时，记得加进来，否则它在 --check 的状态区里不会出现。
WATCHED_VARS=(
    PROFILES_ACTIVE JAR_PATH JAVA_BIN JAVA_OPTS LOADER_PATH SERVER_PORT MANAGEMENT_SERVER_PORT
    MYSQL_URL MYSQL_USERNAME MYSQL_PASSWORD
    REDIS_HOST REDIS_PORT REDIS_DATABASE REDIS_PASSWORD
    DRUID_STAT_VIEW_ENABLED DRUID_STAT_VIEW_ALLOW DRUID_STAT_VIEW_USERNAME DRUID_STAT_VIEW_PASSWORD
    AGENT_DOC_ROOT_PATH LOGGING_FILE_NAME QLZG_MODULES
)

# 🔴 快照必须在下面那批 `VAR=${VAR:-默认值}` 之前做。顺序反了的话，print_env_status
#    会把脚本自己的默认值报成「调用方给的」—— 这两件事含义完全不同：
#    一个是覆盖了 yaml，一个是没覆盖。
# 🔴 用纯 bash 的 ${!name+x} 逐个探测，【不要】改成解析 `env -0` 或 `env` 的输出。
#    实测过：本机 PATH 上 ~/.local/bin/env 顶掉了 /usr/bin/env，且它对 `-0`、`-print0`
#    乃至无参数调用一律输出 0 字节、退出码 0 —— 于是 ORIG_ENV 恒为空、was_set 恒为假，
#    `MYSQL_PASSWORD=x start.sh --check` 会把配得好好的口令报成「未设置」并 exit 1。
#    更坏的是它【静默】：没有报错，只是判定全错。凡是「脚本自己的判定」都不该依赖外部命令。
declare -A ORIG_ENV=()
for _v in "${WATCHED_VARS[@]}"; do
    # 用 if 而不是 `[ ... ] && ORIG_ENV[...]=1`：后者在条件为假时整条语句返回非零，
    # 而它是循环体的最后一句，会把非零状态带出 for，在 set -e 下直接终止脚本。
    if [ -n "${!_v+x}" ]; then
        ORIG_ENV["$_v"]=1
    fi
done
unset _v
was_set() { [ -n "${ORIG_ENV[$1]:-}" ]; }

SERVER_NAME=enlev-server
PROFILES_ACTIVE=${PROFILES_ACTIVE:-prod}
JAR_PATH=${JAR_PATH:-$REPO_ROOT/enlev-server/target/$SERVER_NAME.jar}
JAVA_BIN=${JAVA_BIN:-java}
# JVM 参数。用 JAVA_OPTS 覆盖（与 Dockerfile 里同名变量保持一致，便于两边互抄）
JAVA_OPTS=${JAVA_OPTS:--Xms512m -Xmx512m -XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=./heapError}
# 外置依赖目录，L0 的第二种交付形态（`jar` + 外置 `lib/`，方案 §13.7.6 / 验收判据 D12 ④）。
# 🔴 无条件传，是安全的：`loader.path` 只有 PropertiesLauncher 会读，而默认那个单文件胖 jar
#    用的是 JarLauncher —— 对它这个属性就是个没人看的字符串，行为一个字都不变。
#    用 `-Pthin-jar` 构建出来的瘦 jar 才靠它找依赖（见 enlev-server/pom.xml 里那段 profile 注释）。
# ⚠️ 默认值锚在 jar 所在目录，不是当前工作目录：loader.path 是 JVM 按【cwd】解析的，
#    而在仓库根跑 start.sh 时 cwd 与 jar 不同目录，写成裸 `lib` 会指向一个不存在的 ./lib。
LOADER_PATH=${LOADER_PATH:-$(dirname "$JAR_PATH")/lib}
# 只用于把「健康检查该打哪个端口」讲清楚；真正的取值在 application-prod.yaml 的 management.server.port。
# 二者能对上是因为 Spring Boot 的宽松绑定：环境变量 MANAGEMENT_SERVER_PORT 天然覆盖该配置项。
MANAGEMENT_SERVER_PORT=${MANAGEMENT_SERVER_PORT:-48081}

# ---------------------------------------------------------------- 输出

if [ -t 1 ]; then
    C_RED=$'\033[31m'; C_YELLOW=$'\033[33m'; C_GREEN=$'\033[32m'; C_DIM=$'\033[2m'; C_OFF=$'\033[0m'
else
    C_RED=''; C_YELLOW=''; C_GREEN=''; C_DIM=''; C_OFF=''
fi

info() { echo "${C_DIM}[start]${C_OFF} $*"; }
ok()   { echo "${C_GREEN}[ ok ]${C_OFF} $*"; }
warn() { echo "${C_YELLOW}[warn]${C_OFF} $*"; WARN_COUNT=$((WARN_COUNT + 1)); }
die()  { echo "${C_RED}[fail]${C_OFF} $*" >&2; exit 1; }

WARN_COUNT=0
FAIL_COUNT=0
fail() { echo "${C_RED}[fail]${C_OFF} $*" >&2; FAIL_COUNT=$((FAIL_COUNT + 1)); }

# ---------------------------------------------------------------- 帮助

usage() {
    # 直接把文件开头那段注释块当帮助打出来，省得注释与 --help 各写一份、改一处忘另一处。
    # NR==1 跳过 shebang；遇到第一个非 # 行就停（注释块之后是空行）。
    awk 'NR == 1 { next } /^#/ { sub(/^# ?/, ""); print; next } { exit }' "${BASH_SOURCE[0]}"
}

# ---------------------------------------------------------------- 环境变量清单

# 必填（prod）：application-prod.yaml 里写成 ${XXX} 不带默认值的那几个。
# 🔴 「不给默认值就会启动失败」这句直觉【是错的】，实测过：@ConfigurationProperties 走 Binder，
#    Binder 的占位符解析是宽松的，解析不出来不报错，而是把 ${MYSQL_PASSWORD} 原样当口令送去 MySQL，
#    报出来的是 Access denied for user 'root'@'localhost' (using password: YES) ——
#    排查方向会整个跑到 MySQL 授权上去。真正让它响亮失败的是
#    RequiredConfigEnvironmentPostProcessor（enlev-server 里），本脚本的这道检查是它的【前置】：
#    在 java 起来之前就把话说清楚，省掉 30 秒启动 + 一段误导性的栈。
# 🔴 这里原先还有 ADMIN_SERVER_PASSWORD，已删：SBA 的两个 starter 都是 <optional>true</optional>，
#    optional 依赖不传递，没进 fat jar，那整块 spring.boot.admin.* 配置是死的（/admin/** 一律 401）。
#    判据与「真要启用该怎么做」见 application-prod.yaml 里 SBA 原位置的注释。
MANDATORY_PROD=(MYSQL_PASSWORD REDIS_PASSWORD)

# 选填但有后果的。逐条给出「不设会怎样」，因为不设的后果分散在三个模块里，光看 yaml 看不出来。
print_env() {
    cat <<'EOF'
必填（PROFILES_ACTIVE=prod 时；缺失则启动直接失败，不会退回默认值）
  MYSQL_PASSWORD          MySQL 口令。application-prod.yaml 刻意不给默认值。
                          ⚠️ master 与 slave 两个数据源共用它（slave 是「模拟从库」）。
  REDIS_PASSWORD          Redis 口令。同样刻意不给默认值。
                          内网确实没设口令的 Redis，就显式给 REDIS_PASSWORD=（空值）——
                          那是个有意识的决定，而不是「忘了配」。

已作废（别再配，配了也没人读）
  ADMIN_SERVER_PASSWORD   Spring Boot Admin 的口令。SBA 的两个 starter 都是
  ADMIN_SERVER_USERNAME   <optional>true</optional>，optional 依赖不传递，压根没进 fat jar，
                          /admin/** 落回主 token 链一律 401，没有登录页。判据见
                          application-prod.yaml 里 spring.boot.admin 原位置的注释。

选填（有默认值，但默认值在 prod 下往往不是你想要的）
  ⚠️ 下面这些【不需要 yaml 里写占位符】就能被环境变量覆盖，机制与上面那组完全不同：
     Spring Boot 的环境变量属性源优先级高于 application-{profile}.yaml，加上 relaxed binding
     会把 MANAGEMENT_SERVER_PORT 映射到 management.server.port。所以别为了「让它可覆盖」
     跑去 yaml 里补 ${MANAGEMENT_SERVER_PORT:48081} —— 那是重复的一层，只会多一处能写错的地方。
  PROFILES_ACTIVE         默认 prod。可选 local / dev / prod，或 prod,filelog（见下）。
  MYSQL_URL               默认指向 127.0.0.1:3306/ainb-professional-init。
                          ⚠️ 本地库名是 ainb-professional-init（212 张表），不是上游的
                          ruoyi-vue-pro；导错 dump 的表现是「表不存在」，不是「连不上」。
  MYSQL_USERNAME          默认 root。
  REDIS_HOST/PORT/DATABASE 默认 127.0.0.1 / 6379 / 0。
  MANAGEMENT_SERVER_PORT  默认 48081（L0-6：actuator 单独占一个端口，脱离主端口的
                          Spring Security 过滤器链）。健康检查打这里，且不鉴权。
                          ⚠️ 端点上只有 health 与 info：prometheus 没进 jar
                          （micrometer-registry-prometheus 在 monitor starter 里是 optional），
                          抓它会拿到 code=404 的响应体 —— 而 HTTP 状态码仍是 200。
  SERVER_PORT             默认 48080，业务端口。
  JAVA_OPTS               默认 -Xms512m -Xmx512m + OOM 时 dump。
  JAR_PATH                默认 enlev-server/target/enlev-server.jar。
  LOADER_PATH             默认 <jar 所在目录>/lib，即 -Dloader.path 的值。
                          🔴 默认的胖 jar 用 JarLauncher，它【不读】这个属性，所以对胖 jar 是 no-op；
                          只有 mvn -Pthin-jar 构建出的「瘦 jar + 外置 lib/」（方案 §13.7.6 / D12 ④）
                          才靠它找依赖 —— 那种形态下升级只需重传 lib/ 里变化的那一个模块 jar。
                          ⚠️ 瘦 jar 而 lib/ 不在那儿：启动即 ClassNotFoundException，不会静默。
  JAVA_BIN                默认 PATH 上的 java。多 JDK 共存时用它指到 17。

  DRUID_STAT_VIEW_ENABLED 默认 false（prod）。Druid 监控台 /druid/* 的总开关。
                          🔴 它的防护【只在 yaml 里，不在 Spring Security 里】：
                          enlev-module-infra 的 SecurityConfiguration 那句 /druid/** permitAll
                          是必须的，真正的门禁是这里的 enabled / allow / login-password。
  DRUID_STAT_VIEW_ALLOW   prod 默认空 = 允许所有来源访问。要开 enabled 就必须同时收紧这里。
  DRUID_STAT_VIEW_USERNAME / _PASSWORD  控制台口令。开了 enabled 而不设口令 = 公开监控台。

  AGENT_DOC_ROOT_PATH     AI 助手语料（doc.enlev.cn 的 md 源）根目录。
                          prod / dev 默认空：不设不会启动失败，但第一次调用语料同步接口时
                          抛 AGENT_DOC_ROOT_PATH_MISSING。🔴 只给环境变量，别改 yaml。
                          （local 的默认值是 C:/code/xpy-blog/docs，是本机开发路径。）

  LOGGING_FILE_NAME       日志文件全路径。🔴 只有 local 与 filelog 两个 profile 会真的
                          拿它去建 FILE appender（K6）。prod 默认只写 stdout，
                          想要滚动日志文件就 PROFILES_ACTIVE=prod,filelog。

  QLZG_MODULES            启凌智估这个部署是什么【形态】（方案 §2.6.1）。
                          默认 STANDARD = core,ai,template,calc,case,review，就是 MVP 的交付物。
                          另三个预设：REPORT_ONLY（AI 报告生成器，core,ai,template）、
                          REPORT_SIGN（I30 才可交付）、FULL（I31 才可交付）；
                          也可以直接写模块码，或预设之外的自定义组合（core,ai,template,case）。
                          🔴 别手打这个变量：用同目录的 qlzg-form.sh，它会把形态名翻译过来、
                          并念一遍该形态的交付前置事项（退化形态要跑增量脚本 30 写留痕行、
                          archive 缺席时第 29 条的档案义务要进合同，等等）。
                          ⚠️ 拼错名字【不会】退化成「全都装上」，启动期就抛（QlzgModuleAssembly）。
                          ⚠️ 改了要重启 —— §2.6.7 第 3 条刻意不做运行时动态切换形态。

  *_API_KEY / *_BASE_URL  各家大模型的密钥（OPENAI / DASHSCOPE / DEEPSEEK / ZHIPU / ...）。
                          默认值都是 sk-xxxx 占位符，不设不会启动失败，
                          但对应的模型一调用就报错。按实际用到的那几家配即可。
EOF
}

print_env_status() {
    local v
    echo
    info "当前环境变量取值状态（口令只显示是否已设置，不显示值）"
    # 🔴 这一段只【陈述】，不计入 FAIL_COUNT —— 判定与计数是 check_secrets 的活儿。
    #    原先这里也调 fail()，同一件事被数了两遍，最后报「6 项」而实际只有 3 项。
    # 🔴 只遍历 WATCHED_VARS 这一份名单。原先是三个循环各写一遍变量名（必填的、可选的、
    #    Druid 口令的），漏写一个就少报一行，而少报一行是看不出来的。
    local masked
    for v in "${WATCHED_VARS[@]}"; do
        # 口令类只显示「设没设」，不显示值：这段输出会被原样贴进 issue 与群聊。
        case "$v" in
            MYSQL_PASSWORD|REDIS_PASSWORD|DRUID_STAT_VIEW_USERNAME|DRUID_STAT_VIEW_PASSWORD)
                masked=1 ;;
            *)
                masked=0 ;;
        esac
        if was_set "$v"; then
            # 与 check_secrets 同一套判据：看「调用方给没给」，不看「值空不空」。
            # 两处必须一致，否则会出现「状态区说未设置、检查却放过」这种自相矛盾的输出。
            if [ "$masked" = 1 ]; then
                if [ -n "${!v:-}" ]; then ok "$v = <已设置>"; else ok "$v = <已显式设为空值>"; fi
            else
                info "$v = ${!v:-} ${C_DIM}(调用方给的，已覆盖 yaml 默认值)${C_OFF}"
            fi
        elif [ "$v" = "DRUID_STAT_VIEW_USERNAME" ] || [ "$v" = "DRUID_STAT_VIEW_PASSWORD" ]; then
            # 这两个只在 DRUID_STAT_VIEW_ENABLED=true 时才需要，而 prod 默认是 false。
            # 用红色 [ -- ] 报「未设置」会在正常配置下制造两条看着像故障的输出 ——
            # 真要开监控台而没给口令，check_secrets 已经会 fail，不需要这里再喊一遍。
            info "$v ${C_DIM}<未设置；只在 DRUID_STAT_VIEW_ENABLED=true 时才需要>${C_OFF}"
        elif [ "$masked" = 1 ]; then
            echo "${C_RED}[ -- ]${C_OFF} $v 未设置"
        elif [ -n "${!v:-}" ]; then
            info "$v = ${!v} ${C_DIM}(本脚本的默认值)${C_OFF}"
        else
            info "$v ${C_DIM}<未设置，走 yaml 默认值>${C_OFF}"
        fi
    done
    echo
}

# ---------------------------------------------------------------- 启动前检查

check_java() {
    if ! command -v "$JAVA_BIN" >/dev/null 2>&1; then
        fail "找不到 java（JAVA_BIN=$JAVA_BIN）。装 JDK 17，或用 JAVA_BIN 指到具体的 java 可执行文件。"
        return
    fi

    # `java -version` 把版本打到 stderr，这是历史遗留，别改成 stdout 去接。
    local raw major
    raw=$("$JAVA_BIN" -version 2>&1 | head -n 1)
    # 兼容两种格式：version "17.0.9" 与 version "1.8.0_292"
    local ver
    ver=$(echo "$raw" | sed -n 's/.*version "\([^"]*\)".*/\1/p')
    if [ -z "$ver" ]; then
        warn "解析不出版本号（$raw），跳过版本检查。"
        return
    fi
    case "$ver" in
        1.*) major=${ver#1.}; major=${major%%.*} ;;   # 1.8 -> 8
        *)   major=${ver%%.*} ;;                        # 17.0.9 -> 17
    esac

    # 🔴 下限是 17：pom.xml 的 <java.version>17</java.version>，字节码 major 61，
    #    低于 17 直接 UnsupportedClassVersionError。
    if [ "$major" -lt 17 ]; then
        fail "Java $ver 太低，需要 17 及以上（L0-2）。"
    # ⚠️ 高于 17 只警告、不拦：能跑，但 21+ 的模块封装更严，
    #    Flowable / MyBatis / Kryo 这类靠反射进 JDK 内部的东西可能抛 InaccessibleObjectException。
    #    Dockerfile 已随 L0-2 从 21-jre 改回 17-jre，就是为了不碰这个不确定性。
    elif [ "$major" -gt 17 ]; then
        warn "Java $ver 高于 pom 里声明的 17。能启动，但反射类库（Flowable / MyBatis / Kryo）在 21+ 上可能抛 InaccessibleObjectException。生产建议用 17。"
    else
        ok "Java $ver"
    fi
}

check_jar() {
    if [ -f "$JAR_PATH" ]; then
        ok "jar：$JAR_PATH"
    else
        fail "找不到 jar：$JAR_PATH
       先在仓库根跑：mvn clean package -DskipTests
       或用 JAR_PATH 指到已有的 jar。"
    fi
}

check_profile() {
    case ",$PROFILES_ACTIVE," in
        *,local,*|*,dev,*|*,prod,*|*,filelog,*) ;;
        *) warn "PROFILES_ACTIVE=$PROFILES_ACTIVE 不是 local / dev / prod / filelog 的组合。
       enlev-server/src/main/resources 下只有 application-{local,dev,prod}.yaml，
       名字写错的表现是「连不上库」而不是「profile 不存在」，很难查。" ;;
    esac
}

check_secrets() {
    local v
    case ",$PROFILES_ACTIVE," in
        *,prod,*)
            for v in "${MANDATORY_PROD[@]}"; do
                # 🔴 判据是「调用方到底有没有给这个变量」（was_set），不是「值非空」。
                #    这才与 Spring 解析 ${XXX} 的语义对齐：环境变量存在但为空时，占位符
                #    照样解析成功、解析结果就是空串，RequiredConfigEnvironmentPostProcessor
                #    同样不拦。用 [ -n ] 会把「显式给了空值」误判成「忘了配」，
                #    而 REDIS_PASSWORD=（空值）恰恰是内网无口令 Redis 的【正规配法】——
                #    判据见 application-prod.yaml 与 EnlevRedisAutoConfiguration#blankRedisPasswordCustomizer。
                #    原先这里写的就是 [ -n ]，实测 `REDIS_PASSWORD= start.sh --check` 被拦下，
                #    与 --print-env 里承诺的「显式给空值即可」自相矛盾。
                # shellcheck disable=SC2016  # 这里就是要字面量 ${XXX}，不是让 shell 展开
                was_set "$v" || fail "$v 未设置。application-prod.yaml 里它是 \${$v}（刻意不给默认值）。
       不设也不会报「配置缺失」：Binder 的占位符解析是宽松的，字面量 \${$v} 会被当成口令送出去，
       MySQL 回一句 Access denied ... (using password: YES) —— 所以这里提前拦掉。
       本机开发不想配口令，请改用 PROFILES_ACTIVE=local。"
            done
            # 空值放行，但 MySQL 的空口令单独提一句：Redis 无口令是常见的内网形态，
            # MySQL 无口令几乎总是配错了（少打了一个值、或 export 时引号写错吞掉了内容）。
            if was_set MYSQL_PASSWORD && [ -z "${MYSQL_PASSWORD}" ]; then
                warn "MYSQL_PASSWORD 是空值。空值能通过校验（占位符确实解析成功了），但生产 MySQL 用空口令几乎总是配错。确认是无口令实例就忽略这条。"
            fi
            ;;
        *)
            info "PROFILES_ACTIVE=$PROFILES_ACTIVE，不强制校验口令（只有 prod 的 yaml 把它们写成无默认值）。"
            ;;
    esac

    # Druid：开了监控台却没口令 / 没收白名单，等于把 SQL 明细公开。
    # 提交 3315ae157d 之前三个 profile 全是无口令公开的，实测 /druid/sql.json 直接返回 194 KB 已执行 SQL。
    if [ "${DRUID_STAT_VIEW_ENABLED:-false}" = "true" ]; then
        [ -n "${DRUID_STAT_VIEW_PASSWORD:-}" ] || fail "DRUID_STAT_VIEW_ENABLED=true 但 DRUID_STAT_VIEW_PASSWORD 为空 —— 那是个无口令的公开监控台。"
        [ -n "${DRUID_STAT_VIEW_ALLOW:-}" ]    || warn "DRUID_STAT_VIEW_ENABLED=true 但 DRUID_STAT_VIEW_ALLOW 为空（prod 默认空 = 允许所有来源）。建议收成运维网段。"
    fi

    # 语料根目录：不设不影响启动，但第一次调同步接口就抛，容易被当成「同步功能坏了」。
    if [ -z "${AGENT_DOC_ROOT_PATH:-}" ]; then
        case ",$PROFILES_ACTIVE," in
            *,prod,*|*,dev,*)
                warn "AGENT_DOC_ROOT_PATH 未设置（prod / dev 的默认值是空）。不影响启动，但第一次调用语料同步接口会抛 AGENT_DOC_ROOT_PATH_MISSING。"
                ;;
        esac
    fi

    # K6：prod 想要日志文件必须显式加 filelog，否则只写 stdout。
    case ",$PROFILES_ACTIVE," in
        *,prod,*)
            case ",$PROFILES_ACTIVE," in
                *,filelog,*) info "prod + filelog：日志会同时写 stdout 与 $LOGGING_FILE_NAME" ;;
                *) info "prod：日志只写 stdout（K6）。要滚动日志文件请 PROFILES_ACTIVE=prod,filelog。
       ⚠️ 直接 nohup 前台跑而不加 filelog，stdout 会被无上限地攒进 nohup.out。" ;;
            esac
            ;;
    esac
}

# 启凌智估这个部署是什么【形态】（方案 §2.6.1）。
# 🔴 这里只【陈述】，不判定合法性：判据在 QlzgModuleAssembly（它手里有模块清单、
#    core / template 两个不可关模块、以及 calc→case / review→calc 两条硬依赖的传递闭包），
#    本脚本【刻意不复制】那份判据 —— 复制就有第二份会漂开的事实，
#    而漂开的表现是「start.sh --check 说这个形态没问题，启动期抛出一段横幅」。
# 提前打一行的理由与 check_secrets 相同：私有化现场排障时，
# 运维手上往往只有这一段启动前检查的截图，而「这台机器装没装机器复核」
# 是「复核为什么没跑」这类问题的第一个分叉口。
check_qlzg_form() {
    if was_set QLZG_MODULES; then
        info "启凌智估形态：QLZG_MODULES=${QLZG_MODULES}"
    else
        info "启凌智估形态：QLZG_MODULES 未设置，走 application.yaml 的默认值 STANDARD（MVP 的交付形态）。"
    fi
    info "  四种预设、模块清单与各自的交付前置事项：script/shell/qlzg-form.sh --list"
}

preflight() {
    echo
    info "启动前检查：PROFILES_ACTIVE=$PROFILES_ACTIVE"
    check_java
    check_jar
    check_profile
    check_secrets
    check_qlzg_form
    print_env_status
    if [ "$FAIL_COUNT" -gt 0 ]; then
        echo
        die "启动前检查未通过（$FAIL_COUNT 项）。"
    fi
    if [ "$WARN_COUNT" -gt 0 ]; then
        warn "共 $WARN_COUNT 条警告，请确认它们都是有意的。"
    else
        ok "启动前检查通过，无警告。"
    fi
    echo
}

# ---------------------------------------------------------------- main

case "${1:-}" in
    --help|-h)
        usage
        exit 0
        ;;
    --print-env)
        print_env
        exit 0
        ;;
    --check)
        preflight
        exit 0
        ;;
    "")
        ;;
    *)
        die "未知参数：$1（可用：--check / --print-env / --help）"
        ;;
esac

preflight

# shellcheck disable=SC2086  # JAVA_OPTS 就是要被拆成多个参数
exec "$JAVA_BIN" $JAVA_OPTS \
    -Dloader.path="$LOADER_PATH" \
    -jar "$JAR_PATH" \
    --spring.profiles.active="$PROFILES_ACTIVE"
