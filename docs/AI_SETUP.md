# AI 模型安装与验收（0.11.0）

## 安装模型

内置模型从挂载的 `/models` 目录推理，不会在启动时下载权重。`AI_MODELS_PATH` 指向 NAS 宿主机的模型目录，后端和 AI 服务必须挂载同一个目录。

在设置 → 模型管理 → 在线下载中，可以下载 Chinese-CLIP ViT-B/16、InsightFace buffalo_l 和 YOLOv8n/s。下载完成后点击“设为当前模型”：后端会安装文件，向 AI 服务发送配置，并检查真实加载结果。只有成功加载后任务才显示已安装；激活失败会保留错误信息，可以修正后再试。

### 在线下载代理

管理员可在「设置 → 模型管理 → 在线下载」选择已启用的系统代理。修改在开始、继续或重试下载时生效。所选代理被停用或删除后，请重新选择。选择「部署默认配置」时，使用以下部署设置。可在 Compose 的 `.env`（Jenkins 部署使用生产环境凭据文件）中添加：

```dotenv
MODEL_DOWNLOAD_PROXY=http://192.168.1.20:7890
```

将地址替换为后端容器能访问的 HTTP 代理。代理无需认证，并需允许 HTTPS 下载使用 CONNECT。留空时沿用原有连接方式。更新到支持该配置的版本后，重新创建后端容器，再从模型管理页重试下载。根目录 Compose 部署可运行 `docker compose up -d --build backend`，Jenkins 部署按原流程重新部署。

下载文件位于 `.downloads`，安装结果位于 `installed/<任务 ID>/`，不会覆盖正在使用的模型。完成的下载会在模型目录保存记录，后端重启后仍可从在线卡片启用。旧版本留下的无记录临时文件无法自动匹配到某个模型。若旧权重已安装，可在「本地模型」使用实际路径；若只有无记录的临时文件，则可重新下载。

也可手动安装以下默认布局：

```text
模型根目录/
├── chinese-clip/clip_cn_vit-b-16.pt
├── insightface/models/buffalo_l/
│   ├── det_10g.onnx
│   ├── w600k_r50.onnx
│   └── 其他 buffalo_l ONNX 文件
├── ultralytics/yolov8n.pt
└── blip2/
    ├── config.json
    ├── preprocessor_config.json
    ├── tokenizer_config.json
    ├── tokenizer 所需的词表等文件
    └── 全部模型权重及分片索引
```

- CLIP 目前支持与数据库 512 维向量一致的 Chinese-CLIP ViT-B/16 官方 checkpoint。可以配置自定义文件名，但文件必须具有正确的 `state_dict` 和模型架构；`open_clip_pytorch_model.bin` 不能靠重命名变成兼容权重。切换到不同架构或维度需要另外设计向量重建与数据迁移，不能直接切换。
- InsightFace 路径需要采用 `<root>/models/<模型名>` 结构，并具备检测和识别模型。
- YOLO 使用目标检测 `.pt` 权重；分类专用模型不提供目标框，因此会被明确拒绝。
- BLIP-2 默认禁用。准备完整的本地 Hugging Face 模型目录后，在“本地模型”页启用并保存。仅上传一份 `.bin` 不足以安装 BLIP-2；缺文件时会显示具体错误。推理默认生成模型支持的描述，不保证中文输出。
- OCR 和内容安全尚未接入推理；界面会明确显示暂未支持。重复照片检测是内置哈希功能，无需下载模型。

官方模型来源：[Chinese-CLIP](https://github.com/OFA-Sys/Chinese-CLIP)、[InsightFace 模型包](https://github.com/deepinsight/insightface/releases/tag/v0.7)、[Ultralytics 权重](https://github.com/ultralytics/assets/releases/tag/v8.2.0)。

## 索引与重试

索引按向量、人脸、标签、描述分别保存结果和完成标记。一个模型未配置或推理失败时，其他已启用模型继续分析；禁用模型不会调用。任务结果记录失败阶段，“全部索引”会筛选已启用模型中未完成的阶段，重试不会重复插入人脸、修改人工标签或累计人物照片数。

旧数据中已有的人脸会保留原有分配。迁移会按不同照片重算人物数量，但不会自动删除历史重复的人脸记录。旧数据无法判断“没有人脸/没有目标”是否已分析，因此首次补索引可能再运行一次相关检测。

上传任务在事务提交后启动。新上传、采集入库和新建扫描目录中的照片保存触发用户 ID，人脸阈值使用该用户的设置；历史照片没有用户信息时，手工“全部索引”使用发起用户的设置，其他历史后台导入使用默认阈值。

搜索、人脸和相册训练的阈值都按相似度理解：数值越大，匹配越严格。语义搜索保留原始中文查询。训练相册先计算样本向量的平均原型，再一次检索所有满足相似度的照片，并排除已在相册的照片；这是原型匹配，并非模型微调。

视频取中间代表帧，无法读取中间帧时回退到首帧。所有模型使用同一抽帧规则，便于保持坐标一致。当前结果代表这一帧，不代表对整段视频的全时段分析；图片按 EXIF 方向统一解码。

## GPU 与验收

开发 Compose 的 GPU 声明默认关闭。在具备 NVIDIA Container Toolkit 的宿主机上，可用：

```bash
docker compose -f docker-compose.yml -f docker/docker-compose.gpu.yml up -d --build
```

Jenkins 部署继续使用既有 `ENABLE_GPU` 参数。模型驻留数量由 `AI_MAX_LOADED_MODELS` 控制，默认一份；根据实际显存选择数量，BLIP-2 的额外显存需求需要单独评估。

部署后建议使用独立测试图片和视频依次检查：

1. `/models` 中模型路径、启用状态、错误信息与真实加载状态。
2. 图片、视频索引，人物、动物、食物和植物分类，以及启用 BLIP-2 后的描述。
3. 暂时禁用一个模型，确认其他阶段继续成功；重新启用后补索引，确认成功阶段不重复。
4. 使用 80% 与较低相似度检索，确认更高阈值收窄结果。
5. 用多张样本训练相册，确认新增全部符合阈值的照片；再次训练不产生重复关联。
6. 模型激活失败时确认旧配置保留，随后修复文件并再次加载。

本次代码验证包括 61 项后端测试、9 项 AI 服务回归测试、前端类型检查与生产构建、开发 Compose/GPU 覆盖配置解析。AI 测试使用模型替身并实际验证图片解码与视频抽帧；真实权重推理、PostgreSQL 迁移执行及容器 GPU 可见性仍需在部署环境验收。
## Qwen 详细描述

详细描述使用 NAS 或局域网中的 Ollama，模型为 `qwen2.5vl:3b`。在运行 Ollama 的机器上执行：

```bash
ollama pull qwen2.5vl:3b
```

Docker 方式安装 Ollama 时，可在其容器内执行 `docker exec ollama ollama pull qwen2.5vl:3b`。模型由 Ollama 下载和管理。

在 Jenkins 的生产环境变量文件中设置 `QWEN_OLLAMA_URL=http://NAS局域网地址:11434`，地址必须能从 aiphoto 的 AI 容器访问。若两者已加入同一个 Docker 网络，也可以使用 Ollama 容器的网络别名。Ollama 接口仅开放给需要访问的本地服务。

发版后，单张照片、批量索引和补建索引均可勾选「详细描述」。结果直接以中文生成，保存后可在照片信息侧栏和单张任务详情查看。Ollama 会在每次请求结束后释放模型驻留，以便其他模型使用显存。
