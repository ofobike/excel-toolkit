# Excel Toolkit Docker 部署文档

本文记录在本机将 Excel Toolkit 后端重新打包、构建镜像并发布到 Docker 容器 `excel-backend` 的完整步骤。以下命令均为 PowerShell，可直接复制执行。

## 1. 环境说明

| 项目 | 值 | 说明 |
| --- | --- | --- |
| 目标容器名 | `excel-backend` | 发布时删除旧容器并按原配置重建 |
| 镜像名与标签 | `excel-toolkit:1.0` | 由根目录 `Dockerfile` 构建；基础镜像 `eclipse-temurin:21-jdk`（含 `jstat`/`jstack`/`jmap` 诊断工具），只拷贝 `target/excel-toolkit.jar` 后以 `java -jar` 启动 |
| 端口映射 | `8088 -> 8088` | 宿主机访问 `http://localhost:8088`；服务端口在 `application-dev.yml` 中配置为 8088 |
| Docker 网络 | `excel-net` | 后端容器与 Nacos 容器必须处于同一网络，才能通过容器名 `nacos` 互访 |
| Nacos 容器 | `nacos`（镜像 `nacos/nacos-server:v2.2.0`） | 宿主机控制台 `http://localhost:8848/nacos`，端口映射 `8848`、`9848`、`9849` |
| PostgreSQL 容器 | `postgre`（镜像 `postgres:16-alpine`） | 宿主机端口 `5430 -> 5432`，库名 `excel_toolkit`；需接入 `excel-net` 网络，容器内通过 `DB_URL=jdbc:postgresql://postgre:5432/excel_toolkit` 访问 |
| Nacos 地址（容器内） | `nacos:8848` | 通过环境变量 `NACOS_ADDR` 覆盖；`application.yml` 中默认值为 `127.0.0.1:8848` |
| Nacos 配置 | data-id：`excel-backend.yaml`，group：`DEFAULT_GROUP` | YAML 格式；应用启动时通过 `spring.config.import: nacos:excel-backend.yaml` 拉取 |
| Nacos 注册服务名 | `excel-backend` | 对应 `spring.application.name` |
| 同网络其他容器 | `sqlbot-web` | 与后端同处 `excel-net` 网络 |
| 构建环境 | 宿主机 JDK 21 + Maven 3.6+ | 运行 `mvn -DskipTests clean package` 生成 `target/excel-toolkit.jar`（见 `Dockerfile` 注释） |

> 说明：`application.yml` 中 Nacos 注册中心与配置中心均使用 `server-addr: ${NACOS_ADDR:127.0.0.1:8848}`。默认值仅适用于宿主机直接运行；容器内运行时必须通过 `-e NACOS_ADDR=nacos:8848` 覆盖。

## 2. 完整发布步骤

按顺序执行以下步骤。每个代码块都自带 `cd`，可在 PowerShell 中单独复制执行。

### 2.1 进入项目目录并打包

```powershell
cd E:\AI\excel-toolkit
mvn -DskipTests clean package
```

- 等待 Maven 构建成功（`BUILD SUCCESS`），并确认已生成 `target/excel-toolkit.jar`；`Dockerfile` 只拷贝该文件。
- 打包前请先核对工作区改动，避免把非预期内容打进 jar（见“4. 注意事项”第 5 条）。

### 2.2 构建 Docker 镜像

```powershell
cd E:\AI\excel-toolkit
docker build -t excel-toolkit:1.0 .
```

- 构建上下文为项目根目录，`.dockerignore` 已排除 `.idea`、`.git`、`src`、`test_images`、`*.log`、`logs` 等，镜像内容只依赖 `target/excel-toolkit.jar`。
- 必须在 2.1 步打包成功后再执行，否则 `COPY target/excel-toolkit.jar` 会失败。

### 2.3 核对旧容器的环境变量与 labels

```powershell
docker inspect excel-backend --format '{{json .Config.Env}}'
docker inspect excel-backend --format '{{json .Config.Labels}}'
docker inspect excel-backend --format 'image={{.Config.Image}} restart={{.HostConfig.RestartPolicy.Name}} ports={{json .HostConfig.PortBindings}} networks={{range $k, $v := .NetworkSettings.Networks}}{{$k}} {{end}}'
```

