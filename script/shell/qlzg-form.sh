#!/bin/bash
#
# 启凌智估 四种交付形态的部署脚本 —— 方案 §2.6.1 那张表 + §2.6.5 交付物表第 ② 行
#
# 用法：
#   script/shell/qlzg-form.sh --list                        列出四种形态、模块清单与交付前置事项
#   script/shell/qlzg-form.sh --check REPORT_ONLY           只跑启动前检查（含形态自检），不启动
#   script/shell/qlzg-form.sh REPORT_ONLY                   以该形态前台启动（exec 到 start.sh）
#   script/shell/qlzg-form.sh --modules core,ai,template,case   预设之外的自定义组合（§2.6.1 明文允许）
#   script/shell/qlzg-form.sh --help
#
# 它做的事只有两件：把形态名翻译成 QLZG_MODULES 环境变量，以及把这个形态的
# 「交付前置事项」念一遍（哪些是必做、哪些是合同义务、哪些在 MVP 期还是空壳）。
# 之后 exec 同目录的 start.sh —— L0 形态：裸机 java -jar + 环境变量。
#
# ---------------------------------------------------------------------------
# 为什么这个脚本这么薄：§2.6.5 说的「部署初始化」是四件事，只有一件在 SQL 里
# ---------------------------------------------------------------------------
#   ① 写 qlzg_review_waiver 那一行（D17 ②）
#      在 sql/mysql/update/2026-11-05-qlzg-30-degraded-form-init.sql。
#      本脚本只负责在退化形态下提醒你去跑它，并检查你有没有把 @implementer_user_id 改掉。
#   ② 关菜单
#      不在 SQL 里，在运行时的菜单可见性 SPI 里（MenuVisibilityChecker +
#      QlzgMenuVisibilityCustomizer）。用 DELETE / UPDATE system_menu 关菜单是一次
#      不可逆的写操作，而形态是【配置】：客户从 REPORT_ONLY 升到 STANDARD 时，
#      靠 SQL 关掉的菜单要靠人记住当初删了哪些行 —— system_menu 有 97 行种子，
#      记错一行就是一个「升级之后菜单还是少一块」的现场，且全程没有报错。
#      运行时过滤是可逆的：改配置 + 重启，菜单自己回来。
#   ③ 只留 4 个页面
#      同 ②，前端按 GET /qlzg/module/current 的返回渲染。那是配置的形状，不是数据的形状。
#   ④ 精简 schema（D17 ③「关掉的模块不在数据库里留半张表」）
#      表清单的【唯一权威】是 QlzgModuleEnum#tablesOf(Set)。本脚本【一个表名都不写】，
#      理由与脚本 30 里那条完全相同：复制就有第二份会漂开的事实，而漂开的表现是
#      「部署文档说要建 24 张、代码认为该建 26 张」，少的那两张在客户现场报「表不存在」。
#      要生成精简 schema，从运行中的实例读 QlzgModuleProperties#tables()。
#
# ---------------------------------------------------------------------------
# 下面那两组常量是【机器可读】的，不是注释
# ---------------------------------------------------------------------------
# ModuleAssemblyDisciplineTest（测试 #31）的判据⑤会把它们与 QlzgModulePresets /
# QlzgModuleEnum 逐个比对，并且断言「本脚本声称是空壳的模块，源码里真的一个门控 Bean 都没有」。
# 所以这里的重复是【被看守的】重复：改一边忘了另一边，测试会红，不会静默漂开。
# 反过来说，别为了「消除重复」把这些值删掉 —— 那样脚本就只能把形态名原样透传，
# 而 --list 与那四条前置事项也就无从说起。

set -euo pipefail

SELF_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
START_SH="$SELF_DIR/start.sh"

# ---- 四种形态预设（§2.6.1 那张表，行序也照它：FULL / STANDARD / REPORT_ONLY / REPORT_SIGN）----
FORM_NAMES=(FULL STANDARD REPORT_ONLY REPORT_SIGN)

FORM_FULL_MODULES="core,ai,template,calc,case,review,workflow,sign,archive"
FORM_STANDARD_MODULES="core,ai,template,calc,case,review"
FORM_REPORT_ONLY_MODULES="core,ai,template"
FORM_REPORT_SIGN_MODULES="core,ai,template,workflow,sign"

