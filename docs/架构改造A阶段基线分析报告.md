# A 阶段基线分析报告

**基线：main `a6dc109`，Web 4.0.0。** 本文对应[架构改造任务 A01–A04](架构改造分阶段开发任务清单.md)和[架构方案](系统架构改造方案.md)。结论来自当前工作区源码、配置和已归档的项目验证记录。未启动服务、读取业务库、执行业务写入、访问生产系统或改变程序。未把测试文件存在当作本次测试通过。

## 结论与任务状态

| 任务 | 本轮交付 | 状态 |
| --- | --- | --- |
| A01 | 14 个服务端顶层字段、1 个客户端身份字段、嵌套字段、调用与替代关系 | 已完成静态清单，删除前仍要验证兼容客户端 |
| A02 | 按角色拆解四条路径、读取次数公式、返回行数构成、采样表和判定方法 | **部分完成，当前环境实测样本 0** |
| A03 | 17 个后台入口及个人、匿名、设备边界，允许与拒绝用例，复核条件 | 已完成对照表，未执行真实会话验收 |
| A04 | 代码与发布物对应关系、回退条件、旧标签及数据兼容矩阵 | 已完成仓库基线登记，现场安装状态未核实 |

**当前能据此做的决策。** 可用本报告评审 B01 的中断恢复协议和 C01 的接口差异。先保留旧工作区。维修试点要同时解决无日期查询、接修扩展、统计总数和两种版本的问题。现有材料不足以认定读写延迟达标，不能据此降低兼容范围或宣布 A02 完成。

