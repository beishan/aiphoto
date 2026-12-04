# 飞牛 NAS Jenkins 部署指南

本方案仿照 `ai-book` 的发布流程，将 `git@github.com:beishan/aiphoto.git`
的 `main` 分支部署到家庭网络内飞牛 NAS 的 Docker。Jenkins 默认也运行在
该 NAS 的 Docker 中，通过 Docker Socket 管理宿主机容器。

## 1. 部署内容

Pipeline 会自动执行：检出 `main`、后端测试、构建前端/后端/AI 版本
镜像和内置 schema 的 pgvector 镜像、备份 PostgreSQL、Compose 滚动更新、
容器与局域网健康检查。发布
失败时自动恢复上一版的三个应用镜像，不回滚数据。
发布通过 NAS 局域网健康检查后，清理流程按部署记录保留当前镜像和实际可回滚的上一版，
并保留现有容器引用的镜像。随后清理 aiphoto 及旧名 memoryvault 的历史镜像、
旧测试镜像和带项目标记的悬空镜像。清理失败会在 Jenkins 标记为不稳定，
部署完成的新版本继续运行。

默认局域网端口：

| 服务 | 端口 |
|---|---:|
| aiphoto Web | 8391 |
| Spring Boot API | 8392 |

PostgreSQL 和 AI API 仅在 Docker 内部网络开放。

## 2. NAS 与 Jenkins 前置条件

Jenkins 容器需要具备 `git`、`docker`、`docker compose`和 `curl`，并挂载：

```text
/var/run/docker.sock:/var/run/docker.sock
```

这个 Socket 等同于 NAS Docker 管理权限，只应交给可信的 Jenkins 管理员。
GPU 加速为可选功能。NAS 已安装 NVIDIA 驱动、NVIDIA Container Toolkit，
且以下命令成功时，可在 Jenkins 中勾选 `ENABLE_GPU`：

```bash
docker run --rm --gpus all nvidia/cuda:12.1.0-base-ubuntu22.04 nvidia-smi
```

## 3. 准备 NAS 目录

例如创建：

```text
/vol1/photos
/vol1/docker/aiphoto/ai-models/insightface/models
/vol1/docker/aiphoto/ai-models/ultralytics
/vol1/docker/aiphoto/ai-models/clip
/vol1/docker/aiphoto/ai-models/chinese-clip
/vol1/docker/aiphoto/storage
```

将现有 `ai-models` 目录的子目录内容放到对应位置。至少确保存在：

```text
ultralytics/yolov8n.pt
chinese-clip/clip_cn_vit-b-16.pt
insightface/models/buffalo_l/
```

照片库以只读方式挂载到后端 `/photos`，在 aiphoto 的扫描目录中应填
`/photos` 或其子目录。用于上传的照片和缩略图存在
`STORAGE_DATA_PATH` 指定的 NAS 目录，不依赖 Jenkins 工作区。

## 4. Jenkins 生产凭据

1. 复制 `docker/.env.production.example` 到本地临时文件。
2. 替换全部密码。JWT 密钥可用
   `openssl rand -base64 48` 生成。
3. Jenkins 中新建 `Secret file` 凭据，ID 必须是
   `memoryvault-production-env`（兼容既有 Jenkins 凭据，无需重新上传密钥）。

照片库、AI 模型根目录和本地存储目录可保留示例文件中的默认值，部署时会由
Jenkins 构建参数中的同名值覆盖。

真实生产环境文件不要提交到 Git。

## 5. 创建 Pipeline

新建 **Pipeline script from SCM** 任务：

- Repository URL：`git@github.com:beishan/aiphoto.git`
- Branch Specifier：`*/main`
- Script Path：`Jenkinsfile`
- SSH Credentials：选择已可读取该 GitHub 仓库的凭据

在 Jenkins 任务设置里启用「此构建是参数化的」，按下表配置需要的参数。已有任务参数可以继续使用。建议同时启用「禁止并发构建」，并按需设置构建记录保留数量。