# 「何时可交付」那一列。MVP 交付当天能同时卖 STANDARD 与 REPORT_ONLY
# （REPORT_ONLY 是 MVP 模块集的真子集），另两个要等 I30 / I31。
FORM_FULL_DELIVERED_IN="I31"
FORM_STANDARD_DELIVERED_IN="I6 末（M-2，就是 MVP 的交付物）"
FORM_REPORT_ONLY_DELIVERED_IN="I6 末（与 STANDARD 同时）"
FORM_REPORT_SIGN_DELIVERED_IN="I30"

# ---- 全部模块码（QlzgModuleEnum 的声明顺序）----
# 只用于校验自定义组合里的拼写。metering 刻意不在其中：它没有开关（§2.6.6）。
ALL_MODULE_CODES=(core ai template calc case review workflow sign archive progress)

# ---- MVP 期【一个门控 Bean 都没有】的模块 ----
# 配了它们不改变任何可观察行为：ai 的九步管线在 I9，workflow / sign 在 I30，
# archive 在 I31，progress 在 I32。所以 REPORT_SIGN 与 FULL 现在装配起来，
# 实际跑的东西分别等于 REPORT_ONLY 与 STANDARD。
# 这条清单由测试 #31 判据⑤看守：哪个模块一旦有了第一个 @QlzgModuleGate 的 Bean，
# 那条测试就红，并要求把它从这里摘掉。
SHELL_MODULES=(ai workflow sign archive progress)

# ---------------------------------------------------------------- 输出

if [ -t 1 ]; then
    C_RED=$'\033[31m'; C_YELLOW=$'\033[33m'; C_GREEN=$'\033[32m'; C_DIM=$'\033[2m'; C_OFF=$'\033[0m'
else
    C_RED=''; C_YELLOW=''; C_GREEN=''; C_DIM=''; C_OFF=''
fi

info() { echo "${C_DIM}[form]${C_OFF} $*"; }
ok()   { echo "${C_GREEN}[ ok ]${C_OFF} $*"; }
warn() { echo "${C_YELLOW}[warn]${C_OFF} $*"; }
die()  { echo "${C_RED}[fail]${C_OFF} $*" >&2; exit 1; }

usage() {
    # 与 start.sh 同一套办法：把文件开头那段注释块当帮助打出来，
    # 省得注释与 --help 各写一份、改一处忘另一处。
    awk 'NR == 1 { next } /^#/ { sub(/^# ?/, ""); print; next } { exit }' "${BASH_SOURCE[0]}"
}

# ---------------------------------------------------------------- 查询

modules_of() {
    local var="FORM_$1_MODULES"
    echo "${!var}"
}

delivered_in_of() {
    local var="FORM_$1_DELIVERED_IN"
    echo "${!var}"
}

# 某个模块码在不在这个逗号串里
has_module() {
    case ",$1," in
        *",$2,"*) return 0 ;;
        *) return 1 ;;
    esac
}

# 是不是退化形态。判据与 QlzgModulePresets#degraded 逐字相同：
# MVP 期真的有 Bean 的三个可选模块（calc / case / review）里有任何一个没装配。
# 刻意【不是】「不等于 STANDARD」：FULL 也不等于 STANDARD，但它什么都没退化。
is_degraded() {
    local modules="$1" probe
    for probe in calc case review; do
        if ! has_module "$modules" "$probe"; then
            return 0
        fi
    done
    return 1
}

list_forms() {
    local name modules
    echo "启凌智估的四种交付形态（方案 §2.6.1）。形态不是枚举，是模块集合 ——"
    echo "下面四个名字只是预设，客户可以要预设之外的组合（用 --modules）。"
    echo
    for name in "${FORM_NAMES[@]}"; do
        modules=$(modules_of "$name")
        printf '  %-12s %s\n' "$name" "$modules"
        printf '  %-12s 何时可交付：%s\n' "" "$(delivered_in_of "$name")"
        if is_degraded "$modules"; then
            printf '  %-12s 退化形态：是（法定评估项目要出红色警示区 + 勾选确认，见 --check）\n' ""
        else
            printf '  %-12s 退化形态：否\n' ""
        fi
        echo
    done
    echo "  恒定装配、不出现在配置里的：metering（§2.6.6，计量是按量卖的收入前提，没有开关）"
    echo "  不可关的两个模块：core（溯源与留痕属它，§2.6.4 底线 1）、template（没有模板就没有报告）"
    echo "  模块之间的两条硬依赖：calc 要 case、review 要 calc（按传递闭包校验，配错直接启动失败）"
}

# ---------------------------------------------------------------- 交付前置事项