- 核对并记录旧容器的环境变量（例如 `NACOS_ADDR`、`SPRING_PROFILES_ACTIVE` 等）；若旧容器还有额外环境变量，2.5 步启动新容器时应一并带上，避免遗漏原有配置。
- 核对旧容器的 labels，重点检查是否包含 `com.docker.compose.project`、`com.docker.compose.service`、`com.docker.compose.config-hash` 等 `com.docker.compose.*` 标签：
  - 若**没有** compose 相关标签：继续按本文手工重建。
  - 若**有** compose 相关标签：说明旧容器由 docker compose 管理，应改用 compose 重建，不要直接执行 `docker rm -f` / `docker run` 手工替换（见“4. 注意事项”第 3 条）。
- 如果 `docker inspect` 提示容器不存在（例如首次发布），说明当前没有旧容器，可跳过 2.4 步。

### 2.4 删除旧容器

```powershell
docker rm -f excel-backend
```

- `-f` 会强制停止并删除 `excel-backend`；从这一步到新容器启动完成期间服务会短暂中断。

### 2.5 启动新容器

```powershell
docker run -d --name excel-backend --network excel-net -p 8088:8088 `
  -e NACOS_ADDR=nacos:8848 `
  -e DB_URL=jdbc:postgresql://postgre:5432/excel_toolkit `
  -e DB_USERNAME=postgres `
  -e DB_PASSWORD=postgres `
  -e SPRING_DATA_REDIS_HOST=redis `
  -e REDIS_HOST=redis `
  -e SPRING_DATA_REDIS_PORT=6379 `
  -e SERVER_PORT=8088 `
  -e MILVUS_HOST=host.docker.internal `
  -e SPRING_AI_VECTORSTORE_MILVUS_CLIENT_HOST=host.docker.internal `
  --add-host=host.docker.internal:host-gateway `
  -v E:\AI\excel-toolkit\logs:/app/logs `
  --restart unless-stopped excel-toolkit:1.0
 ```

参数说明：

- `-d`：后台运行，成功时输出新容器 ID。
- `--name excel-backend`：容器名固定为 `excel-backend`，后续日志与重建命令依赖该名称。
- `--network excel-net`：接入 `excel-net` 网络，容器内可通过 `nacos:8848` 访问 Nacos。
- `-p 8088:8088`：将宿主机 8088 端口映射到容器 8088 端口。
- `-e NACOS_ADDR=nacos:8848`：设置 Nacos 地址，覆盖 `application.yml` 中的默认值（必须设置）。
- `-e DB_URL=jdbc:postgresql://postgre:5432/excel_toolkit`、`DB_USERNAME`、`DB_PASSWORD`：设置容器内 PostgreSQL 连接信息，覆盖 `application.yml` 默认的 `127.0.0.1:5430`（必须设置，且 `postgre` 需已接入 `excel-net`）。
- `-e MILVUS_HOST=host.docker.internal`、`-e SPRING_AI_VECTORSTORE_MILVUS_CLIENT_HOST=host.docker.internal`：容器内不能连 `localhost`/`127.0.0.1` 的 Milvus；Nacos 配置中 `spring.ai.vectorstore.milvus.client.host` 使用 `${MILVUS_HOST:localhost}` 占位，`hm-milvus` 已把 `19530` 映射到宿主机，因此容器内经 `host.docker.internal` 访问宿主机 Milvus。`--add-host=host.docker.internal:host-gateway` 保证 Linux/Docker Desktop 都能解析该域名。
- `-e REDIS_HOST=redis`、`-e SPRING_DATA_REDIS_HOST=redis`、`-e SPRING_DATA_REDIS_PORT=6379`：Nacos 配置中 `spring.data.redis.host` 使用 `${REDIS_HOST:localhost}` 占位；`redis` 容器已接入 `excel-net`，容器内直接用容器名 `redis` 互访，两个变量同时保留可确保占位解析和 Spring 属性绑定任一路径都生效。
- `-v E:\AI\excel-toolkit\logs:/app/logs`：将容器内 `/app/logs` 挂载到宿主机，确保 OOM 自动生成的 `heap.hprof` 快照不会随容器重建丢失。
- `--restart unless-stopped`：容器异常退出或 Docker 重启后自动拉起（手动停止除外）。
- `excel-toolkit:1.0`：使用 2.2 步构建的镜像。

### 2.6 查看容器状态与启动日志

```powershell
docker ps
docker logs -f --tail 200 excel-backend
```

- `docker ps` 中应看到 `excel-backend`，状态为 `Up ...`，端口列为 `0.0.0.0:8088->8088/tcp`。
- `docker logs -f --tail 200 excel-backend` 会持续跟踪最近 200 行日志。确认应用启动成功、Nacos 配置拉取与注册无报错后，按 `Ctrl+C` 退出日志跟踪；退出日志不会停止容器。