**依据与范围。** FBIP 的数据访问规范用于核对查询边界、参数与分页，数据权限规范用于核对范围和候选，单据规范用于核对状态与并发版本，业务日志规范用于区分审计和展示。HR 路由暂无考勤专项目录内容，业务以[项目权限矩阵](角色权限矩阵.md#web-版权限)、[现场规则](签到与时长状态矩阵.md)、[设备设计](设备授权与签到台设计.md)为准。未使用缺失的外部 FBIP 检查清单。所有拟替代路径均需先核对契约，表中的“拟增”尚无实施授权。

## A01 工作区数据依赖

### A01.1 请求和数据流

1. [LocalApp.vue 104–145](../frontend/src/web/preview/LocalApp.vue#L104) 以登录或已有会话取得身份。强制改密时停在改密流程。已有同一会话和已加载数据时可提前返回。正常首次加载通过绑定会话的客户端请求 `GET /api/me/workspace`。本地阅读分支使用 `local/workspace`，不能把两条路径等同。
2. [WorkspaceQuery 51–155](../backend/src/main/java/com/ca/attendance/access/WorkspaceQuery.java#L51) 的 snapshot(true) 先按权限读基本数据。[WebWorkspaceController 49–118](../backend/src/main/java/com/ca/attendance/access/WebWorkspaceController.java#L49) 在同一只读事务里覆盖模块列表、添加审核队列信息并再次读取业务对象补版本。读路径同时为后续写入提供前置条件。
3. 客户端验证 members 中有当前身份，注入 userId。[LocalWorkspace 64–105](../frontend/src/web/preview/LocalWorkspace.vue#L64) 根据支持范围过滤 modules，默认有 OVERVIEW 时进入概览，否则进入 PROFILE。有效的指定页面可改变首屏。正式 Web 同样使用 preview 目录里的组件。
4. [workspace.ts 136–177](../frontend/src/web/preview/workspace.ts#L136) 建立共享响应式数据。[refresh 236–255](../frontend/src/web/preview/workspace.ts#L236) 重取整份工作区，检查最新请求和本人角色后替换 10 个字段。modules、weekdays、periods、policy 不在该替换列表，userId 由会话持有。刷新失败时提醒核实，不能据此判定刚才的写入已回滚。
5. [LocalWorkspace 106–175](../frontend/src/web/preview/LocalWorkspace.vue#L106) 另取设备和公告。设备在培训、签到台管理、设备管理、维护页按条件加载并每 20 秒轮询。公告在概览、个人首页、公告等对应页面另取，部分视图每 60 秒或恢复可见时刷新。两者都不能计入 workspace 的响应字节。

### A01.2 顶层字段清单

角色简写为员、部、会、管。后三种角色合称“部会管”。“首屏”记录现有判断或计算实际用到的内容，不代表必须下载原始明细。替代接口省略 /api 前缀。

| 字段 | 数据来源与范围 | 首屏需要什么 | 后续读取、写入、统计或导出 | 可替代来源或缺口 |
| --- | --- | --- | --- | --- |
| modules | WebModules.modules 按角色重算，覆盖 snapshot 初值 | 全员，导航与落点 | WebWorkspaceShell、返回后台，刷新不替换 | GET me/modules，切换身份时重建导航 |
| userId | 客户端 identity.id 注入，非服务端快照列 | 全员，核对本人 | who()、个人记录、偏好与刷新防串号 | 保留会话身份，不能以查询参数替代 |
| members | users，员部仅本人，会排除管理员，管全体 | 本人必需，概览在场人员及个人汇总 | PeoplePage、负责人、排班、维修、技能考核、统计和维护 | 本人资料、users/page、专用候选分开，不能用第一页替换完整集合 |
| recordPeople | 部补本人外有记录者，会补有记录的管理员。记录来源含考勤、培训、排班 | 今日汇总的人口范围 | statistics.summary、SchedulePage、shifts.ts、PeoplePage 考核年级 | 拟增统计人员投影，排班候选单独核权，不合并为可管理档案 |
| duties | attendance_records 联 users，员本人，部会管全范围 | 在场、今日次数、待审、有效时长、个人汇总 | DutyPage、技能资格、StatisticsPage、维护引用核对 | attendance/me、attendance/page、reviews/pending 和拟增摘要 |
| queueCount | 部会管，按审核者筛选的待审记录数 | 概览现从 duties 计算，不直接用此值 | DutyPage.ask 判断选择是否覆盖队列 | pending 响应的 recordCount，不能用 itemCount |
| queueRevision | 同上，全队列有序快照指纹 | 无 | 批量全部通过时提交，选择模式使用行版本 | 保留整个可审队列的 revision，不能对分页内容自行计算 |
| sessions | 未归档培训及嵌套 roster，员仅本人参与，部做字段裁剪，会管完整 | 个人时长、今日总时长、会管周培训 | TrainingPage、MePage、统计、维护及培训时长覆盖 | trainings/me、trainings/page、trainings/{id}/participants/page，另需统计投影 |
| shifts | 部会管，有效排班和有用户 ID 的分配 | 概览周历使用规则与培训，排班详情按页进入 | SchedulePage、维护引用核对，修改用槽位版本 | 部用 schedules/week，管理列表及授权候选另取 |
| repairs | 部会管，未删除维修，含接修补充项 | 首页仅需 REPAIRING 数量 | RepairPage 搜索、编辑、打印、导出日期、永久删除，人员引用检查需区分预览分支 | repairs 分页、handler-candidates、协议及导出，拟补全详情与摘要 |
| weekdays | 部会管，启用的 duty_weekday_settings | 工作周日历 | 初始化 kiosks.state，排班规则、值班条件与统计展示 | 授权日历摘要，部长不能直接改用管理设置接口 |
| periods | 部会管，app_settings 中 DUTY_TIME_PERIODS | 周历时段 | 初始化 kiosks.state，排班和录入条件 | 同上，保留时段排序及空数组语义 |
| policy | 部会管，两个当前计时限制设置 | 规则展示所需，历史时长应使用历史快照 | DutyRules、值班编辑和预览规则 | 拟提供只读规则投影，管理修改权限独立 |
| logs | 管，Web 仅最近 50 条设备相关事件 | 默认概览不需要 | DeviceManagement 设备变更，正式日志浏览另查 AuditRecords | 专用设备事件投影，不能以这 50 条代替完整审计 |
| logCount | 管，operation_logs 全表计数 | 无 | MaintenancePage 展示，AuditRecords 还有 total 回写 | 分离全库计数与筛选结果计数，验证筛选后切回维护页 |

### A01.3 嵌套字段、版本和裁剪

以下按同一来源、角色、用途归组。字段名对应 JSON 或装配后的对象，便于逐个检查拆分后的 DTO。列表显示需要、后台写入需要和历史快照需要分别保留。

| 对象 | 字段组 | 消费与不可丢失的语义 |
| --- | --- | --- |
| members | id、studentNo、name、role、status、grade、createdAt | 本人解析、人员选择、汇总维度、名册筛选。不能把被限制的管理员档案补入会长名册 |
| members | phone、qq、major、disassemblyAssessment、osReinstallAssessment | 资料编辑和技能展示。统计人员或普通候选无需联系方式 |
| members | revision、webRevision、mustChangePassword | 初始 revision 是常量，后两项由 MEMBERS 授权分支补充。首次改密的实际入口限制由会话与后端决定 |
| recordPeople | id、studentNo、name、role、grade、status | status 仅对出现在排班分配中的人有值。null 不能解释为已停用，不能代替有权选择的候选名单 |
| duties | id、userId、studentNo、name、userRole、dutyDate、source | 学号和姓名是业务快照，角色来自当前 users。PUBLIC 映射 KIOSK，其他映射 MANUAL，涉及今日考核资格 |
| duties | checkInTime、checkOutTime、checkOutDate、exactIn、exactOut | 分钟显示与精确时间并存，保留未签退、跨日及精确时长 |
| duties | checkInStatus、checkOutStatus、checkInRejectReason、checkOutRejectReason、manualReason | 签到与签退分别处理，成员的人工原因返回空串 |
| duties | dutyDay、withinDutyPeriod、requireDutyDay、requireDutyPeriod、storedState、storedHours、storedMinutes、webRevision | 记录时条件、有效性与重算依据，部会管按每 500 个 ID 补版本 |
| sessions | id、title、trainingDate、startTime、endTime、location、speaker、description、status | 周历、个人详情及培训管理。部长未参加的场次只保留 id、trainingDate、status、roster |
| sessions | durationHours、durationRevision、revision、webRevision | web_training_rules 的统一时长及其版本与场次版本独立，缺失规则时 durationRevision 为 0 |
| roster | id、sessionId、userId、studentNo、name、durationHours、remark、source、signedAt、webRevision | 部长看他人条目仅 userId、durationHours。成员和部长仅能看本人备注。现场时间仅来源 KIOSK 有值。会管补参与行版本 |
| shifts | id、weekday、startTime、endTime、title、location、note、enabled、people、revision、webRevision | people 依分配顺序聚合 ID，启用情况与是否归档分开。KIOSKS 授权分支补充版本 |
| repairs | id、caseNo、agreementType、ownerName、ownerPhone、deviceType、deviceBrand、deviceModel、accessories | 首页只需计数。搜索、详情、协议分别核对可见字段，避免摘要下发联系方式 |
| repairs | faultDescription、serviceDescription、dataBackupConfirmed、riskAcknowledged、privacyAcknowledged、remark | 编辑、打印、确认项，不能用缺字段的列表行覆写原记录 |
| repairs | status、receivedAt、completedAt、handlerUserId、handlerName、revision、webRevision | 控制器用业务查询结果补状态、时间和版本。负责人快照与可选的当前人员分开 |
| repairs | intake、intakeRevision | 按 RepairIntake.PREFIX 读取 app_settings，缺项默认版本字符串 0。编辑要同时保留主版本和接修版本 |
| policy / logs | requireDutyDay、requireDutyPeriod；id、time、actor、account、action、area、detail | 前两项是当前规则，后七项是日志摘要。两个对象不共享权限或刷新周期 |

字段核查入口：[基础查询](../backend/src/main/java/com/ca/attendance/access/WorkspaceQuery.java#L35)、[控制器补充字段](../backend/src/main/java/com/ca/attendance/access/WebWorkspaceController.java#L55)、[前端类型和初始化](../frontend/src/web/preview/workspace.ts#L136)。对于 sessions、shifts、repairs、members 的初始 revision，不能用常量 1 代替后端业务版本。

### A01.4 间接依赖与替换验收

- **首页及个人中心。** [HomePage 46–55](../frontend/src/web/business/HomePage.vue#L46) 按今日筛选记录、计算在场和待审、统计维修中数量并展示周培训。[statistics.ts](../frontend/src/web/business/statistics.ts) 将 members 与 recordPeople 形成统计人口，再按 userId 关联有效值班和正时长培训。今日总时长包含培训。个人详情还读取主讲与说明。只换掉维修列表仍不能移除首页对 repairs 的依赖。
- **批量审核。** [DutyPage 63–71](../frontend/src/web/business/DutyPage.vue#L63) 用选择行数与 queueCount 判断是否保留队列版本，[api/duty.ts](../frontend/src/web/api/duty.ts#L48) 区分 ALL_PENDING 与 SELECTED。[仓储](../backend/src/main/java/com/ca/attendance/attendance/AttendanceRepository.java#L390) 的受限查询最多 500 条，全量指纹不受该上限影响。一条记录的两个待审部位不能算成两条记录。
- **维修。** [RepairPage 49–70](../frontend/src/web/business/RepairPage.vue#L49) 先按状态、日期和送修人、单号、电话、故障、设备描述、负责人搜索再展示。[between](../frontend/src/web/ui/work.ts#L28) 两端留空代表不限日期，[后端分页 84–99](../backend/src/main/java/com/ca/attendance/repair/RepairCaseQueryService.java#L84) 省略日期默认当年元旦至今天，并要求明确状态。直接换接口会漏掉往年单据。对照跨年、单边日期、组合设备名、空结果和状态计数。[导出 217](../frontend/src/web/business/RepairPage.vue#L217) 从匹配行取日期范围，分页后不能从本页推导。编辑要固定打开时的两种版本。
- **培训与排班。** [TrainingPage](../frontend/src/web/business/TrainingPage.vue#L60) 在 roster 上过滤、翻页，统一覆盖提交时使用参与人数。分页后须从服务端提供全场人数，不能用本页长度。SchedulePage 和 shifts.ts 合并人员数据，按周查看和指派候选是两种权限。
- **日志和报表。** [AuditRecords](../frontend/src/web/business/AuditRecords.vue#L75) 单独查询并写回总数。核对筛选后维护页计数语义。[reportGateway](../frontend/src/web/business/reportGateway.ts#L63) 有服务端 API 时优先取服务端选项。exports.ts、people.ts 中模拟导出和本地校验不可直接算作正式请求。标准统计、定制报表、维修导出应分别比对同一筛选范围。
- **写后刷新点。** 当前 Web 业务页显式调用 w.refresh() 的位置为 DutyPage:142、MaintenancePage:127、MePage:76、PeoplePage:216、RepairPage:143/200、SchedulePage:135、TrainingPage:108/229。合计 7 个页面、9 个调用点。切换时逐处核对“已提交但刷新失败”、筛选后末页为空、跨账号迟到响应。不要将局部函数同名 refresh 计入。

## A02 查询成本基线

### A02.1 本轮采样条件

项目根目录 `data/attendance.db` 不存在，检查时未发现本机 8080 监听。没有启动可能初始化空库的服务，没有改用安装目录、线上数据或其他测试库。[历史负载脚本](../backend/src/test/load/mixed.py)会自行生成临时数据，本轮未运行。以下三种证据分开使用。

| 证据 | 结果 | 适用边界 |
| --- | --- | --- |
| 本轮在线实测 | 四条路径有效样本均为 0。规模、实际请求数、响应字节、SQL 次数及行数、时间、锁等待均未测 | 未测不能填 0 毫秒或 0 字节，无法判定 P95、容量或退化 |
| 本轮静态计算 | 下表按正常分支逐项计数 | 只覆盖列出的处理器和工作区读取。不能推断实际网络、磁盘扫描或延迟 |
| 已有 W13 | 见下文，历史环境与四条路径不同 | 用来识别潜在争用，不充当本轮对照组 |

### A02.2 四条路径的增量请求

下表从用户主动操作开始计数。正常 Web 会话、无需首次改密、无并发切号、默认首屏、首次进入相应模块。只计直接相关的业务 HTTP 请求，排除脚本、图片、入口探测、后台定时任务、重试与已在途请求。F 为可见公告的分页请求数，按每页 20 条、返回不足 20 条停止，正常连续分页时为 ⌊可见数 / 20⌋ + 1。公告恰好满页会多取空页。

| 路径 | 成员 | 部长 | 会长 | 管理员 |
| --- | --- | --- | --- | --- |
| 登录至默认首屏 | 1 登录 + 1 工作区 + F，个人首页 | 同左，概览 | 同左，概览 | 同左，概览 |
| 从已加载概览进入维修 | 无入口 | 0 次维修列表读取，使用已有数组 | 同部长 | 同部长 |
| 编辑已有维修单并成功刷新 | 无权限 | 1 PUT + 1 工作区 | 同部长 | 同部长 |
| 从概览进入培训并打开已有场次名单 | 仅个人培训记录，不适用 | 无管理入口 | 条件满足时 1 次设备清单，名单读取 0 次 | 同会长 |

- 正常登录的 1 次来自 [access.ts](../frontend/src/web/api/access.ts#L59)。恢复会话走 session。首次强制改密不取工作区，已有同会话可提前返回，指定落点可能不加载公告。
- 输入负责人关键词会额外查询候选，按实际输入计。新建用 POST，永久删除另有近期复核和备份，均不能混入普通编辑样本。编辑重取的全量工作区成本与首次加载同一公式，PUT 本身的 SQL 需单列。
- [培训名单](../frontend/src/web/business/TrainingPage.vue#L60)来自本地 roster。若已在培训页，仅切换场次没有额外名单请求。远程设备启用且未在刷新时由外壳调用 [devices](../frontend/src/web/api/device.ts#L27)。跨过轮询边界要单独标记。列表请求为零代表成本提前到了工作区。

### A02.3 每次成功读取工作区的 SQL 估算

统计边界为 WebWorkspaceController.workspace() 到返回结果，按 JDBC SELECT 调用次数计算。排除鉴权读取 users、连接初始化、事务控制、其他 API 与底层执行计划。SQL 内的 UNION、关联子查询算同一条语句。假定当前四角色映射、无异常、无重试。

- D 为当前工作区值班记录数，B = ⌈D / 500⌉，无记录时 B = 0。
- U 为管理名册可见人数，会长排除管理员。P = max(1, ⌈U / 100⌉)，空名册仍执行第一次分页。
- S 取 0 或 1。有有效排班槽位时，还会执行一次分配查询，此时 S = 1。
- W 代表一次工作区读取。以下不是整个登录链路的 SQL 数。

| JDBC 读取来源 | 员 | 部 | 会 | 管 |
| --- | ---: | ---: | ---: | ---: |
| 基础人员、值班、培训场次、参与行 | 4 | 4 | 4 | 4 |
| recordPeople 补充 | 0 | 1 | 1 | 0 |
| 排班槽位、分配、维修、值班日、3 项设置 | 0 | 7 | 7 | 7 |
| 全日志数与最近设备事件 | 0 | 0 | 0 | 2 |
| 名册补版本，每页 COUNT 和明细 | 0 | 0 | 2P | 2P |
| 可审全部记录及值班补版本 | 0 | 1+B | 1+B | 1+B |
| 排班补版本 | 0 | 0 | 1+S | 1+S |
| 培训场次和参与行补版本 | 0 | 0 | 2 | 2 |
| 维修补版本与接修设置 | 0 | 2 | 2 | 2 |
| **W 合计** | **4** | **15+B** | **18+B+2P+S** | **19+B+2P+S** |

依据：[名册查询](../backend/src/main/java/com/ca/attendance/user/UserRepository.java#L153)、[分页上限](../backend/src/main/java/com/ca/attendance/common/PaginationPolicy.java#L6)、[值班批次](../backend/src/main/java/com/ca/attendance/access/WebWorkspaceController.java#L69)、[排班关联](../backend/src/main/java/com/ca/attendance/schedule/DutyScheduleService.java#L211)、[培训补版本](../backend/src/main/java/com/ca/attendance/training/TrainingQueryService.java#L246)、[维修查询](../backend/src/main/java/com/ca/attendance/repair/RepairCaseQueryService.java#L66)。身份复核的 [findSummaryById](../backend/src/main/java/com/ca/attendance/user/UserRepository.java#L80) 在控制器之前另有一次查询。

**量级示例，非实测。** 如果 D = 30,000，管理者各自可见名册为 501–600 人且存在有效排班，则 B = 60、P = 6、S = 1。部、会、管每次 W 分别为 75、91、92 次。管理员登录后再成功编辑一单，仅两次工作区即为 184 次，未加登录、公告、鉴权和 PUT。成员的 4 条查询仍可能返回多年个人历史。

**返回行数登记法。** 用每条结果集实际返回的行数累加，区分 JDBC 行数、最终 JSON 对象数、数据库内部扫描行数。只做静态核算时使用以下分解，未取得数据的项保持未知。

| 范围 | 应累加的 JDBC 返回行 | 需要单独观察 |
| --- | --- | --- |
| 所有角色 | 可见 profiles + D + 可见非归档场次 + 该角色参与查询返回行 | 首次参与查询未按场次归档过滤，组装后只挂到可见场次。部长他人字段在 Java 中再裁剪 |
| 部会 | recordPeople 的去重人数 | UNION 的底层读行不能按返回人数估算 |
| 部会管 | 活跃槽位 + 非空人员分配 + 未删维修 R + 值班日配置行 + 3 个设置各自匹配行 | 预取分配可能包含未挂接槽位，布尔转换不减少 SQL 行数 |
| 部会管补充 | 可审记录 Q + D + R + 接修前缀匹配行 | 值班至少读两轮，待审子集再读。维修主记录读两轮，设置匹配后才判断是否对应可见单据 |
| 会管补充 | P 个 COUNT 行 + U + 活跃槽位及其分配 + 活跃培训及其参与行 | 场次查询含规则子查询，不能把 SQL 调用次数视作总计算量 |
| 仅管 | 1 个日志 COUNT 行 + 至多 50 个设备相关事件 | 全库计数与当前筛选页数量分开 |

前端 [summary](../frontend/src/web/business/statistics.ts#L22) 先筛时段，再逐人过滤记录和培训。人数 N、入选值班 D'、培训 T' 下，关联部分随 N × (D' + T') 增长。后续测量将响应完成到页面可交互的时间单列，避免把客户端计算归到数据库。

### A02.4 历史参照及补测登记

[既有 W13 记录](4.0后端开发与验证报告.md#w13-本地混合负载)使用 500 名成员、20 名部长、5 名会长、1 名管理员、30,000 条历史值班、10 个已登录客户端及两台设备。末轮混合负载为 2,478 ms，60 次账号请求与 12 次现场流程。现场登记中位 107 ms、最长 1,448 ms，公平锁最长等待 1,416 ms、连接最长等待 59 ms。测量不含登录等准备工作，没有按当前四条前端路径拆分。不能把最长值当作 P95，也不能当作 SQLite 内部锁持有时间。

**补测步骤，待指定环境可用。**

1. 先核对指定库状态、版本、当前服务配置和已授权角色。仅在兼容的指定 Web 环境采集，不因本任务自动初始化、迁移或生成账号。记录脱敏数量 U、D、Q、R、培训与排班规模及前后端版本。写路径需有明确允许的真实操作范围。
2. 每个适用角色分别记录冷启动和已加载后操作。固定同一筛选、排序、日期、网络及并发条件。建议读路径先做 3 次预热，再记录 20 次有效样本，冷启动单列。写路径只观察获准操作，不为凑样本重复写。保留失败数与原因。
3. 浏览器按请求记录传输字节、解码字节、响应完成和页面可用时间。后端只取已有脱敏观测，SQL 实际次数、行数或单请求等待若无观测能力就标缺失。不得用进程启动以来的最大等待替代本次等待，不导出带凭据的原始请求。
4. 每组记中位数和按升序第 ⌈0.95n⌉ 个观测的 P95，样本不足时说明波动。用相同条件重复基线，按波动和业务容忍度约定阈值后再比较 C06、D05。本次未设任意毫秒阈值。确定性目标为保存维修后不再请求完整 W，默认首页不下载全部维修明细，权限和总量等价。

| 场景 × 角色 | 数据规模与版本 | 冷暖、成功/失败 | 请求与字节 | SQL 次数/行 | 响应与可用 P50/P95 | 锁与连接等待 |
| --- | --- | --- | --- | --- | --- | --- |
| 登录 × 四角色 | 未测 | n=0 | 未测 | 未测 | 未测 | 未测 |
| 维修列表 × 部会管 | 未测 | n=0 | 未测 | 未测 | 未测 | 未测 |
| 维修编辑后刷新 × 部会管 | 未测 | n=0，写入未执行 | 未测 | 未测 | 未测 | 未测 |
| 培训名单 × 会管 | 未测 | n=0 | 未测 | 未测 | 未测 | 未测 |

## A03 权限等价基线

### A03.1 授权顺序

[WebAccess 27–36、74–146](../backend/src/main/java/com/ca/attendance/auth/WebAccess.java#L27) 区分公开入口、首次改密允许项和成员个人入口。受控请求校验来源与会话版本，复查当前用户是否启用、角色和学号是否变化。成员仅允许个人和必要认证路径。[RolePermissionPolicy](../backend/src/main/java/com/ca/attendance/access/RolePermissionPolicy.java#L30) 定义功能范围，[WebModules](../backend/src/main/java/com/ca/attendance/access/WebModules.java) 映射页面，业务服务再判断目标、状态和日期。

下表记录[权限约定](角色权限矩阵.md#web-版权限)与源码映射，场景供后续等价检查。每行先以允许主体核对页面与对应 API，再以受限主体核对入口隐藏、直接请求被拒或受控裁剪。拒绝写入不得留下业务变更，允许产生规定的拒绝审计。省略字段不等同于对整条请求返回 403。

### A03.2 后台 17 个模块

| 模块 / 入口权限 | 允许样例 | 拒绝、限制或需复核的反例 | 关联场景 |
| --- | --- | --- | --- |
| OVERVIEW / STATS_VIEW | 部会管查看概览和允许的汇总 | 员不能进入概览或读取他人排名。部不得借概览取得完整成员档案 | W01 |
| REVIEWS / ATTENDANCE_MANAGE | 部审核普通成员，管会按现行范围审核，签到和签退分开 | 部审本人或其他部长、批量混入非成员、旧队列版本均不能生效 | W01、W10 |
| ANNOUNCEMENTS / MEMBERS_MANAGE | 会管管理公告，会可撤回 | 会不能永久删除。未公开、未生效、撤回或过期公告不能进入匿名摘要 | W01、W09 |
| KIOSKS / DUTY_SETTINGS_MANAGE | 会管控制签到任务、值班日和时段 | 会只读计时限制。管理账号不能代替设备完成登记 | W04–W06、W12 |
| ATTENDANCE / ATTENDANCE_MANAGE | 部会管查看，部改删本周成员或部长记录，会管可补录 | 服务端以周一至周日为本周，部长修改时原日期与新日期均须在本周。跨周移入或移出、改删会长或管理员记录、发起补录均拒绝。补录候选不能放宽创建权限 | W01、W06、W10 |
| STATISTICS / STATS_VIEW | 部会管查询、按 STATS_EXPORT 导出标准统计 | 部不能借标准统计获得自定义导出、维修导出或他人培训备注。员无排行 | W01、W12 |
| SCHEDULES / SCHEDULE_VIEW | 部看整周概览，会管维护排班及查询指派候选 | 部不可调用排班管理列表、改排班或维护规则。核对旧快照的 note、people 字段必要性 | W01、W12 |
| MEMBERS / MEMBERS_MANAGE | 会维护非管理员，管可管理管理员，新增及批量导入遵循同范围 | 会不能读取管理员完整档案、重置密码或删除成员。管也要保留至少一名启用管理员 | W01、W02 |
| SKILLS / SKILL_ASSESSMENT_CONDUCT | 部独立入口只处理今日现场签到且启用的普通成员 | 补录、已驳回、非今日、停用、非成员不能进入候选。会管通过名册维护，不给独立入口 | W01、W06 |
| REPAIRS / REPAIR_MANAGE | 部会管新增、修改、协议预览打印及必要负责人候选，会管可导出 | 部不得导出。永久删除只限管，验证近期身份、主版本、维修编号及安全备份。区分普通删除和永久删除 | W01、W10 |
| TRAINING / TRAINING_MANAGE | 会管建场、管理名单、导入、修改及覆盖时长 | 部无管理入口。未建档人员不能新增，历史外部记录仍保留。名单分页不能改变整场覆盖范围 | W07、W08 |
| SETTINGS / DUTY_SETTINGS_MANAGE | 会管维护学年学期，会可查看主题与计时限制 | 会不得改基本名称、徽标、全局配色或计时限制。个人偏好不能污染公共页面 | W01、W12 |
| DEVICES / DUTY_SETTINGS_MANAGE | 会管授权、暂停、替换、撤销与配置任务 | 会不得修改数量上限、查看完整敏感信息。配对申请不得由未获权者批准 | W04、W05 |
| DATA / DATA_CENTER | 会管按范围导入导出，定制导出另查 CUSTOM_EXPORT | 部只保留标准统计入口。会不能导出完整日志。导入无效时整批不落库 | W01、W07、W12 |
| BACKUP / BACKUPS | 会管创建、查看备份记录 | 会不能获取文件、下载地址、恢复或删除。管执行下载、恢复、删除需近期复核 | W11、W12 |
| LOGS / OPERATION_LOGS | 管分页查看与受控导出 | 会和部不能获取审计明细。本人登录历史不能扩展到全员，导出需复核 | W01、W12 |
| MAINTENANCE / OPERATION_LOGS | 管查看运行状况、维护策略、全局会话和前端更新 | 会无入口，直接请求同样受限。维护设置写入、安装和回退需复核 | W03、W12、W14 |

### A03.3 身份、设备及敏感动作

| 主体或条件 | 允许 | 拒绝与验收点 |
| --- | --- | --- |
| 匿名 | 登录、公开外观与维护提示、公开有效公告、健康、接入信息及设备配对或挑战等指定入口 | 不给工作区、成员搜索、管理和桌面控制。设备执行路径在公开路由集合中，仍须业务凭据 |
| 首次改密 | 会话、改密、退出 | 未改密不能读工作区或进入管理业务。W02 |
| 四角色个人中心 | 本人资料、值班、培训、个人偏好、本人登录历史与会话 | 从服务端会话取本人。成员无法传入他人 ID 换取数据。管理员进入个人页时仍只展示自己，不能把管理员工作区误认为成员响应。W01、W03 |
| 已切换、停用或身份变化 | 新身份重新加载被授权数据 | 旧页返回的成功或失败结果不得污染或清除新会话，旧表单不能自动重交。W02、W03 |
| 授权设备 | 有效凭据、活跃租约和任务版本下执行本模式查询与确认 | 过期、暂停、旧标签、任务已切换的旧确认不能写入。只有设备资格不能管理后台，个人退出不解除设备资格。W04–W06 |
| 同一现场动作重试 | 在仍满足授权时按同一意图核实回执 | 同请求号不同内容不得复用，不能将响应丢失自动转为反向签到或重复培训。W06、W07 |

**近期复核的实际入口。** [WebAccess 135–146](../backend/src/main/java/com/ca/attendance/auth/WebAccess.java#L135) 包括更新安装与回退、指定文件备份操作、恢复相关路径、重置密码、维修永久删除、日志两种导出、删除成员，以及安全和维护设置、设备数量上限的相应非 GET 请求。验证窗口取 [WebSecurityPolicy](../backend/src/main/java/com/ca/attendance/auth/WebSecurityPolicy.java) 当前配置。角色授权、近期复核、对象版本和业务确认各自独立。不能将所有写操作都描述成相同的密码复核流程。

**优先核对的三处边界。**

1. 部长整周视图与快照字段。WebAccess 限制直接进入管理列表，WorkspaceQuery 仍按 SCHEDULE_VIEW 读取有效槽位、备注和人员 ID。D01/D03 对照整周视图逐列确认用途。未确认前不扩大或擅自缩小业务范围。
2. 部长培训统计与名册。WorkspaceQuery 的参与行先读后裁剪，统计人员还依赖 recordPeople。拆分时在 SQL 投影中限定他人字段，另保留本人详情和统计人口。现有裁剪不能直接推断为已发生越权。
3. [维修服务](../backend/src/main/java/com/ca/attendance/repair/RepairCaseService.java#L263) 的永久删除在 Web 可处理当前或已删记录，桌面分支查已删记录。普通删除、回收站和永久删除不能归成一个按钮权限。[部长值班范围](../backend/src/main/java/com/ca/attendance/attendance/AttendanceService.java#L660) 与[待审筛选](../backend/src/main/java/com/ca/attendance/attendance/AttendanceRepository.java#L404)也不同，不能共用“管理者”判断。

参考现有测试入口：[WebRoleMatrixTest](../backend/src/test/java/com/ca/attendance/web/WebRoleMatrixTest.java)、[WebAccessIntegrationTest](../backend/src/test/java/com/ca/attendance/web/WebAccessIntegrationTest.java)、[WebWorkspaceControllerTest](../backend/src/test/java/com/ca/attendance/user/WebWorkspaceControllerTest.java)、[WebConflictTest](../backend/src/test/java/com/ca/attendance/web/WebConflictTest.java)、[KioskIntegrationTest](../backend/src/test/java/com/ca/attendance/web/KioskIntegrationTest.java)。后续按受改范围选场景，先审查测试夹具是否会自动建库。

## A04 版本、客户端与回退兼容基线

### A04.1 版本登记

| 对象 | 仓库能确认的事实 | 回退约束 / 尚缺证据 |
| --- | --- | --- |
| Web 服务及内置页面 | [发布说明](releases/v4.0.0.md) 的 attendance-web.jar 内置 4.0.0，内置 ID 为 builtin。Web UI 需启用对应配置 | 未探测部署机器，不断言其 JAR 与仓库相同。内置页面本身也是 D06 的兼容消费者 |
| 签名前端包 | ca-web-4.0.0.zip 与当版内置资源相同。[FrontendBundle](../backend/src/main/java/com/ca/attendance/update/FrontendBundle.java#L26) 契约 ca-web-4.0-1，4.0.x 补丁为 0 或不带前置零的 1–6 位正整数，压缩 8 MiB、内容 16 MiB 上限 | 安装需配置可信公钥，校验包、清单及内容，并高于当前补丁。4.0.0 上不能重复安装同版。契约字符串相同不能证明每个字段兼容 |
| 当前已装包 | [FrontendReleases](../backend/src/main/java/com/ca/attendance/update/FrontendReleases.java#L54) 从 state.json 读取 current、previous 和修订值，重新校验包 | **现场未知**。不能以发布包文件名推断正在运行的版本。获准后由管理员只读核对 updates 状态和 web-version.json |
| 上一可回退包 | 回退取 previous 并重新读取，要求当前修订匹配。启动时当前无效可尝试上一版，否则回到内置 | **现场未知**。核对 previousVersion、configured、recovered 和实际可读性。历史可列 30 项，不代表可退 30 版。普通回退不能保证有任意指定版本 |
| 已打开的标签页 | [页面资源](../backend/src/main/java/com/ca/attendance/config/WebFrontend.java#L38) 优先当前包，assets 缺项可尝试上一包，再尝试 JAR 资源。[UpdateNotice](../frontend/src/web/ui/UpdateNotice.vue#L10) 比较页面标识和 web-version.json | 提示刷新允许稍后处理，旧 JS 仍调用旧 API。连续更新两次后更早分块不保证可用。旧页面表单不能静默重载或跨身份重交 |
| 旧 API 与预览 | Web 4.0 当前客户端依赖 me/workspace、会话版本、行版本、接修版本、队列指纹及请求标识。local/workspace 属独立阅读分支 | 旧工作区字段、空值、顺序和权限变更要核对内置包、当前包、上一包与在途标签。不能用放开旧入口作为兼容办法 |
| Web 数据 | [DatabaseMigrator](../backend/src/main/java/com/ca/attendance/config/DatabaseMigrator.java#L14) Web 目标 V14，由 V12 进入 [V14 脚本](../backend/src/main/resources/db/sqlite/V14__web.sql)。[BackupSchema](../backend/src/main/java/com/ca/attendance/maintenance/BackupSchema.java#L8) Web 格式 7 | V14 完整备份须有版本标记，拒绝 Windows 格式 5。备份与授权设备、会话、本机更新文件分别治理 |
| Windows 桌面 | 3.6.7、V12、当前生成格式 5。8080 本机、8081 受限远程，继续使用离线资源与各自入口保护 | 不能让旧程序接管 V14，也不能将 Web 完整备份直接当桌面恢复包。桌面回退需匹配程序与数据 |
| 归档试验分支 | V13 与格式 6 属于[归档草稿](数据库与并发设计.md) | 不作为 V12 到 V14 中间步骤，不加载、不占用后续版本，不参与回退 |

### A04.2 变更与回退决策

| 计划变化 | 最小交付范围 | 切换前必须成立 | 回退边界 |
| --- | --- | --- | --- |
| B05 在既有回执契约内保留提交意图、前端局部刷新 | 仅前端有可能满足 | 已有 API 和身份协议完整支持，用户确认页面，签名及回退兼容验证通过 | 有有效上一版时可回退前端。未知提交先核实，不能重放写入 |
| B01–B04 本机恢复协议、审计关联 | 服务程序，涉及持久对象时还需 G01 | 未决文件和提交状态可判定，恢复旧库不会误处理本机文件 | 先核对未完成操作，再决定是否可回旧程序。前端回退无效 |
| C02 补详情、日期范围、摘要或授权投影 | 服务端先提供向后兼容接口，再接前端 | 旧前端仍能读原快照，新前端能使用完整详情 | 切回旧读路径并继续同一写入规则，不能重复保存 |
| D05 调整启动、D06 删除旧字段 | 启动替换可单独更新前端，删除服务端字段需服务升级 | 内置、当前、上一包及旧标签不再依赖拟删字段。若内置仍依赖，先更新 JAR 或保留兼容接口 | 未满足条件就保留旧 API。不能仅依据新页面可用删除兼容层 |
| E01–E02 授权决策、数据范围 | 服务端必需，入口变化另核对前端 | 核对 A03 正反例及身份切换，前后端保护均在 | 只回到已验证的授权规则，不能默认扩大范围 |
| E03–E04 任职、F03 持久审批、其他新增表 | 服务程序、正式迁移、备份和恢复评审，按需更新页面 | 空库、升级、历史映射、备份纳入或排除、切换后增量保留有方案 | 不兼容时成套恢复程序与匹配数据。无法保存新增业务时停止切换 |

B01 另需确认：旧库恢复会重置业务历史，本机状态文件与暂存文件不随它自动回到同一时间点。操作身份不能仅凭可复用的审计行号推断。按[架构方案第 5 节](系统架构改造方案.md#5-文件事务与故障恢复)对账，无法确认时保留文件并停止相关动作。

## 后续交接

| 顺序 | 可复用的基线 | 放行前补齐 |
| --- | --- | --- |
| B01 | A03 敏感动作、A04 兼容表 | 明确提交依据、本机操作与数据库备份的时间线，持久化变化先做 G01 |
| C01 | A01 维修字段、跨年默认值、两个版本和全局刷新点 | 对齐搜索、协议、负责人候选、全量日期及导出范围，不自动改界面 |
| A02 补测 | A02 四条链路、公式、观察表 | 指定兼容库和运行环境可用后采集脱敏实测，另行标明写路径授权及观测空白 |
| C06 / D05 / D06 | 同条件成本对比、17 个入口和旧客户端清单 | 缺基线不宣称提速，旧客户端仍依赖则不删除旧接口 |

本次只完成基线分析和文档登记。未开展 B 阶段开发、数据库演练、页面预览或发布操作。