# 这一段是本脚本存在的理由。形态配置本身只是一个环境变量，
# 而「配成 REPORT_ONLY 之后还有哪些事必须做」散在方案的四五个角落里，
# 交付现场没人会去翻 8500 行的文档。
print_checklist() {
    local form="$1" modules="$2"
    echo
    if [ "$form" = "$modules" ]; then
        info "形态 = ${modules}（自定义组合，不是 §2.6.1 那四个预设之一 —— 那是明文允许的）"
    else
        info "形态 = ${form}（${modules}）"
    fi
    if is_degraded "$modules"; then
        warn "这是【退化形态】：calc / case / review 里至少有一个没装配。"
    else
        ok "这不是退化形态。"
    fi

    echo
    echo "---- 必做（不做的话功能起不来，或者合规留痕缺一块）----"

    if is_degraded "$modules"; then
        cat <<'EOF'
  1. 跑 sql/mysql/update/2026-11-05-qlzg-30-degraded-form-init.sql，给每个租户写一行
     ORG 级 qlzg_review_waiver（D17 ②：关掉复核必须留痕并落到签字人）。
       mysql -uroot -p<口令> --default-character-set=utf8mb4 -D "<库名>" < <那个脚本>
     跑之前【必须】把脚本开头的 @implementer_user_id 改成实施人的 user_id：
     它是 NOT NULL 列，留着 NULL 的话 INSERT 会以「Column 'waived_by' cannot be null」失败
     —— 那是想要的失败，一行没有主人的留痕等于没有留痕。
     没跑这个脚本的后果：QlzgReviewWaiverService#resolveDegradedReviewMode 抛
     DEGRADED_REVIEW_WAIVER_MISSING，退化形态下【一份报告都建不出来】。
     脚本自带一道闸：库里存在机器复核的三张表中的任意一张时，它选出 0 行、什么都不写
     （在 STANDARD 库上误跑它会静默地什么都不做，那是设计）。
  2. 法定评估项目（is_statutory=true）会出【红色警示区 + 必须勾选】，不是被拒绝。
     V5 §2.6.4 底线 2 / D17 ⑦：V4 那个 DEGRADED_MODE_NOT_ALLOWED_FOR_STATUTORY 硬锁已撤回、
     编号保留不复用 —— is_statutory 是客户自己填的 flag，硬锁只拦住诚实的人。
     勾选之后 ack_text 落库的是 QlzgReviewNoticeText.DEGRADED_STATUTORY_ACK_TEXT 的逐字快照，
     后端从常量取，绝不接受前端回传。
     注意：V5 §2.6.7 第 5 行仍写着「不用退化形态服务法定评估」，与 §2.6.4 第 2 条冲突；
     权威口径是后者（V5 自己没改干净）。
EOF
    else
        echo "  （无。非退化形态不需要跑脚本 30，跑了也选不出行。）"
    fi

    echo
    echo "---- 合同与告知义务（代码解决不了，只能靠合同 + 一次性告知）----"

    if ! has_module "$modules" archive; then
        cat <<'EOF'
  · archive 没装配 → §2.6.4 底线 4：合同与部署文档必须明写
    「《资产评估法》第 29 条的 15 年 / 30 年档案义务由客户自行承担」，
    且平台在【最后一次下载】时弹一次提示（不是每次，一次，并记录提示时间）。
    不告知就是明知故犯。
    注意：G-09（档案保留期挡住删除）属 core、照样生效 —— 它守的是 qlzg_report 与
    qlzg_material，不属 archive（§15.2 I6 行原话）。所以「没买归档」不等于「文件随便删」。
EOF
    fi
    if ! has_module "$modules" sign; then
        cat <<'EOF'
  · sign 没装配 → 客户下载 docx 后自行签章。这在法第 28 条下是完整的执业动作：
    MVP 的终点就是「客户自己打印、手签、盖章、自行归档」（D9）。
    注意 §2.6.4 底线 3：平台可以不管审核流程，但不能生成一份【没有署名主体】的报告 ——
    两名承办评估师的姓名由调用方传入且必填。
EOF
    fi
    if ! has_module "$modules" workflow; then
        cat <<'EOF'
  · workflow 没装配 → 三级人审在客户自己系统里走，报告走不到 REVIEW_L3_PASSED。
    闸 C（机器复核）挂在主干边 DRAFT → FINALIZED 上，正是为了让它在 workflow 缺席时依然有效
    （§9.4 纪律 4）。别把它当成「人审没了所以闸 C 也没了」。
EOF
    fi
    if ! has_module "$modules" review; then
        echo "  · review 没装配 → 平台复核规则一条都不会运行。法第 26 条要求的内部审核"
        echo "    由本机构自行组织、自行留痕、自行承担 —— 这句话要进合同（脚本 30 的 reason 里已经写了）。"
    fi
    if ! has_module "$modules" calc || ! has_module "$modules" case; then
        echo "  · calc / case 没装配 → 测算与可比案例召回由客户在自己系统里做，结果当参数传进来。"
        echo "    R48（案例支撑）随之无意义，成文时两张结构表只有表头。"
    fi

    # ---- 空壳模块：配了也不改变任何可观察行为 ----
    local shells="" effective="" probe sold=""
    for probe in "${SHELL_MODULES[@]}"; do
        if has_module "$modules" "$probe"; then
            shells="${shells:+$shells,}$probe"
        fi
    done
    for probe in "${ALL_MODULE_CODES[@]}"; do
        if has_module "$modules" "$probe" && ! has_module "$shells" "$probe"; then
            effective="${effective:+$effective,}$probe"
        fi
    done
    for probe in workflow sign archive; do
        if has_module "$modules" "$probe"; then
            sold="${sold:+$sold、}$probe"
        fi
    done
    if [ -n "$shells" ]; then
        echo
        warn "这些模块在 MVP 期【一个门控 Bean 都没有】：$shells"
        echo "       ai 的九步管线在 I9，workflow / sign 在 I30，archive 在 I31，progress 在 I32。"
        echo "       配了它们不改变任何可观察行为，所以这个形态现在实际跑起来等价于：${effective:-（什么都不装配）}"
        if [ -n "$sold" ]; then
            echo "       别把含 $sold 的形态卖给客户当作「已含三级人审与签章 / 已含 30 年归档」——"
            echo "       §2.6.1 那一列写的是 I30 / I31 才可交付，本脚本不拦（代码确实起得来），拦的是话术。"
        fi
    fi

    echo
    echo "---- 恒定不变的两件事 ----"
    echo "  · 计量照常工作（D17 ④ / §2.6.6）：三张 infra_* 计量表所有形态都建，退化形态是按量卖的。"
    echo "    X-Client-Type 能被单独查出、单独出账。"
    echo "  · 溯源不可关（§2.6.4 底线 1）：qlzg_provenance 属 core。关掉溯源的 AI 报告生成器"
    echo "    就是一台不可举证的编造机器，这个功能我们不做。"
    echo
    echo "---- 运维口径 ----"
    echo "  · 改形态要重启（§2.6.7 第 3 条）：装配是 Spring 启动期的事，刻意不做运行时动态切换。"
    echo "  · 菜单与页面按形态自动收窄，不需要跑任何 SQL：见本脚本开头 ② ③ 两条。"
    echo "  · Jenkins 那条路（同目录 deploy.sh）读的是同一个 QLZG_MODULES 环境变量，"
    echo "    在那边部署时同样要 export 它，否则形态会回落到 yaml 里的默认值 STANDARD。"
    echo "  · 启动日志里会有一行「[启凌智估] 装配形态 = ...（N 个模块，退化形态 = ...，建表 N 张）」，"
    echo "    那是这个部署是什么形态在日志里唯一的自证。私有化现场排障时先找它。"
}