| 参数 | 用途 |
|---|---|
| `NAS_HOST` | 飞牛 NAS 局域网 IP 或域名 |
| `PHOTO_LIBRARY_PATH` | NAS 宿主机照片库绝对路径 |
| `AI_MODELS_PATH` | NAS 宿主机 AI 模型根目录绝对路径 |
| `STORAGE_DATA_PATH` | NAS 宿主机上传照片和缩略图存储目录 |
| `STORAGE_POOL_MAPPINGS` | 可选。每行一个 `别名=/NAS/绝对路径`，留空沿用上一次成功保存的映射 |
| `FRONTEND_PORT` | 前端对外端口 |
| `BACKEND_PORT` | 后端对外端口 |
| `ENABLE_GPU` | 布尔参数。是否申请 NVIDIA GPU；未安装 Container Toolkit 时不要勾选 |
| `SKIP_TESTS` | 布尔参数。默认关闭，开启时跳过后端测试 |

存储和 GPU 构建参数可覆盖凭据文件中的同名值。GPU 的常用默认值可在任务设置或凭据文件中配置。
未设置 NAS 地址和端口参数时，流水线使用 `192.168.31.155`、`8391` 和 `8392` 进行局域网健康检查。三个目录必须是 Docker 宿主机上
已存在的安全绝对路径；模型的 `chinese-clip`、`insightface/models`、
`ultralytics` 等子目录仍位于 `AI_MODELS_PATH` 之下。

如果 Jenkins 只在家庭局域网中，GitHub 无法主动访问 Webhook，可在任务中
使用 `Poll SCM`，例如每五分钟：`H/5 * * * *`。

## 6. 首次部署和访问

首次部署会下载 CUDA/PyTorch 基础镜像与 Maven/npm 依赖，时间较长；AI 模型
不会自动下载，请提前放入 `AI_MODELS_PATH`，或部署后在“设置 → 本地模型管理”
中上传并配置。没有旧
PostgreSQL 时跳过备份，没有上一版镜像时不能回滚，都属于正常现象。

AI 服务的 Python 依赖层不受应用版本号变化影响，并使用固定的 BuildKit pip
缓存。日常发版在 `ai-service/requirements.txt` 和基础镜像未变化时会直接复用
依赖层；首次采用该缓存结构、主动清理 Docker 构建缓存或修改依赖后仍会重新安装。

```text
http://192.168.31.155:8391/
http://192.168.31.155:8392/actuator/health
```

## 发版点击后迟迟未开始

此任务的构建前等待时间为 0 秒。同一任务已有构建时，后续发版仍排队。
如果没有新的构建日志，先在 Jenkins 的「构建队列」查看此任务的等待原因，
并检查前一轮发版是否仍在执行、节点是否在线且有空闲执行器。
控制台出现「执行节点已就绪」说明已开始执行流水线。停在「正在从 GitHub 拉取 main 分支」
时，检查 Jenkins 节点访问 GitHub 的网络。若连这两条都未打印，检查控制台是否正在读取 Jenkinsfile
或等待节点。

## 在网页上迁移存储

先在各个 NAS 存储卷上创建应用专用目录。Jenkins 读取新版 Jenkinsfile 后，
在「Build with Parameters」的 `STORAGE_POOL_MAPPINGS` 文本框填写，每行一条：

```text
disk1=/vol1/1000/aiphoto-pool
disk2=/vol2/1000/aiphoto-pool
```

别名由英文字母、数字、下划线和短横线组成。目录必须在 Docker 宿主机上已存在。
部署会把所有映射挂载到后端和 AI 服务。发布通过健康检查后，Jenkins 将实际映射保存到 NAS
的 `aiphoto-deploy-state` Docker 卷。下次发版时，`STORAGE_POOL_MAPPINGS` 留空即可自动沿用 NAS 上保存的映射。
首次使用保存功能时，留空也可以从正在使用的旧容器读取映射并保存。
要增加映射时填写已有和新增的完整列表。生产凭据中的旧 `STORAGE_POOL_PATH` 仍可继续使用。
直接使用根目录 Compose、只需要单个存储池时，仍可在 `.env` 设置 `STORAGE_POOL_PATH`，并使用：

