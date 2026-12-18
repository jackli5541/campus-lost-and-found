# 校园失物招领

当前支持邮箱注册、登录、恢复会话、修改昵称与头像、退出。游客可按关键词搜索拾获物、查看详情和校园地图。发布者登录后可上传主图、发布和管理自己的拾获物。用户可登记遗失物品、查看匹配线索、申请认领并跟进线下交接。

## Docker 部署

在 Linux 服务器安装 Docker Engine 和 Docker Compose 插件后，克隆本仓库。Compose 会构建 Vue 前端（Caddy 提供静态文件和 HTTPS）、Java 21 后端，并启动 PostgreSQL 18。服务器上无需另外安装 Node.js、Java 或 PostgreSQL。

```bash
git clone https://github.com/jackli5541/campus-lost-and-found.git
cd campus-lost-and-found
cp .env.example .env
chmod 600 .env
nano .env
```

将 `.env` 中 `SITE_ADDRESS` 与 `APP_ORIGIN` 改为实际访问地址，例如 `https://你的服务器IP`（用实际 IP 替换，末尾不加 `/`），并填写强 `POSTGRES_PASSWORD`。可以通过 `openssl rand -hex 24` 生成口令。

- 公网 IP 演示：将 `TLS_MODE` 设为 `public_ip_tls`，服务器须拥有可从互联网直接访问的公网 IP，并开放 TCP 80 和实际 HTTPS 端口。Caddy 使用 Let's Encrypt ACME 的 `shortlived` 配置通过 HTTP-01 申请、续期短期 IP 证书。若 443 已被占用，可配置 `WEB_HTTPS_BIND=8443` 和 `APP_ORIGIN=https://实际IP:8443`，`SITE_ADDRESS` 仍为 `https://实际IP`。
- 公网域名部署：将域名的 A 记录解析到服务器公网 IP，设置 `SITE_ADDRESS=https://你的域名`、`TLS_MODE=public_domain_tls`，并开放 TCP 80 以自动申请、续期域名证书。直接使用 443 时设置 `APP_ORIGIN=https://你的域名`；直接使用 8443 时设置 `WEB_HTTPS_BIND=8443` 和 `APP_ORIGIN=https://你的域名:8443`。如果宿主机通过按 SNI 分流的 TCP 代理将公网 443 转发到 8443，则仍设置 `WEB_HTTPS_BIND=8443`，但 `APP_ORIGIN=https://你的域名`。
- 内网 IP 演示：将 `TLS_MODE` 设为 `internal_tls`。Caddy 使用自身 CA 签发 HTTPS 证书。如要完整演示登录、录音等功能，在各演示设备上安装并信任该 CA 的根证书。仅分发公开根证书，服务器 CA 私钥保存在 Docker 卷中。
- 地图和寻物助手可选配。高德 Web Key 及安全密钥填入 `VITE_AMAP_KEY`、`AMAP_SECURITY_CODE`，AI 网关和模型配置使用 `ASSISTANT_*` 环境变量。配置文件勿提交到仓库。

启动并检查服务：

```bash
sudo docker compose up -d --build --wait
sudo docker compose ps
sudo docker compose logs --tail=50 backend web
```

在浏览器打开配置的 HTTPS 地址。如果使用内网证书，可在启动后导出根证书并在演示设备的系统可信根证书库中导入：

```bash
sudo docker compose cp web:/data/caddy/pki/authorities/local/root.crt ./campus-root.crt
```

已有公网 IP 证书的访问者可以直接使用 HTTPS 链接。正式演示前确认登录、地图、图片上传和 AI 助手所需的配置均可用。

后续更新：

```bash
git pull --ff-only
sudo docker compose up -d --build --wait
sudo docker compose ps
```

停止服务使用 `sudo docker compose down`。数据库、媒体文件和核验密钥保存于 `postgres-data`、`media-data` 卷，证书保存在 Caddy 数据卷中。日常更新和停机后数据仍保留，勿在需要保留数据时使用 `docker compose down -v`。本地开发库中的已有数据若需用于演示，应另行迁移数据库和对应媒体目录（包括 `.proof-key`）。

部署入口使用 80 和 443 端口，后端与数据库仅在 Compose 内部网络访问。

## 本地启动

需要 Java 21、Maven、Node.js 22.12+ 和 PostgreSQL 18。创建一个空数据库，例如 `campus_lost_found`，并准备有权对该库执行迁移的 PostgreSQL 账号。