# ---------------------------------------------------------------- 校验

# 只拦拼写错误，不拦组合是否合法。
# 组合的合法性（缺 core / template、review 没有 calc、写错模块名）由 QlzgModuleAssembly
# 在启动期抛，消息是一段带横幅的多行文本，会把「缺什么、为什么、怎么改」一起说清楚 ——
# 那份判据在 Java 里，本脚本【刻意不复制】，复制就有第二份会漂开的事实。
# 这里提前拦一道只是为了省掉 30 秒的 JVM 启动：拼错一个模块名是最常见的操作失误。
validate_modules() {
    local raw="$1" token known
    [ -n "$raw" ] || die "模块清单是空的。要一个预设名（--list 看四个），或者 --modules core,ai,template。"
    local IFS=','
    for token in $raw; do
        token=$(echo "$token" | tr -d '[:space:]')
        [ -n "$token" ] || die "模块清单里有一个空项（连续的逗号？）：$raw"
        known=0
        local name
        for name in "${FORM_NAMES[@]}"; do
            # 预设名可以混在模块码里写，QlzgModuleAssembly 会就地展开（大小写不敏感）
            if [ "${token^^}" = "$name" ]; then known=1; break; fi
        done
        if [ "$known" = 0 ]; then
            for name in "${ALL_MODULE_CODES[@]}"; do
                if [ "${token,,}" = "$name" ]; then known=1; break; fi
            done
        fi
        if [ "$known" = 0 ]; then
            die "认不出的名字：「$token」
       预设名（大小写不敏感）：${FORM_NAMES[*]}
       模块码（大小写不敏感）：${ALL_MODULE_CODES[*]}
       注意 metering 不是可选模块，它没有开关（§2.6.6），写进来一律是错的。
       注意拼错名字【不会】退化成「全都装上」—— 启动期会抛，理由见 QlzgModuleAssembly。"
        fi
    done
}