```bash
docker compose -f docker-compose.yml -f docker/docker-compose.storage.yml up -d --build
```

挂载完成后，用管理员账号进入「系统设置 → 存储管理 → 存储位置与迁移」。
在照片原图、缩略图、采集文件或 AI 模型下面选择「新增位置」，在目录浏览器中点开一个映射，
例如 `disk2`，进入现有空目录或点「新建目录」。点「添加当前目录」登记后，再点击「迁移」。
每次迁移都可以在网页上完成，无需重新部署。

任务会等该类文件正在进行的写入结束，再复制并逐文件校验。复制期间新写入会等待，
校验成功后自动切换，旧目录里的文件保留。建议选在上传、采集入库或模型下载较少时操作。
数据库和仅链接的外部扫描图库保持原位。进度显示在设置页，关闭浏览器不会中止后台任务。

存储映射和 `aiphoto-storage-control` Docker 卷需要随部署保留。该卷记录当前目录和已添加的位置。
迁移完成后，Jenkins 会拦住移除或更换已有挂载、遮盖已迁移路径的新增映射，以及回滚到不支持迁移的旧镜像。

## 镜像构建缓存（0.16.1）

后端安装 FFmpeg 的层位于 APP_VERSION 环境变量与镜像标签之前，发布版本号变化不会再使 apk 安装层失效。原来版本元数据位于 apk 之前，每次升级都可能重新安装 96 个依赖包；前端大包警告只是构建提示，日志中的主要等待发生在后端 FFmpeg 下载。

Maven 的依赖预取、测试和打包共用 aiphoto-maven BuildKit 下载缓存；pom.xml 的版本变更仍会运行 Maven，但已下载的依赖与插件可复用。测试仍在 Jenkins Backend Test 阶段执行，镜像打包阶段使用 maven.test.skip=true，避免重复编译测试代码。

前端先在独立阶段仅将 package.json、package-lock.json 的应用根版本统一为占位值，再安装依赖。只修改应用版本时，这两个输入文件的内容保持一致，可复用 npm ci 层；依赖或其他配置改变仍会使该层失效。应用构建前 COPY 原始文件恢复真实版本。npm 另有 aiphoto-npm 下载缓存，安装使用 prefer-offline 并关闭安装阶段的 audit/fund 网络操作。

缓存依赖于相同 Docker daemon/BuildKit builder，Jenkins cleanWs 仅清理工作目录，不会清除这些 Docker 缓存。现有发布清理保留当前及上一版镜像，没有执行 docker builder prune。若 Jenkins 改用不同节点或 builder，或外部定时任务清理构建缓存，将重新安装；首次采用新 Dockerfile 也需要建立缓存。基础镜像或依赖变更时重建属于正常行为。

下一次及后续发布应重点查看后端 RUN apk add --no-cache ffmpeg 是否显示 CACHED；仅版本变化时前端 npm ci 应显示 CACHED。Maven 缓存命中时不应重复大量下载依赖。首次安装、真实镜像构建与具体节省时间需在 Jenkins 上验收。