在仓库根目录打开 PowerShell 启动后端，并通过当前终端环境提供数据库连接信息。

```powershell
$env:JDBC_URL = 'jdbc:postgresql://127.0.0.1:5432/campus_lost_found'
$env:DB_USER = 'campus'
$env:DB_PASSWORD = Read-Host -Prompt '数据库口令' -MaskInput
mvn -f backend/pom.xml spring-boot:run
```

需要分离迁移和运行角色时，设置 `MIGRATION_DB_USER` 和 `MIGRATION_DB_PASSWORD`，并向运行角色授予应用表及所用序列的权限。应用启动时通过 Flyway 执行数据库迁移。

另开一个终端启动前端。

```powershell
cd frontend
npm ci
npm run dev
```

打开 [http://localhost:5173](http://localhost:5173)。开发服务器将 `/api/v1` 代理到本机 8080 端口。若 API 使用其它端口，在启动前端前设置 `CAMPUS_API_TARGET`。本机开发使用 `localhost`，真机访问时通过 HTTPS 同源入口，并让后端 `APP_ORIGIN` 与浏览器地址的协议、主机、端口一致。

## 认证、拾获物与地图

- 一次性挑战有效期为 2 分钟，凭据使用 `RSA-OAEP-256/A256GCM` 封装。会话有效期为 8 小时，通过安全 Cookie 和服务端摘要确认。已登录写请求另需 CSRF 令牌。
- 单进程开发可用启动时生成的 RSA 密钥。多实例运行时为各实例配置共享的 `AUTH_PRIVATE_JWK_PATH`，指向仓库之外的私有 RSA JWK 文件。来源限流使用后端看到的连接地址，开发代理后的请求共享来源额度。
- 主图接受 JPEG、PNG 和 WebP。上传后统一重编码为 JPEG 并移除元数据，文件默认保存到后端启动目录下的 `campus-media`。可通过 `MEDIA_DIRECTORY` 指定独立的持久化目录。公开主图由 API 按当前物品状态授权。
- 底部校园地图展示用户在发布时自主标记的拾获和遗失地点，以 GCJ-02 保存实际经纬度。校园公共区域仍用于原有匹配和筛选，用户所选实际位置独立保存。地图仅展示开放拾获物与已公开寻物启事中有真实坐标的记录，支持物品搜索、类型和类别筛选、当前位置附近的直线距离排序。点击标点打开公开详情卡，同一坐标多条记录可在卡片内切换。
- 拾获物详情支持公开评论，登录后可发表评论、搜索和删除自己的评论，或向发布者发送双人图文留言。留言图片仅会话双方可查看。

### 启用高德地图

1. 在高德开放平台为应用添加「Web 端（JS API）」Key，按控制台要求配置开发及部署域名。
2. 将 `frontend/.env.example` 复制为 `frontend/.env.local`，填入 `VITE_AMAP_KEY` 和 `AMAP_SECURITY_CODE`，然后重启 Vite。Vite 开发和预览服务器会将 `/_AMapService/` 下的请求转发到 `https://restapi.amap.com/` 并附加 `jscode`。
3. 部署静态文件时，在构建环境设置 `VITE_AMAP_KEY`，并在站点的同源反向代理配置 `/_AMapService/`。安全密钥由反向代理配置提供。转发规则见[高德安全密钥配置](https://lbs.amap.com/api/javascript-api-v2/guide/abc/jscode)。

新发布需要高德地图完成手动选点。未配置 Key 或底图加载失败时，地图浏览保留真实坐标对应的公开列表，发布页提示地图不可用。查看校园地图及手动选点无需定位权限。点击定位当前位置后才申请定位权限，结果转换为高德坐标并可继续手动修正，定位失败保留手动选点。

## 寻物助手

底部「寻物助手」在各页面共用，支持多轮聊天和连续工具调用。直接描述丢失物品即可查询真实拾获记录，在聊天内查看候选照片及详情；也可查询本人已有寻物登记及匹配线索。需要登记寻物、发布拾获物或提交认领时，助手生成可编辑确认卡，用户确认后由客户端调用现有业务接口提交，沿用登录、CSRF、权限、服务端校验与幂等机制。照片可在确认卡补充，私密核验线索在卡片中单独输入，不作为模型上下文。点击聊天提示或输入 `/` 仍可选择图片描述、遗失路线回溯技能，并将核对后的建议回填现有表单。首次发送前须同意将本次材料、近期对话及必要工具查询结果提供给模型；清空对话或切换账号后需重新确认。服务不可用时仍可通过常规页面操作。

后端通过环境变量读取兼容 Chat Completions 和 Audio Transcriptions 的模型服务配置。聊天模型需要支持 Chat Completions 的 Function Calling（`tools`、`tool_calls` 和 `tool` 消息）。聊天模型和视觉模型相同（含未单独设置视觉模型的情况）时，自动模式将本轮文字与照片放在同一条消息内；网关须支持流式多模态请求与工具调用。使用独立视觉模型时，自动模式通过识图工具调用它。路线分析模型需要支持 JSON 对象响应，语音模型需要支持浏览器录音格式。

助手默认每个后端实例同时处理 4 个请求，最多排队 12 个，最长等待 8 秒。单账号同时只能处理 1 个请求，每分钟最多 10 次。临时网络错误、上游限流和服务故障可自动重试 1 次，流式响应已输出文字后保留现有内容并提示用户重试。可通过 `ASSISTANT_CONCURRENCY`、`ASSISTANT_QUEUE_SIZE`、`ASSISTANT_QUEUE_WAIT_SECONDS`、`ASSISTANT_REQUESTS_PER_MINUTE`、`ASSISTANT_RETRIES` 配置。

发布拾获物时，助手根据用户文字、校园目录和需要识别的照片填写确认卡，上传的照片直接复用到待发布信息。若已知拾获区域，确认卡预填该区域中心作为建议位置。用户核对、微调并点击确认发布后才提交。

本地使用时，将根目录的 `.env.example` 复制到 `.local/assistant-provider.env` 并填入 API Key。后端启动时会读取该文件。模板已填写学校网关地址和 `deepseek-flash`，可用于聊天与路线回溯。如果聊天模型不能接收图片，可单独配置视觉模型。录音转写需要另配音频模型。部署时也可以直接设置同名环境变量。

| 环境变量 | 用途 |
| --- | --- |
| `ASSISTANT_API_BASE` | 服务的 HTTPS 基础地址，包含 API 版本路径，如 `https://api.openai.com/v1`。本机测试可用回环 HTTP。 |
| `ASSISTANT_API_KEY` | 服务端读取的模型服务密钥。本机独立运行可用 `Read-Host -MaskInput` 读入口令。 |
| `ASSISTANT_CHAT_MODEL` | 支持函数工具调用的对话模型，未单独指定时使用路线分析模型。 |
| `ASSISTANT_VISION_MODEL` | 提供者支持图片输入的模型标识，留空时复用聊天模型。 |
| `ASSISTANT_ROUTE_MODEL` | 提供者支持 `json_object` 响应格式的文本模型标识。 |
| `ASSISTANT_SPEECH_MODEL` | 提供者支持音频转写的模型标识。 |

模型地址及模型名配置后需要重启后端。联调使用虚构行程和普通物品图片。真机需经同源 HTTPS 访问，同时验证浏览器麦克风权限、键盘和录音格式。图片和录音只作为当前请求输入处理，近期最多八轮对话作为后续消息的上下文，助手对话保留在当前页面会话中，切换底部导航时收起并保留，账号变更时清空。

发布表单在此浏览器按账号和表单保存草稿，普通草稿保留七天。响应中断时保留待核实提交标识，重开后可核对或重试，超过幂等窗口时请先到「我的发布」核对结果。

## 寻物登记与匹配

底部「寻物」提供公开寻物启事的列表和详情，可搜索关键词、按类别和区域筛选。新建启事先保存自己的寻物登记，再在登记详情里的「公开寻物启事」确认发布。已有登记默认仍为私有；登记照片随公开启事展示，私密核验内容保持私有。启事可随时撤下，撤下不影响自动匹配。其他用户可通过启事的「提供线索」进入站内留言。

助手也可搜索公开启事，在聊天中完成登记后生成公开启事确认卡，或为已有本人登记准备公开启事。发布前需要单独确认。

- 寻物登记需填写类别、区域和 1～5 项公开特征。遗失时间按北京时间填写，可以留空。物品照片可选填一张，在登记中由本人查看，公开启事可见时所有人均可查看。匹配线索不包含照片或私密核验正文。
- 登记和拾获物变更后会异步重新匹配。登记人从详情查看线索，拾获者从「我的发布」进入物品的匹配线索。双方的已读与忽略状态各自独立。
- 核验特征使用 AES-GCM 加密。本地默认将密钥保存于媒体目录的 `.proof-key`，备份时需保留该密钥。多实例部署可通过 `APP_PROOF_KEY` 提供相同的 Base64 编码 32 字节密钥。已存密文依赖原密钥，已有数据的部署切换配置时应继续使用相同密钥。

## 认领与交接

- 申请人可从拾获物详情直接申请，或从匹配线索发起与寻物登记关联的申请。「我的认领」可查看申请、处理记录并撤回进行中的申请。
- 发布者从「我的发布 → 认领申请」处理收到的申请。选中申请后，双方可通过站内留言安排线下交接，发布者在实际交还后确认完成。完成时，其余进行中的申请会关闭。
- 关联申请提交后，寻物登记进入核验中。交接完成后标记找回。申请拒绝、撤回或关闭时恢复开放。申请填写的核验特征以密文保存，只有申请人和发布者能在详情中查看。

## 媒体与后台运行

图片上传中断或上传一小时后仍未绑定，后台会回收对应文件。已绑定图片继续按物品状态、当前头像或会话成员授权访问。定期备份数据库、媒体目录和核验数据密钥。

恢复演练可在所有实例设定 `MEDIA_CLEANUP_ENABLED=false` 和 `MATCH_WORKER_ENABLED=false` 后启动，先核对数据与文件，再恢复任务处理。这两个环境变量默认开启。请求日志提供请求 ID、路由模板、状态和耗时，匹配任务日志提供待处理数、最久等待时间与失败数。操作步骤见[媒体与运行支撑](docs/design/modules/07-媒体与运行支撑.md#5-观测和恢复)。

业务规则见 [身份与资料设计](docs/design/modules/01-身份与资料.md)、[拾获物与地图设计](docs/design/modules/02-拾获物与地图.md)、[评论与双人留言设计](docs/design/modules/03-评论与双人留言.md)、[寻物与匹配设计](docs/design/modules/04-寻物与匹配.md)和 [认领与交接设计](docs/design/modules/05-认领与交接.md)。

## 加载性能

- 地图使用 /api/v1/map/points 按当前视野查询公开坐标，单次最多 200 条，范围过大时提示放大地图或筛选。缩放和平移会取消之前的请求；较低缩放级别会聚合附近标记。底图不可用时仍能查询校园范围的公开信息。
- 列表图片请求 480px 缩略图，详情保留 1600px 以内的原图，新上传文件同时生成缩略图。历史图片在请求缩略图时即时转换，沿用原图访问控制。
- 首页直接加载，其他路由与寻物助手首次打开时加载。助手再次打开时保留其会话状态。
- 本地 Material Symbols 字体仅包含当前页面和 Quasar 使用的符号，保留填充和字重变化。新增图标后在 frontend 中运行 python scripts/subset-icons.py 重新生成字体，脚本需要 Python fonttools、brotli 和 npm ci 安装的前端依赖。
- 部署时 Flyway 自动应用 V010 地图坐标索引。

### 搜索、分页和缓存

- 拾获物和寻物启事采用 PostgreSQL GIN 字符及相邻字符索引，支持单字、双字中文和短语中的关键词；最终仍采用原有的字面子串匹配。先尝试最近 200 条候选记录，常见关键词填满一页时直接返回，避免为常见词处理大量索引结果。
- 招领列表的状态条件通过 /api/v1/items 的 status 参数传到服务端（OPEN、HANDOVER、CLAIMED，可省略）。游标与搜索和筛选条件绑定。挂签墙每页 6 条，列表每页 10 条，前端仅缓存最近 5 页数据，60 秒失效，保留回退分页所需的游标。
- 校园区域和物品分类使用 60 秒的进程内/浏览器内存缓存，请求失败时不缓存。Vite 的哈希静态资源可长期缓存，HTML 入口始终重新验证。
- 已发布拾获物和当前头像支持 ETag 条件请求，每次仍校验访问权限。消息、遗失登记和未发布图片维持 no-store。删除或撤回后即使携带旧 ETag 也不会返回 304。
- Flyway 自动应用 V011 搜索及组合筛选索引。初次建立索引可能暂时增加数据库 CPU 和磁盘使用，建议在低峰部署。升级后旧物品游标需刷新列表重新获取。
