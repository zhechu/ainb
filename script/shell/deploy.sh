#!/bin/bash
set -e

DATE=$(date +%Y%m%d%H%M)
# 基础路径。🔴 L0-7：原先硬编码 /work/projects/enlev-server，换一台机器就得改脚本本身 ——
#    而脚本是入库的，于是「部署到哪」变成了必须提交代码才能改的东西。改成可被环境变量覆盖。
BASE_PATH=${BASE_PATH:-/work/projects/enlev-server}
# 编译后 jar 的地址。部署时，Jenkins 会上传 jar 包到该目录下
SOURCE_PATH=$BASE_PATH/build
# 服务名称。同时约定部署服务的 jar 包名字也为它。
SERVER_NAME=enlev-server
# 环境。🔴 原先写的是 development，而 enlev-server/src/main/resources 下【没有】
#    application-development.yaml（只有 application-{local,dev,prod}.yaml）。
#    命令行传进来的 profile 会覆盖 application.yaml 里的 local，于是三个环境的配置
#    一个都不加载：没有数据源、没有 Redis、没有 Quartz，启动必然失败 ——
#    而报错是「连不上库 / 找不到表」，不是「profile 名字写错了」，非常难查。默认改成 prod。
PROFILES_ACTIVE=${PROFILES_ACTIVE:-prod}
# 健康检查 URL。🔴 端口是 48081 而不是 48080：L0-6 把 actuator 挪到了独立的管理端口
#    （application-prod.yaml 的 management.server.port），48080 上已经没有 /actuator 了。
#    ⚠️ 但「打错端口会一直拿到 404」这句【是错的】，而它正是下面 healthCheck 原先的判据：
#    本应用对所有错误都返回 HTTP 200，真实码在响应体的 code 字段里。打 48080 拿到的是
#    200 + {"code":404,"msg":"请求地址不存在:actuator/health"} —— 按状态码判断的话，
#    「端口写错」和「服务健康」长得一模一样。判据已改成看响应体，见 healthCheck()。
#    ⚠️ 管理端口按设计不对公网开放，所以这条检查只在部署机本地跑得通，这正是它该有的样子。
HEALTH_CHECK_URL=${HEALTH_CHECK_URL:-http://127.0.0.1:48081/actuator/health}

# heapError 存放路径
HEAP_ERROR_PATH=$BASE_PATH/heapError
# JVM 参数
JAVA_OPS="-Xms512m -Xmx512m -XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=$HEAP_ERROR_PATH"

# SkyWalking Agent 配置
#export SW_AGENT_NAME=$SERVER_NAME
#export SW_AGENT_COLLECTOR_BACKEND_SERVICES=192.168.0.84:11800
#export SW_GRPC_LOG_SERVER_HOST=192.168.0.84
#export SW_AGENT_TRACE_IGNORE_PATH="Redisson/PING,/actuator/**,/admin/**"
#export JAVA_AGENT=-javaagent:/work/skywalking/apache-skywalking-apm-bin/agent/skywalking-agent.jar

# 备份
function backup() {
    # 如果不存在，则无需备份
    if [ ! -f "$BASE_PATH/$SERVER_NAME.jar" ]; then
        echo "[backup] $BASE_PATH/$SERVER_NAME.jar 不存在，跳过备份"
    # 如果存在，则备份到 backup 目录下，使用时间作为后缀
    else
        echo "[backup] 开始备份 $SERVER_NAME ..."
        cp $BASE_PATH/$SERVER_NAME.jar $BASE_PATH/backup/$SERVER_NAME-$DATE.jar
        echo "[backup] 备份 $SERVER_NAME 完成"
    fi
}

# 最新构建代码 移动到项目环境
function transfer() {
    echo "[transfer] 开始转移 $SERVER_NAME.jar"

    # 删除原 jar 包
    if [ ! -f "$BASE_PATH/$SERVER_NAME.jar" ]; then
        echo "[transfer] $BASE_PATH/$SERVER_NAME.jar 不存在，跳过删除"
    else
        echo "[transfer] 移除 $BASE_PATH/$SERVER_NAME.jar 完成"
        rm $BASE_PATH/$SERVER_NAME.jar
    fi

    # 复制新 jar 包
    echo "[transfer] 从 $SOURCE_PATH 中获取 $SERVER_NAME.jar 并迁移至 $BASE_PATH ...."
    cp $SOURCE_PATH/$SERVER_NAME.jar $BASE_PATH

    echo "[transfer] 转移 $SERVER_NAME.jar 完成"
}

# 停止：优雅关闭之前已经启动的服务
function stop() {
    echo "[stop] 开始停止 $BASE_PATH/$SERVER_NAME"
    PID=$(ps -ef | grep $BASE_PATH/$SERVER_NAME | grep -v "grep" | awk '{print $2}')
    # 如果 Java 服务启动中，则进行关闭
    if [ -n "$PID" ]; then
        # 正常关闭
        echo "[stop] $BASE_PATH/$SERVER_NAME 运行中，开始 kill [$PID]"
        kill -15 $PID
        # 等待最大 120 秒，直到关闭完成。
        for ((i = 0; i < 120; i++))
            do
                sleep 1
                PID=$(ps -ef | grep $BASE_PATH/$SERVER_NAME | grep -v "grep" | awk '{print $2}')
                if [ -n "$PID" ]; then
                    echo -e ".\c"
                else
                    echo "[stop] 停止 $BASE_PATH/$SERVER_NAME 成功"
                    break
                fi
		    done

        # 如果正常关闭失败，那么进行强制 kill -9 进行关闭
        if [ -n "$PID" ]; then
            echo "[stop] $BASE_PATH/$SERVER_NAME 失败，强制 kill -9 $PID"
            kill -9 $PID
        fi
    # 如果 Java 服务未启动，则无需关闭
    else
        echo "[stop] $BASE_PATH/$SERVER_NAME 未启动，无需停止"
    fi
}

# 启动：启动后端项目
function start() {
    # 开启启动前，打印启动参数
    echo "[start] 开始启动 $BASE_PATH/$SERVER_NAME"
    echo "[start] JAVA_OPS: $JAVA_OPS"
    echo "[start] JAVA_AGENT: $JAVA_AGENT"
    echo "[start] PROFILES: $PROFILES_ACTIVE"

    # 🔴 K6 之后 prod 只往 stdout 写，所以这里的重定向就是「裸机部署的日志落在哪」的答案。
    #    nohup 默认写当前目录下的 nohup.out，而它【不滚动、无上限】，几个月就能吃掉整块盘 ——
    #    而且它写在 `cd $BASE_PATH` 之后的 cwd 里，换个地方跑脚本就找不到了。
    #    这里显式重定向，并且每次部署【覆盖】：这份文件只回答「最近一次为什么没起来」。
    #    要长期的滚动日志，给 PROFILES_ACTIVE 加上 filelog（PROFILES_ACTIVE=prod,filelog），
    #    那个 profile 会打开 logback 的 FILE appender：按天 + 10MB 滚动、保留 30 天，
    #    文件名取 application.yaml 的 logging.file.name，可用 LOGGING_FILE_NAME 覆盖。
    mkdir -p $BASE_PATH/logs
    BUILD_ID=dontKillMe nohup java -server $JAVA_OPS $JAVA_AGENT -jar $BASE_PATH/$SERVER_NAME.jar --spring.profiles.active=$PROFILES_ACTIVE > $BASE_PATH/logs/stdout.log 2>&1 &
    echo "[start] 启动 $BASE_PATH/$SERVER_NAME 完成，stdout 见 $BASE_PATH/logs/stdout.log"
}

# 健康检查：自动判断后端项目是否正常启动
#
# 🔴 判据是【响应体里有没有 "status":"UP"】，不是 HTTP 状态码。原因：
#    本应用对【所有】错误都返回 HTTP 200，真实错误码在 body 的 code 字段里
#    （上游 yudao 的约定，前端 axios 拦截器依赖它，所以这个全局行为【不能改】——
#    要改的是调用方，也就是这个脚本）。原先这里写的是
#        curl -I -m 10 -o /dev/null -s -w %{http_code} ...   然后要求等于 200
#    实测把它指到一个完全不存在的路径也照样「健康检查通过」：拿回来的是
#    {"code":404,"msg":"请求地址不存在:actuator/health","data":null}，状态码 200。
#    一个永远通过的检查比没有检查更坏 —— 它让部署脚本在启动失败时继续往下走完，
#    最后报「部署成功」，而旧进程已经被 kill 掉了。
# ⚠️ 顺带把 -I（HEAD）换成 GET：actuator 端点按 GET 注册，HEAD 走的是 HttpServlet
#    的默认实现（内部转 doGet 再丢掉 body），既然要看 body 就别绕这一圈。
# ⚠️ DOWN / OUT_OF_SERVICE 都算不通过，所以判据是「等于 UP」而不是「不等于 DOWN」：
#    health 端点在依赖挂掉时会返回 503 + {"status":"DOWN"}，那时状态码反而不是 200 了。
function healthCheck() {
    # 如果配置健康检查，则进行健康检查
    if [ -n "$HEALTH_CHECK_URL" ]; then
        # 健康检查最大 120 秒，直到健康检查通过
        echo "[healthCheck] 开始通过 $HEALTH_CHECK_URL 地址，进行健康检查";
        local body=""
        local healthy=1
        for ((i = 0; i < 120; i++))
            do
                # 请求健康检查地址，取响应体。curl 失败（连接被拒、超时）时 body 为空。
                body=`curl -s -m 10 "$HEALTH_CHECK_URL" || echo ""`
                if echo "$body" | grep -q '"status"[[:space:]]*:[[:space:]]*"UP"'; then
                    healthy=0
                    echo "[healthCheck] 健康检查通过";
                    break
                # 未通过则 sleep 1 秒后继续重试
                else
                    echo -e ".\c"
                    sleep 1
                fi
            done

        # 健康检查未通过，则异常退出 shell 脚本，不继续部署。
        # 🔴 日志路径跟着 start() 一起改了：原先是 tail nohup.out，而 nohup.out 写在
        #    `cd $BASE_PATH` 之后的 cwd 里，K6 之后又被显式重定向到了 logs/stdout.log ——
        #    不改这里的话，部署失败时 tail 会报「文件不存在」，把真正的原因盖掉。
        if [ "$healthy" != "0" ]; then
            echo "[healthCheck] 健康检查不通过，可能部署失败。查看日志，自行判断是否启动成功";
            echo "[healthCheck] 最后一次响应体：${body:-<空，连接失败或超时>}"
            # 失败时给 100 行而不是 10 行：Spring Boot 的启动失败是一段带 caused-by 的栈，
            # 最后 10 行往往只剩一堆 at 行，真正的根因在上面被截掉了 ——
            # 而这是部署失败时唯一能看到的信息
            tail -n 100 $BASE_PATH/logs/stdout.log
            exit 1;
        # 健康检查通过，打印最后 10 行日志，可能部署的人想看下日志。
        else
            tail -n 10 $BASE_PATH/logs/stdout.log
        fi
    # 如果未配置健康检查，则 sleep 120 秒，人工看日志是否部署成功。
    else
        echo "[healthCheck] HEALTH_CHECK_URL 未配置，开始 sleep 120 秒";
        sleep 120
        echo "[healthCheck] sleep 120 秒完成，查看日志，自行判断是否启动成功";
        tail -n 50 $BASE_PATH/logs/stdout.log
    fi
}

# 部署
function deploy() {
    cd $BASE_PATH
    # 备份原 jar
    backup
    # 停止 Java 服务
    stop
    # 部署新 jar
    transfer
    # 启动 Java 服务
    start
    # 健康检查
    healthCheck
}

deploy