### 2.7 JVM 线上诊断命令速查（JDK 21）

```powershell
# 1. 轻量查看 GC 与各代内存占比（每秒 1 次，共 5 次）
docker exec excel-backend jstat -gcutil 1 1000 5

# 2. 轻量导出线程栈到宿主机（排查死锁、BLOCKED 阻塞）
docker exec excel-backend jstack 1 > E:\AI\excel-toolkit\logs\thread_dump.txt

# 3. 轻量查看堆内前 20 大对象统计（不加 :live，不触发 Full GC）
docker exec excel-backend jmap -histo 1 | Select-Object -First 25

# 4. 抓完整堆快照（注意：会触发 STW 停顿，先摘除流量再执行）
docker exec excel-backend jmap -dump:format=b,file=/app/logs/manual_heap.hprof 1
```

## 3. 验证

```powershell
curl.exe http://localhost:8088/api/nacos-config/get
```

- 期望返回 HTTP 200 和 JSON，字段对应 Nacos `excel-backend.yaml` 中 `demo.app.*` 配置，例如：

```json
{"name":"...","version":"...","featureSwitch":false}
```

- 若返回值与 Nacos 中 `excel-backend.yaml` 的 `demo.app.name`、`demo.app.version`、`demo.app.featureSwitch` 一致，说明容器已成功连接 Nacos 并拉取配置。
- 也可以打开 Nacos 控制台 `http://localhost:8848/nacos`，在“服务管理 → 服务列表”中确认 `excel-backend` 服务及其实例已注册。

## 4. 注意事项

1. **容器内不能连 `127.0.0.1` 的 Nacos，必须设置 `NACOS_ADDR`**：容器内的 `127.0.0.1` 指向容器自身而非宿主机。`application.yml` 的默认值 `${NACOS_ADDR:127.0.0.1:8848}` 仅适合宿主机直接运行；容器运行时必须加 `-e NACOS_ADDR=nacos:8848`，并确保 `excel-backend` 与 `nacos` 都接入 `excel-net` 网络。漏设该环境变量或网络不通会导致配置拉取失败、服务注册失败。

2. **Nacos 需存在 data-id 为 `excel-backend.yaml` 的配置（group `DEFAULT_GROUP`）**：格式为 YAML，应用启动时会从 Nacos 拉取该配置，内容对应 `demo.app.name`、`demo.app.version`、`demo.app.featureSwitch`（即 `/api/nacos-config/get` 返回的三个字段）。发布前请先在 Nacos 中确认该配置已存在且内容正确；Nacos 使用数据卷持久化配置，重建 Nacos 容器不会丢失已发布的配置。

3. **旧容器若由 docker compose 管理，应改用 compose 重建**：若 2.3 步的 labels 中出现 `com.docker.compose.project`、`com.docker.compose.service` 等标签，说明旧容器是 docker compose 创建的。此时不要手工 `docker rm -f` / `docker run`，应到对应的 compose 项目目录使用 `docker compose` 重建（例如 `docker compose build` 后 `docker compose up -d --force-recreate`，或 `docker compose up -d --build`，具体服务名与目录以实际 compose 文件为准），并确认 compose 配置中已设置 `NACOS_ADDR=nacos:8848` 且加入 `excel-net` 网络，否则 compose 元数据与容器状态会不一致，影响后续 compose 操作。

4. **重建会短暂中断服务**：`docker rm -f excel-backend` 到新容器启动并完成 Spring Boot 初始化之间，8088 端口不可用，正在进行的导入/导出请求会失败。请安排在业务低峰期发布，并预留启动与验证时间。

5. **打包前注意 main 上未提交改动会一并打进 jar**：`mvn -DskipTests clean package` 打包的是当前工作区内容，`main` 分支（或当前所在分支）上未提交的改动以及未跟踪且未被 `.gitignore` 忽略的文件都会进入 `target/excel-toolkit.jar`，进而打入镜像。打包前请先用 `git status --short`、`git diff` 核对工作区，只保留本次需要发布的变更。

6. **其他**：8088 端口在旧容器删除后才会释放，若被其他进程占用，`docker run` 会因端口冲突失败；如需回滚，可在执行 `docker build` 前先运行 `docker tag excel-toolkit:1.0 excel-toolkit:1.0-backup` 备份旧镜像，异常时用备份镜像按 2.5 步重新启动。