参考：[Docker 构建缓存优化](https://docs.docker.com/build/cache/optimize/)。

## 镜像源临时故障（0.16.2）

如果构建显示 unexpected status from HEAD request ... 502 Bad Gateway，失败来自镜像仓库请求。Compose 并行构建中的其他服务可能显示 CANCELED，这是整体构建取消的结果。

后端测试镜像及 Build Images 对镜像仓库 429/500/502/503/504、TLS 握手超时、I/O 超时、连接重置和临时 DNS 故障最多尝试 3 次，间隔 5 秒。重试复用已经完成的缓存层；编译/测试失败、镜像 404、鉴权失败不会因此重试，重试耗尽保留错误退出状态。

PostgreSQL 基础镜像不再写死，可在 Jenkins Secret file 环境配置中设置：

~~~bash
POSTGRES_BASE_IMAGE=docker.io/pgvector/pgvector:pg16
~~~

默认仍为 docker.m.daocloud.io/pgvector/pgvector:pg16。也可填写 NAS 可访问的可信镜像源，但须提供包含 pgvector 的 PostgreSQL 16 镜像。镜像源持续故障时调整配置后重新运行 Jenkins；不自动切换到未经验证的镜像源，也不替换数据库卷。

### 前端 nginx / Node 镜像源（0.16.4）

若 nginx:alpine 的元数据请求持续返回 502，在 Jenkins Secret file 生产环境配置中增加或修改：

~~~bash
FRONTEND_NGINX_BASE_IMAGE=docker.io/library/nginx:alpine
# Node 镜像源也有故障时单独覆盖：
FRONTEND_NODE_BASE_IMAGE=docker.io/library/node:20-alpine
~~~

重新运行 Jenkins 后生效。两个变量默认保留 DaoCloud；也支持指定 NAS 可访问的可信镜像仓库。Docker Hub 是否可达需在 NAS 上确认。上述变量同时适用于根目录和生产 Compose，Node 的两个构建阶段使用同一镜像配置，保留依赖缓存结构。

现有构建重试已覆盖该 nginx HEAD 请求的 502；若日志最后仍然失败，请检查此前是否出现“镜像源临时故障”及 2/3、3/3 的尝试。重试耗尽后需等待镜像源恢复或调整上述配置，页面代码编译不受此次元数据错误影响。

### AI 与后端镜像源（0.16.5）

DaoCloud 同时影响多个基础镜像时，可在 Jenkins Secret file 中一次性覆盖所有服务：

~~~bash
AI_BASE_IMAGE=docker.io/pytorch/pytorch:2.3.0-cuda12.1-cudnn8-runtime
BACKEND_MAVEN_BASE_IMAGE=docker.io/library/maven:3.9-eclipse-temurin-21
BACKEND_JRE_BASE_IMAGE=docker.io/library/eclipse-temurin:21-jre-alpine
FRONTEND_NODE_BASE_IMAGE=docker.io/library/node:20-alpine
FRONTEND_NGINX_BASE_IMAGE=docker.io/library/nginx:alpine
POSTGRES_BASE_IMAGE=docker.io/pgvector/pgvector:pg16
~~~

保存 Secret file 后重新运行 Jenkins。AI 镜像保留 PyTorch 2.3.0 / CUDA 12.1 / cuDNN 8，后端保留 Java 21。两套 Compose 均支持以上参数；Jenkins Backend Test 的独立 docker build 同样读取 BACKEND_MAVEN_BASE_IMAGE，避免测试阶段仍访问旧镜像源。默认值继续保留 DaoCloud，修改仓库示例文件不会自动更新已有 Jenkins Secret file。Docker Hub 不可达时，将对应值改为 NAS 可访问的可信同版本镜像。

## 7. 运维命令

在仓库中指定生产环境文件：

```bash
./scripts/deploy.sh health /path/to/aiphoto-production.env
./scripts/deploy.sh logs /path/to/aiphoto-production.env
./scripts/rollback.sh /path/to/aiphoto-production.env
```

每次发布前的 PostgreSQL custom-format 备份保存在
`aiphoto-backups` Docker Volume，默认保留 10 份。上一版镜像信息保存在
`aiphoto-deploy-state` Volume。手动回滚只替换前端、后端和 AI 镜像，
不会删除 PostgreSQL、本地存储和照片数据。

查看备份：

```bash
docker run --rm -v aiphoto-backups:/backups alpine:3.20 ls -lh /backups
```

故障排查优先使用：

```bash
docker ps --filter name=aiphoto
docker logs --tail=200 aiphoto-ai
docker logs --tail=200 aiphoto-backend
docker exec aiphoto-ai nvidia-smi
```

如 AI 容器一直 `unhealthy`，重点检查 NVIDIA Container Toolkit、模型目录结构和
NAS 文件权限。如 Compose 报挂载源不存在，检查的是 NAS 宿主机路径，
而不是 Jenkins 容器内路径。
