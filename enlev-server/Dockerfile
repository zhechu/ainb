## AdoptOpenJDK 停止发布 OpenJDK 二进制，而 Eclipse Temurin 是它的延伸，提供更好的稳定性
## 感谢复旦核博士的建议！灰子哥，牛皮！
## 🔴 L0-2：基镜像必须与 pom.xml 的 <java.version> 同版本（当前 17，字节码 major 61）。
##    原先这里是 21-jre。它【能跑】，所以这个错不会在构建期或启动期暴露，
##    代价是生产跑在一个从未被测过的 JVM 上，而 21 比 17 的模块封装更严 ——
##    Flowable / MyBatis / Kryo 这类靠反射进 JDK 内部的东西，在 17 上过的代码
##    到 21 上可能抛 InaccessibleObjectException，而且只在真跑到那条路径时才炸。
##    ⚠️ 升 Java 版本时这里和 pom.xml 要一起改，别只改一边。
FROM eclipse-temurin:17-jre

## 创建目录，并使用它作为工作目录
RUN mkdir -p /enlev-server
WORKDIR /enlev-server
## 将后端项目的 Jar 文件，复制到镜像中
COPY ./target/enlev-server.jar app.jar

## 设置 TZ 时区
ENV TZ=Asia/Shanghai
## 设置 JAVA_OPTS 环境变量，可通过 docker run -e "JAVA_OPTS=" 进行覆盖
ENV JAVA_OPTS="-Xms512m -Xmx512m -Djava.security.egd=file:/dev/./urandom"

## 应用参数
ENV ARGS=""

## 暴露后端项目的 48080 端口（业务）与 48081 端口（actuator，见 application-prod.yaml 的
## management.server.port）。🔴 EXPOSE 只是声明，不产生对外可达性：
##    48081 要不要给宿主机，取决于 docker run -p / compose 的 ports 写不写它 ——
##    不写就是只在容器网络内可达，这正是管理端口该有的样子。
EXPOSE 48080
EXPOSE 48081

## 启动后端项目
CMD java ${JAVA_OPTS} -jar app.jar $ARGS