resolve_form() {
    local wanted="${1^^}" name
    for name in "${FORM_NAMES[@]}"; do
        if [ "$wanted" = "$name" ]; then
            echo "$name"
            return 0
        fi
    done
    return 1
}

# ---------------------------------------------------------------- main

MODE="start"
FORM=""
CUSTOM=""
PASSTHROUGH=()

# 🔴 用循环解析而不是一个 case "${1:-}"：形态名与 --check / --modules 的先后顺序
#    不该有讲究（`--check REPORT_ONLY` 与 `REPORT_ONLY --check` 是一件事），
#    而只认第一个参数的写法会让第二种顺序把 `--check` 当成形态名去校验，
#    报一句「认不出的名字：--check」—— 那是个正确的报错，指向的却是一个不存在的失误
while [ $# -gt 0 ]; do
    case "$1" in
        --help|-h)
            usage
            exit 0
            ;;
        --list)
            list_forms
            exit 0
            ;;
        --check)
            MODE="check"
            shift
            ;;
        --modules)
            [ -n "${2:-}" ] || die "--modules 后面要跟一个模块清单，例如 --modules core,ai,template,case"
            [ -z "$CUSTOM" ] || die "--modules 只能给一次（已经有：$CUSTOM）"
            CUSTOM="$2"
            shift 2
            ;;
        --)
            shift
            while [ $# -gt 0 ]; do PASSTHROUGH+=("$1"); shift; done
            ;;
        -*)
            die "未知参数：$1
       本脚本认的：--list / --check / --modules <清单> / --help
       start.sh 认的（--print-env 等）放在形态名之后，原样透传。"
            ;;
        *)
            if [ -z "$FORM" ] && [ -z "$CUSTOM" ]; then
                FORM="$1"
            else
                # 形态已经定了，剩下的位置参数一律是给 start.sh 的
                PASSTHROUGH+=("$1")
            fi
            shift
            ;;
    esac
done

[ -f "$START_SH" ] || die "找不到同目录的 start.sh：$START_SH"

if [ -n "$CUSTOM" ]; then
    [ -z "$FORM" ] || die "同时给了形态名「$FORM」与 --modules「$CUSTOM」，两者只能有一个。"
    validate_modules "$CUSTOM"
    export QLZG_MODULES="$CUSTOM"
    print_checklist "$CUSTOM" "$CUSTOM"
elif [ -n "$FORM" ]; then
    if RESOLVED=$(resolve_form "$FORM"); then
        FORM="$RESOLVED"
        export QLZG_MODULES="$FORM"
        print_checklist "$FORM" "$(modules_of "$FORM")"
    else
        # 不是预设名，那就当成一份自定义的模块清单（§2.6.1 明文允许预设之外的组合）
        validate_modules "$FORM"
        export QLZG_MODULES="$FORM"
        print_checklist "$FORM" "$FORM"
    fi
else
    usage
    die "缺一个形态名。用 --list 看四种形态，或用 --modules 给一份自定义清单。"
fi

if [ "$MODE" = "check" ]; then
    PASSTHROUGH=(--check ${PASSTHROUGH[@]+"${PASSTHROUGH[@]}"})
fi

echo
info "QLZG_MODULES=$QLZG_MODULES，交给 start.sh"
# 🔴 数组展开写成 ${arr[@]+"${arr[@]}"}：本脚本开着 set -u，而 bash 4.2（CentOS 7 自带）
#    在数组为空时会把 "${arr[@]}" 报成 unbound variable。4.4 起才修掉这个行为
exec bash "$START_SH" ${PASSTHROUGH[@]+"${PASSTHROUGH[@]}"}

# 行尾必须是 LF（.gitattributes 里 *.sh text eol=lf）。
# Windows 检出成 CRLF 的话，bash 会以 `$'\r': command not found` 报一堆莫名其妙的错。
