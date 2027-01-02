# 后端开发

## 4.0 Web 后端开发说明

本地后端已完成本轮验证，并部署了[公网服务](../docs/服务器部署与运维.md#公网服务)。详见[后端开发与验证报告](../docs/4.0后端开发与验证报告.md)。旧版双入口仍为缺省运行方式，不能直接对公网开放。Web 版显式启用 Spring profile `web`，设置 `APP_WEB_ORIGIN` 为浏览器实际使用的 HTTPS 来源（不含路径和结尾斜杠），设置 `APP_ROOT` 为包含 `data` 的应用根目录绝对路径。请在启动前核对真实位置，Web 会把目标库升级至 V14。仅使用回环主端口，禁用第二连接器、网页初始化及桌面控制。Web 配置关闭了旧版静态资源映射。使用 `app.web.ui=true` 可启用独立的 `classpath:/ca-web/` 前端资源。[本机联调脚本](../scripts/run-web-local.sh)限定已有 V14 主库，启用 HTTPS 和 `Asia/Shanghai` 时区，详见[联调说明](../docs/4.0前端预览与验证.md#本机-web-联调)。首个管理员仅可通过受控配置初始化或由备份迁入。

Web 单包的构建配置为 Maven `-Pweb-ui`，运行配置为 Spring `web`，两者分别指定。先在 `frontend` 执行 `npm run build -- --config web/vite.config.js`，再在 `backend` 检查 `test -s target/web-resources/ca-web/index.html`，执行 `mvn -Pweb-ui compile`。检查 `target/web-build/classes/ca-web/`，确保首页和静态资源齐全。默认 Maven 构建仍供桌面版使用。发布前检查见[服务器部署与运维](../docs/服务器部署与运维.md#首次上线与数据切换)。

保持 `APP_WEB_TRUST_LOCAL_PROXY` 关闭时，仅记录直连来源，忽略转发头。仅当本机受信任反向代理独占入口且强制用实际连接地址覆盖 `X-Real-IP` 时才设为 `true`。开启后来自 127.0.0.1 的登录、身份确认及改密必须提供单个数字地址。此地址仅用于限频和审计。任何形式的转发信息都不能授予操作权限。

### 离线首次迁移

进程停止时，Web 版向应用主类传入 `restore-new-web <ZIP路径> <已存在的应用根目录>`，旧版使用 `restore-new`，两者均不启动 HTTP 服务。Web 模式仅接收 SQLite V14 的完整备份，元数据须同时包含 `databaseVersion=14` 和 `schemaVersion=7`，并包含全部 15 张表。在线预检和恢复使用同一规则。旧版 ZIP 及缺少数据库版本标记的早期开发包均不接受。V14 数据库不能用旧程序打开。只接受目标数据库和附属文件均不存在的目录。程序在目标磁盘临时目录迁移空库，用现有解析器和事务恢复，检查启用管理员、完整性和外键，关闭数据库后通过硬链接发布。需要底层文件系统支持硬链接。已存在的库仍走管理员恢复流程。不得把备份或数据库放进静态资源。

### Web 账号接口

- 登录用 `POST /api/auth/login`，请求体字段为 `studentNo`、`password`。写请求均需匹配配置的 `Origin`。浏览器接收 `__Host-ca-session` 会话 Cookie，登录响应只含身份摘要、过期时间、强制改密状态、最短新密码长度和 `sessionVersion`，不返回登录令牌。
- 刷新页面时 `GET /api/auth/session` 可用 Cookie 重新获取身份摘要。其他受保护请求须同时带 Cookie 和 `X-Session-Version`。旧页面不得自动用新版本重发旧表单。改密前仅允许会话摘要、改密和退出。改密使该用户全部会话失效，退出仅撤销当前会话。会话保存在进程内，重启后重新登录。
- `GET /api/auth/me` 读取本人资料，`GET /api/auth/history` 查询登录历史，管理员可指定 `userId`。用 `GET /api/auth/sessions` 列出本人会话，管理员可加 `all=true`。用 `DELETE /api/auth/sessions/{id}` 撤销本人或管理员有权管理的会话，列表编号不能登录。
- 首次密码由本地 ICU4J 离线转写汉字并取小写首字母，部分多音姓氏使用常见姓氏读音。英文按字母小写，忽略空白、中点和连字符。无法处理的字符在建档或预检时报错。特殊读音可由管理员人工重置。历史账号不会在升级时重算密码。

### 设备与培训

现场授权、签名及任务请求见[设备接口](../docs/设备授权与签到台设计.md#web-后端接口)。参与名单和默认时长共享[场次覆盖规则](../docs/签到与时长状态矩阵.md#统一时长接口)。管理人员使用原有的值班日、时段及有效时长 API，全站共用。

### 角色入口与排班

- 登录后使用 `GET /api/me/modules` 读取[后台入口](src/main/java/com/ca/attendance/access/WebModules.java)编号列表。普通成员返回空列表，部长 7 项，会长 14 项，管理员 15 项。部长独立的技能考核入口不分配给会长和管理员，后两者通过成员名册维护考核。
- 4.0 数据中心通过 `GET /api/exports/reports/options` 获取可用字段、分组、学期与培训场次。同路径下的 `POST /preview` 和 `POST /excel` 接收相同的 `config`，预览后下载带回 `revision`。明细和汇总先后筛选，各自应用“全部”或“任一”。单来源日期范围内最多读取 50,000 条明细，预览最多返回 50 行。周月学期台账保留专用接口，直接下载时客户端自动取得版本。
- `GET /api/exports/reports/templates?shared=false` 获取当前账号模板，协会模板用 `shared=true`。同地址 POST 带库版本写入或删除，服务端从会话确定拥有者。每库上限 100 项。复用版本化 `app_settings` 与审计，配置键为 `web.reports.shared` 或 `web.reports.<用户编号>`。格式 7 备份已有该表，恢复时验证模板及共享字段。新版备份无此键时按空模板库读取，无新增表或版本迁移。
- Web 的成员、固定排班和培训导入必须先将文件提交给对应的 `/import/preview`，再把响应的 `token` 作为 `previewToken` 与原文件一并提交给 `/import`。确认绑定账号、文件、目标和业务快照，回执、业务写入和审计同事务。冲突时重新校验。桌面版保留原导入方式。
- `GET /api/schedules/week` 可带 `date`，返回该日所在周的七天概览。部长仅可用该排班接口。会长和管理员继续用 `/api/schedules` 管理排班。Web 成员名册和成员自定义导出对会长隐藏管理员档案，最近登录字段及完整日志限管理员。
- `GET /api/skill-assessments/overview` 面向后台三种角色。部长用 `GET /api/skill-assessments/today` 和 `PATCH /api/skill-assessments/{id}` 登记今日符合条件的普通成员，提交当天日期和两项考核的新旧状态。

### 个人中心与公告

| API | 说明 |
| --- | --- |
| GET `/api/me/home` | 本人资料、考核、值班、培训与合计及近期公告。默认当年年初到今天。接受下节日期筛选，成员身份只取自会话。 |
| GET 或 PUT `/api/me/preferences` | 个人主题 `theme` 和动画 `animations`，均可留空。传空对象恢复跟随。保留原有资料、个人值班和培训记录接口。 |
| GET `/api/public/announcements`、GET `/api/announcements` | 匿名仅公开，登录查看全部有效公告。置顶在前，同组按发布时间和编号倒序。支持 `page` 和 `size`，每页至多 100 条。标题与正文按纯文本展示。 |
| GET `/api/announcements/manage` | 会长或管理员分页查看全部状态，含草稿、定时、有效、过期和撤回。 |
| POST `/api/announcements`、PUT `/api/announcements/{id}` | 全量保存 `title`、`content`、`state`（DRAFT 或 PUBLISHED）、`pinned`、`publicVisible`、`startsAt`、`endsAt`。默认草稿、内部可见。时间为 Unix 毫秒，起始含、结束不含。编辑必须带原 `revision`。 |
| POST `/api/announcements/{id}/withdraw`、DELETE `/api/announcements/{id}` | 查询参数带 `revision`。会长和管理员可以撤回，仅管理员可删除。 |

### 基本设置与学期

- `GET /api/public/brand` 公开显示名称及徽标。后台 `GET /api/settings/brand` 返回 `revision` 和 `value`，管理员用同结构 PUT 更新 `systemName`、`associationName` 和可选的 Base64 PNG `logoPng`。登录后用 `GET /api/settings/about` 查看版本信息和帮助，鸣谢沿用原接口。
- `GET /api/settings/calendar` 返回版本和 `value.terms`。会长、管理员用同结构 PUT 更新学期列表，每项含 `name`、学年起始年份 `year`、`from`、`to`，日期含首尾。禁止交叠。学年范围最长 366 天，和统计限制一致。
- `GET /api/settings/date-ranges` 返回本学期、上学期、本学年。按最近已开始学期计算，假期沿用刚结束的学期。统计、标准导出、培训、值班和个人记录可选 `range=CURRENT_TERM`、`PREVIOUS_TERM`、`SCHOOL_YEAR`，或传原 `from`、`to`。自定义导出在 `filters` 中传相同筛选条件。

### 安全与维护

- 管理员用 `GET/PUT /api/settings/security` 读取或按版本保存策略，保存后所有会话失效。默认值为 `sessionHours=12`、`maxSessions=3`、`passwordLength=8`、`maxFailures=5`、`lockMinutes=10`、`verifyMinutes=5`。同时登录超限时撤销最早的会话。新密码最大 64 字符且不超过 72 个 UTF-8 字节。固定初始密码和首次改密要求不受长度下限影响。
- 用 `GET /api/settings/security/events` 获取安全事件摘要，`GET /api/settings/security/locks` 只列已建档账号的锁定编号和截止时间，`POST /api/settings/security/unlock/{id}` 解锁。登录和口令确认共享失败限制。登录或验证超过有效窗口后，完整备份下载、删除、恢复和预检、重置密码、修改安全与维护设置、调整设备数量、删除成员、永久删除维修记录或导出操作日志等操作返回 428。以 `POST /api/auth/verify` 提交当前 `password`，通过后再确认原操作。验证不延长会话。
- 管理员用 `GET/PUT /api/settings/maintenance` 维护 `enabled`、`message`、`backupHours`、`logDays`。公开提示只从 `GET /api/public/maintenance` 返回。维护期间保留读取、登录与会话、备份管理及维护开关，普通写入和现场接口返回 503。实际恢复期间拒绝其他新写入，恢复成功后须重新登录和授权设备。
- 定时备份、日志清理默认关闭（0），开启后每分钟检查，进程首次检查时执行一次。日志清理最少保留 30 天，每次先备份，单开清理按 24 小时间隔。备份文件沿用配置的保留数量及体积。管理员用 `GET /api/maintenance/runtime` 查资源、数据库、备份、在线人数、任务结果及请求排队统计，用 `GET /api/maintenance/integrity` 检查 SQLite 和外键。维护策略随格式 7 恢复，恢复前须核对备份来源。

### 记录冲突和重试

- Web 维修建单需带 `Idempotency-Key`，8 至 80 位字母、数字、下划线或连字符。相同账号、标识和参数可在 30 天内重取结果。变更内容须换新标识。记录被移除后不再返回原明细。
- 值班单条审核、编辑、删除，成员名册编辑及考核修改，排班修改或归档，维修编辑、移入回收站、恢复、永久删除，培训场次和参与记录编辑、删除时，传 `X-Record-Version`，取读取结果中的 `revision`。缺失或不匹配则返回 409。全场时长覆盖使用专门的整场预览版本。
- 批量审核选中项传 `revisions`，按记录编号映射到各自的版本。全量审核传待审队列的 `queueRevision`，包含列表未显示的其余待审项。部长仅能审核普通成员。冲突后保留输入、重新查询并由用户核对，不自动覆盖。

## 3.6.7 原有说明

Java 21、Spring Boot 4、Spring JDBC、SQLite 模块化单体，提供 REST API、静态前端、Excel/协议生成和备份恢复。需要 JDK 21 与 Maven 3.9+，不需要独立数据库服务。

## 隔离运行

在 `backend/` 中运行，使用每次唯一的临时数据目录：

```powershell
$env:APP_ROOT = Join-Path $env:TEMP ('ca-attendance-dev-' + [guid]::NewGuid().ToString('N'))
mvn spring-boot:run
```

服务默认绑定 `127.0.0.1:8080`；远程管理连接器为 `127.0.0.1:8081`，3.6.0起接受四种角色登录，远程部长按方法/路径允许集合只读（保留本人账号维护、标准统计导出、维修协议），远程成员仅本人资料/密码/记录/鸣谢；会长与管理员沿用原授权，禁止初始化、公开签到及桌面控制。源码环境可以用 `APP_PORT`、`APP_REMOTE_PORT` 隔离端口；桌面发行版保持固定端口。测试结束停止该后端，不复用正式 APP_ROOT。

若需后端直接提供前端页面，先在 `frontend/` 执行 `npm ci`、`npm run build`。输出写入后端的 `src/main/resources/static/`，不要手工编辑生成文件。

## 构建与测试

```powershell
mvn -q test
mvn package
```

输出为 `target/attendance-backend.jar`。集成测试使用临时 SQLite；迁移机制见 [数据库说明](../database/README.md)，备份与回滚验证见 [数据安全演练记录](../docs/verification/数据安全演练记录.md)。

## 接口与权限

接口清单和授权规则统一维护在 [角色权限矩阵](../docs/角色权限矩阵.md)，避免在本文件重复维护整份路由表。具体请求结构查看对应 Controller、DTO 与测试。

- 登录使用 `POST /api/auth/login`，受保护请求携带 Bearer 令牌；远程入口在登录和每次鉴权时都检查角色。
- 全新空库通过 `/api/setup/initialize` 创建首位管理员；不提供绕过登录的管理员恢复入口。
- `/api/desktop/shutdown` 仅供 Electron 主进程控制，同时要求回环来源与启动时随机生成的控制令牌，普通页面不能调用。
- Controller 负责映射、转换和响应，Service 负责权限、事务与业务编排；业务写入与审计保持一致。
- 成员读取接口及 `GET /api/auth/me` 返回 `disassemblyAssessment` 和 `osReinstallAssessment`，取值为 `PASSED` 或 `NOT_PASSED`。会长和管理员通过 `PATCH /api/users/{id}/assessments` 维护普通成员的两项考核，可独立提交其中一项，并可提供 `reason`。职位调整时由数据库自动落实任职账号的两项通过规则。
- 本机部长通过 `GET /api/skill-assessments/today` 读取当天从签到台签到的启用普通成员，待审核签到计入，已驳回和补登排除。`PATCH /api/skill-assessments/{id}` 提交名单日期、两项新状态和两项原状态。后端重新检查当天签到与原状态，变动时返回 409。保存与操作日志同事务，远程部长不能调用该组接口。
- 成员联系方式统一由UserInputPolicy校验：电话可空或11位大陆手机号；QQ可空或5—20位数字、首位非0，始终按文本保存。个人资料、新增/编辑及成员导入复用规则；Excel超过15位的数字型QQ单元格拒绝导入，要求从原始号码以文本重填。
- 管理员恢复前可通过`POST /api/maintenance/backups/restore/preview`检查旧备份联系方式。恢复仍完整解析原档案；仅显式`clearInvalidContacts=true`且`reviewHash`匹配所传文件SHA-256时允许把错误的users.phone/qq置空。未确认或文件不一致在备份/数据库写入前拒绝。正确联系方式、其他字段及原始上传文件保持；清空数量与恢复审计同事务，成功提交后才撤销全部会话。

配置入口为 [application.yml](src/main/resources/application.yml)，开发规则见 [AGENTS.md](../AGENTS.md)。
