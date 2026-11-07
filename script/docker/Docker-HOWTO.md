# 🔴 已废弃：本目录下的 docker compose 方案当前【无法运行】

> **状态**：上游遗留，未适配本仓结构。**不要照本文操作**，会在第一步就失败。
> **重写排期**：I6（见《启凌智估-评估执业智能辅助平台实现方案-V5》§15.2 的 L1 档）。
> **当前唯一受支持的部署形态**：L0 —— 裸机 `java -jar` + 环境变量，
> 见仓库根 `README.md` 的部署章节与 `script/shell/start.sh`。

## 为什么它是坏的（逐条都实测过，不是「可能有问题」）

`docker-compose.yml` 里的相对路径**全部以 `script/docker/` 为基准**解析，而它引用的东西都在别处：

| compose 里写的 | 实际解析成 | 真实位置 | 结果 |
|---|---|---|---|
| `build.context: ./enlev-server/` | `script/docker/enlev-server/` | `enlev-server/`（仓库根） | 目录不存在，`docker compose build` 直接失败 |
| `build.context: ./ainb-ui-admin` | `script/docker/ainb-ui-admin` | **根本不存在**，前端在另一个仓库 `ainb-ui-admin-vue3/` | 同上；且前端仓当前**没有** Dockerfile 与 nginx.conf |
| `./sql/mysql/ruoyi-vue-pro.sql` 挂载 | `script/docker/sql/mysql/ruoyi-vue-pro.sql` | `sql/mysql/`（仓库根） | 文件不存在，MySQL 容器起来是空库 |
| `MYSQL_DATABASE: ruoyi-vue-pro` | —— | 本仓的库叫 `ainb-professional-init` | 就算前面都通了，库名也是上游的旧名 |

还有两处与 I0 的修复**直接冲突**，重写时必须一并处理，否则会把刚修好的东西改回去：

- `SPRING_PROFILES_ACTIVE: local` —— 容器里跑 `local` 意味着 K6 的 FILE appender 被打开，
  日志写进容器的 `${user.home}`，随容器删除一起消失（这正是 K6 要治的）。容器里应该是 `prod`。
- compose 里那一串 `--spring.datasource...` 明文默认值（`root` / `123456`）绕过了 L0-1
  刚刚做到的「口令只走环境变量、漏配就启动失败」。

## 原上游文档（保留作为 I6 重写的素材，🔴 内容已过期，别照做）

目标: 快速部署体验系统，帮助了解系统之间的依赖关系。
依赖：docker compose v2，删除`name: enlev-system`，降低`version`版本为`3.3`以下，支持`docker-compose`。

## 功能文件列表

```text
.
├── Docker-HOWTO.md                 
├── docker-compose.yml              
├── docker.env                      <-- 提供docker-compose环境变量配置
├── enlev-server
│   └── Dockerfile
└── ainb-ui-admin
    ├── .dockerignore
    ├── Dockerfile
    └── nginx.conf                  <-- 提供基础配置，gzip压缩、api转发
```

🔴 上面这棵树描述的是**上游仓库的布局**，本仓不长这样：`enlev-server/` 在仓库根，
`ainb-ui-admin/` 这个目录压根不存在（Web 端是同级仓库 `ainb-ui-admin-vue3/`）。

## 构建 jar 包

```shell
# 创建maven缓存volume
docker volume create --name enlev-maven-repo

docker run -it --rm --name enlev-maven \
    -v enlev-maven-repo:/root/.m2 \
    -v $PWD:/usr/src/mymaven \
    -w /usr/src/mymaven \
    maven mvn clean install package '-Dmaven.test.skip=true'
```

## 构建启动服务

```shell
docker compose --env-file docker.env up -d
```

首次运行会自动构建容器。可以通过`docker compose build [service]`来手动构建所有或某个docker镜像

`--env-file docker.env`为可选参数，只是展示了通过`.env`文件配置容器启动的环境变量，`docker-compose.yml`本身已经提供足够的默认参数来正常运行系统。

🔴 上一句「本身已经提供足够的默认参数来正常运行系统」**在本仓不成立**：
L0-1 之后 `prod` profile 的 `MYSQL_PASSWORD` / `REDIS_PASSWORD` 刻意没有默认值，
不给环境变量就启动失败。这是设计，不是缺陷。

## 服务器的宿主机端口映射

- admin ui: http://localhost:8080
- api server: http://localhost:48080
- mysql: root/123456, port: 3306
- redis: port: 6379

🔴 少了一个：I0 的 L0-6 之后 actuator 单独占 **48081**，健康检查要打它，不是 48080。

