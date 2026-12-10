# 泛微 E10 技术原理与 AI 融合梳理

> 本文档整理了关于泛微 OA（E-cology）E9 与 E10 版本在流程引擎、表单关联、多租户管控以及 AI Agent 融合等方面的核心技术问答，供开发与对接参考。

---

## 一、流程引擎与表单的关联机制

### 1.1 经典 E9：通过 requestid 强关联

泛微 OA 处理「流程」与「表单」的核心逻辑是**流程与业务数据分离**，二者不是硬编码在一起，而是通过关联键动态配合。

- **流程实例表（workflow_requestbase）**：每发起一个流程生成一条记录，产生全局唯一的 requestid，记录流程当前节点、处理人、状态。
- **业务数据表（formtable_main_XXX）**：存储用户填写的表单数据，表内同样含 requestid 字段。
- **适配原理**：系统通过 requestid 将两者绑定——流程引擎拿 requestid 去业务表查数据，业务表拿 requestid 去流程表查状态。

> 注：用户口中的「flowtable8」通常并非标准表名，而是表单建模后自动生成的业务数据表（如表单 ID 为 8 时的 formtable_main_8），或公司内部自定义称呼。

#### E9 核心表配合关系

| 表类型 | 典型表名 | 作用 | 配合方式 |
| :--- | :--- | :--- | :--- |
| 流程定义表 | workflow_base | 定义流程模板 | 通过 workflowid 关联 |
| 表单定义表 | workflow_bill / workflow_formbase | 定义表单模板字段 | 通过 formid / billid 关联 |
| 流程实例表 | workflow_requestbase | 记录每次具体申请 | 产生 requestid 核心关联键 |
| 业务主表 | formtable_main_XXX | 存储主表数据 | 含 requestid，与流程实例一对一 |
| 业务明细表 | formtable_main_XXX_dt1 | 存储明细行 | 含 mainid，与主表一对多 |

#### E9 落地流程
1. **配置阶段**：管理员画好流程图并绑定表单模板（如表单 ID 8 生成 formtable_main_8）。
2. **发起阶段**：用户提交，数据存 formtable_main_8，同时在 workflow_requestbase 生成记录拿到 requestid，两者绑定。
3. **流转阶段**：流转到下一节点，系统按 requestid 从业务表捞数据渲染给审批人。

### 1.2 最新 E10：以 form_data_id 为核心的重构

E10 在关联方式上做了**底层架构级别的重大重构**：彻底废弃 E9 时代的 requestid / mainid 直接关联机制，全面转向以 **form_data_id（表单数据 ID）** 为核心的关联体系。

- **业务表不再包含 requestid**：formtable_main_XXX 中以主键 form_data_id 取代 requestid。
- **引入中间表 wfc_form_data**：该表同时包含 requestid（流程 ID）和 dataid（对应业务表的 form_data_id），充当流程引擎与表单数据之间的桥梁。

#### E9 vs E10 关联对比

| 关联场景 | E9 老逻辑（已废弃） | E10 新逻辑（最新标准） |
| :--- | :--- | :--- |
| 主表与明细表关联 | 通过 mainid 关联 | 通过 form_data_id 关联 |
| 流程与业务数据关联 | 业务表直接存 requestid | 通过 wfc_form_data 中间表桥接 |
| 自定义字段存储 | 统一存 cus_fielddata 表 | 拆分为独立表（如 hrmemployeedefined），通过 form_data_id 关联 |

#### E10 标准查询写法

```sql
SELECT *
FROM wfc_form_data a
JOIN formtable_main_8 b ON a.dataid = b.form_data_id
WHERE a.requestid = 110
  AND a.tenant_key = 'xxx'   -- E10 必须带租户标识
  AND a.delete_type = 0;     -- E10 必须带逻辑删除标识
```

> 关键提醒：E10 是微服务架构并支持分库分表，所有 SQL 查询**必须**带上 tenant_key（租户隔离）与 delete_type=0（过滤已删除）两个基础条件，否则会查出脏数据。务必忘记「用 requestid 直接查业务表」的老做法，全部围绕 form_data_id 与 wfc_form_data 重写。

### 1.3 前端配置层的关联：动作流（Action Flow / ESB）

除底层数据库关联外，E10 在前端配置层更多依赖**动作流**实现动态关联：
- **触发机制**：通过「流程触发」「按钮点击」「字段变更」唤醒动作流，不再硬编码。
- **数据联动**：通过动作流中的「更新表单数据」组件实现跨表、跨流程数据写入（如付款流程审批通过时自动更新合同台账的付款状态），无需关心底层表结构。

---

## 二、E10 流程引擎：自研内核 + 微服务架构

E10 的流程引擎**依然是完全自主研发的**。虽然底层从 E9 传统架构升级为微服务架构，但核心 Workflow Engine 并未采用 Flowable、Activiti 等开源引擎，而是基于多年技术积累全新升级。

- **标准遵循**：遵循 WfMC 标准，支持 BPMN 2.0 规范，设计理念兼容主流标准，但代码实现独立。
- **架构升级**：基于微服务构建，可独立部署、独立扩展，支持分库分表、读写分离等分布式场景，适应大型集团高并发、大数据量需求。

**坚持自研的原因（面向「中国式审批」）：**
1. **深度耦合业务**：与表单引擎、建模引擎紧密结合，在字段级权限、流程与业务数据联动上更灵活。
2. **复杂流转规则**：内置权责表（按金额/类型自动匹配审批人）、公用流转片段、智能预填等中国企业特性。
3. **AI 能力融合**：深度集成 AI（智能小 e），支持自然语言发起流程、智能审批。

**对开发/运维的影响：** 表结构差异较大、支持分库分表，且 E10 更强调通过 API（SDK）集成而非直接操作数据库。

---

## 三、E10 架构重构的目的

E10 之所以做出废弃 requestid、改用 form_data_id + 中间表的大改动，核心目的是**支撑微服务架构**，解决 E9 在大型企业高并发、多租户场景下的性能瓶颈，本质是从单体架构向云原生架构转型。

1. **服务解耦**：系统拆分为 200+ 独立微服务。form_data_id 让表单数据成为独立实体，流程引擎只是「引用」而非「拥有」它，避免表单服务对流程服务的强依赖。
2. **支持多租户与分库分表**：全局唯一标识符配合 tenant_key，便于按租户/时间路由到不同库实例；解耦后可将读请求路由到只读库，不影响主库审批性能。
3. **统一数据结构支撑低代码（E-Builder）**：拆散 cus_fielddata 大表，让表单能独立于流程存在（既能服务复杂审批，也能服务简单 CRUD 应用），一套引擎多种用法。
4. **为 AI 与集成铺路**：标准化的 form_data_id 让 AI 连接器精准定位数据；外部系统（如 ERP）通过 form_data_id 即可与泛微交互，无需理解内部流程节点逻辑。

> 一句话：E10 这次「大手术」本质是去单体化，牺牲部分开发便利性换取高并发、大数据量、多租户环境下的性能与扩展性，为低代码与 AI 打下地基。

---

## 四、E10 的多租户管控

基于**「应用共享、数据隔离」**理念，构建从底层数据库到上层应用的全链路隔离体系。

### 4.1 三层隔离体系
- **物理隔离（分库）**：面向数据量大、安全要求高的大客户（集团总部、金融机构），每租户独立数据库实例。
- **逻辑隔离（分表/字段）**：面向中小租户（SaaS），共享库 + 租户 ID。核心表可表级隔离，通用表用 tenant_id 行级隔离，SQL 解析器自动注入租户过滤条件。
- **缓存与中间件隔离**：Redis、MQ 通过线程级缓存与租户前缀机制隔离会话与消息。

### 4.2 运行时管控流程（漏斗式）
1. **租户识别**：通过 Header / 域名 / Token 解析出租户 ID。
2. **上下文注入**：注入 ThreadLocal，在微服务 RPC 调用链（Feign/Dubbo）中自动透传。
3. **数据路由**：DAO 层按租户 ID 决定连独立库或追加 WHERE tenant_id = ?；文件附件也打租户标签存入独立目录/桶。
4. **权限校验**：业务层再次校验用户归属与资源权限（菜单、按钮、数据范围）。

### 4.3 集团与 SaaS 的业务管理
- **租户层级化**：支持「主租户-子租户」树状结构，集团管控子公司账号、应用分发与数据汇总，子公司间数据默认隔离。
- **资源共享**：应用配置与流程模板可由主租户统一维护下发，子租户可在允许范围内个性化。
- **跨租户协作**：通过「数据交换中心」以平台租户中转，实现跨租户安全数据传递，而非直接开放数据库权限。

| 管控维度 | 实现机制 | 适用场景 |
| :--- | :--- | :--- |
| 数据存储 | 物理分库 / 逻辑分表 / tenant_id | 兼顾大客户安全与小客户成本 |
| 应用逻辑 | 线程上下文透传 + 微服务拦截器 | 保证调用链不丢失租户信息 |
| 文件存储 | 独立目录/桶 + 租户标签 | 非结构化数据隔离 |
| 运维管理 | 租户管理平台 | 统一运维、分权管理 |
| 跨租户交互 | 数据交换中心（中转模式） | 集团公文交换、供应链协同 |

---

## 五、E10 与表单（flowtable）的 AI 融合

在 E10 中，承载业务数据的表单不仅是流程载体，更是 AI 落地的核心抓手。AI 通过「AI 连接器」深度嵌入表单全生命周期，而非仅做界面聊天框。

### 5.1 表单配置端：AI 辅助搭建
- **AI 表单助手**：自然语言描述需求即可自动生成表单与字段方案，推荐函数与公式示例。
- **AI 原生字段**：直接嵌入「AI 文本摘要」「AI 风险识别」等字段，根据其他字段内容自动生成结果并沉淀。

### 5.2 员工填写端：智能填单
- **文档解析自动填单**：上传合同/发票，AI 自动识别业务类型、提取关键信息并填入字段，可一键定位原文核对。
- **自然语言填单**：口语化指令（如「帮我填一下明天去北京的出差申请」）自动识别意图并填充字段。

### 5.3 领导审批端：智能校验
- **智能预审与校验**：按规则或自然语言逻辑做合规审查（费用超标、合同风险），输出预审报告。
- **流程摘要提取**：自动提炼「谁、什么事、多少钱、到哪节点」，辅助快速决策。

### 5.4 底层数据打通
- **文本转台账**：流程跑完后将文本信息自动转化为结构化台账。
- **多模态采集**：从邮件、IM、图片中采集信息清洗后归集到表单。

### 5.5 融合配置步骤（以智能提取/生成为例）

**底层逻辑：**
- **AI 连接器（统一底座）**：统一接入各类大模型，提供向量知识库与智能体构建能力。
- **动作流（Action Flow）编排**：表单触发事件时唤醒动作流，通过 AI 对话组件把字段数据作为变量发给大模型，结果重新赋值回指定字段。
- **权限与数据隔离**：AI 只能看到当前用户有权限的字段。

**配置步骤：**
1. **准备表单字段**：设置输入字段（多行文本/附件）与输出字段（AI 摘要/风险等级）。
2. **配置 AI 智能体（可选）**：在智能平台创建专属智能体，在 Prompt 中设定角色与规则。
3. **配置动作流（核心）**：设置触发器 → 拖入 AI 对话组件 → 映射输入变量 → 编写 Prompt → 将输出结果赋值到目标字段。
4. **前端调试与发布**：保存发布后，发起流程触发事件即可自动调用大模型并回填。

**进阶轻量方案：** 直接拖拽「AI 原生字段/控件」（内置内容生成、风险识别、智能评分模板），或开启系统内置「智能小 e」实现自然语言填单，无需写复杂动作流。

---

## 六、E10 与 AI Agent 的关联技术原理

E10 与 AI Agent 的关联本质是**将 AI 从「外挂插件」转变为「原生底座」**。

### 6.1 核心底座：AI 连接器
作为中间件解决大模型「不懂业务、不能干活」的问题：
- 向下兼容多种大模型（DeepSeek、文心一言等），实现模型层解耦。
- 向上支撑智能体，提供向量知识库（RAG）与动作流组件。

### 6.2 三层模型协同架构（Xiaoe.AI）

| 层级 | 组成 | 核心作用 |
| :--- | :--- | :--- |
| 智能体层 | 业务智能体（合同助理、人事助理等） | 业务执行：针对具体场景封装逻辑 |
| 小模型层 | OCR、实体抽取、意图识别 | 专业补位：精确任务（识别金额、提取条款） |
| 大模型层 | 通用 LLM | 通用推理：理解语言、生成文本、规划任务 |

### 6.3 关键技术组件
- **Agentic 架构**：具备自主规划能力，将复杂指令（如「分析上周销售数据并生成报告发给老板」）自动拆解为检索 → 分析 → 生成 → 发送等子任务。
- **MCP 工具集**：将流程引擎、消息推送、RPA 等封装为标准化工具接口，Agent 按需自主调用。有接口直接调 API，无接口老系统通过 RPA 模拟操作。

### 6.4 运行机制：感知-决策-执行闭环
1. **意图识别与拆解**：小模型高精度意图识别 + 大模型语义理解，将自然语言解析为结构化指令。
2. **自主循环检索**：首轮资料不足时自动拆分子任务补充，直到信息足够。
3. **动作流执行**：通过 MCP 工具集调用业务接口（如解析发票提取金额并填充表单）。
4. **权限与数据隔离**：AI 操作严格受限于当前登录用户权限；可访问向量知识库做 RAG，但权限外的信息无法泄露。

---

## 七、开发语言：Java + Python 双引擎

E10 的 AI Agent 采用典型的混合架构：

- **核心底座（Java）**：平台核心架构、流程引擎、表单引擎及底层 AI 连接器基于 Java，负责稳定性、高并发事务、与业务数据（流程/权限/组织）的安全打通。
- **AI Agent 算法层（Python）**：智能体开发、大模型算法、数据处理主要用 Python（生态丰富，如 PyTorch、LangChain），负责调用大模型、执行 RAG 向量检索、意图识别与任务规划。
- **协作方式**：Java 侧提供 API、管理权限与流程状态；Python 侧调用模型与检索；通常通过 RESTful API 或 gRPC 通信。

> 结论：做 E10 二次开发/系统集成以 Java 为基础；开发或定制 AI Agent 功能则 Python 是核心技能。

---

## 八、E10 核心数据表清单

> 说明：E10 沿用了 E-cology 的模块命名习惯（如 hrm 人事、crm 客户、workflow 流程），但**关联主键从 requestid/mainid 切换为 form_data_id，并新增了 wfc_ 前缀的流程-数据桥接表**。下表按功能模块归类，重点标注「E10 当前使用 / 已废弃」，方便对接与报表开发查表。所有查询默认需带 `tenant_key` 与 `delete_type = 0`。

### 8.1 流程引擎核心表（workflow / wfc）

| 表名 | 作用 | E10 状态 |
| :--- | :--- | :--- |
| workflow_base | 流程模板定义（流程名称、类型、状态） | 沿用 |
| workflow_nodebase | 流程节点基础定义 | 沿用 |
| workflow_flownode | 流程与节点的关联（某流程含哪些节点） | 沿用 |
| workflow_nodelink | 节点之间的连线与流转规则 | 沿用 |
| workflow_bill | 流程关联的单据/表单定义 | 沿用 |
| workflow_billfield | 单据字段定义（主字段/明细字段） | 沿用 |
| workflow_requestbase | 流程实例（每次申请一条，产生 requestid） | 沿用，仍是流程实例主表 |
| workflow_currentoperator | 当前处理人/待办表（谁在哪个节点待处理） | 沿用 |
| workflow_requestlog | 流程签字/审批日志 | 沿用 |
| workflow_nownode | 当前节点记录 | 沿用 |
| **wfc_form_data** | **流程与表单数据的桥接中间表**（含 requestid + dataid=form_data_id） | **E10 新增，关联核心** |
| workflow_form / workflow_formbase | 通用表单主/明细数据表 | **已废弃**，改用 formtable_main_XXX |

### 8.2 表单建模数据表（formtable_main）

| 表名 | 作用 | E10 状态 |
| :--- | :--- | :--- |
| formtable_main_XXX | 建模表单主表数据（XXX 为表单 ID，如 formtable_main_8） | 主键改为 **form_data_id**（不再含 requestid） |
| formtable_main_XXX_dt1 / _dtN | 建模表单明细表数据 | 通过 **form_data_id** 与主表一对多关联（不再用 mainid） |
| cus_fielddata | 自定义字段统一存储大表 | **已废弃**，E10 拆分为各模块独立自定义字段表 |

> 主明细关联示例：
> `SELECT * FROM formtable_main_520 t1 LEFT JOIN formtable_main_520_dt1 t2 ON t1.form_data_id = t2.form_data_id WHERE tenant_key='xxx' AND delete_type=0;`

### 8.3 组织人事核心表（hrm / employee）

| 表名 | 作用 | E10 状态 |
| :--- | :--- | :--- |
| employee | 员工基本信息（含部门 DEPARTMENT 等） | 沿用；性别、人员状态由数字改**字符串**存储 |
| department | 部门信息 | 沿用 |
| subcompany | 分部信息（含上级 subcompanyid 层级） | 沿用 |
| hrmresource | 人力资源基本信息（E-cology 传统人事主表） | 沿用 |
| hrmemployeedefined | **人员自定义字段表** | E10 从 cus_fielddata 拆出，按 formdataid 关联 |
| hrmdepartmentdefined | **部门自定义字段表** | 同上 |
| hrmsubcompanydefined | **分部自定义字段表** | 同上 |
| hrmuserdefine | 人员信息定制表 | 沿用 |

### 8.4 自定义字段拆分表（E10 重点变化）

E10 把 E9「所有模块自定义字段挤在 cus_fielddata 一张表」的做法拆散，按实体独立成表，通过 `formdataid` 与主表关联：

| 业务模块 | E10 自定义字段表 |
| :--- | :--- |
| 人员 | hrmemployeedefined |
| 部门 | hrmdepartmentdefined |
| 分部 | hrmsubcompanydefined |
| CRM / 会议等 | 表名会携带租户 key（多租户隔离命名） |

> 扩展提醒：做人员数据插入开发时，除写入自定义字段表，还需同步写入 formdata 表单主表，否则数据不完整。

### 8.5 其他业务模块常用表（速查）

| 模块 | 典型表名 | 作用 |
| :--- | :--- | :--- |
| 客户 CRM | crm_customerinfo / crm_customercontacter / crm_contactlog | 客户信息、联系人、联系日志 |
| 文档 | docdetail / doctype / docseccategorytemplate | 文档信息、种类、目录模板 |
| 项目 | prj_projectinfo / prj_taskinfo / prjdefinefield | 项目主信息、任务、自定义字段 |
| 资产 | cptdefinefield / cptsearchmould | 资产自定义字段、查询模板 |
| 会议 | meetingset | 会议应用设置 |
| 集成/同步 | ldapset / hrmresourcetemp / hrsyncset | LDAP、人员同步配置 |

### 8.6 查表口诀（E9 到 E10 迁移）

1. **看关联键**：凡靠 requestid 直连业务表、靠 mainid 连主明细的写法，全部改成 **form_data_id**，流程查数据走 **wfc_form_data** 桥接。
2. **看自定义字段**：从 `cus_fielddata` 改查各模块 `xxxdefined` 独立表。
3. **看必带条件**：每条 SQL 补 `tenant_key = 'xxx'` 与 `delete_type = 0`。
4. **看废弃表**：workflow_form / workflow_formbase 在 E10 已停用，老表单查询需人工重写。

---

## 九、核心表 ER 关系图与流程引擎字段级明细

> 说明：以下 ER 关系图与字段明细基于 E-cology / E10 的通用表结构与命名习惯整理，标注「E10 关键字段」。各租户实际部署可能因版本与二次开发略有差异，落地前请以实际库表为准。所有查询须带 `tenant_key` 与 `delete_type = 0`。

### 9.1 核心表 ER 关系图（Mermaid）

```mermaid
erDiagram
    workflow_base ||--o{ workflow_requestbase : "workflowid 定义->实例"
    workflow_base ||--o{ workflow_flownode : "workflowid 含节点"
    workflow_nodebase ||--o{ workflow_flownode : "nodeid 被引用"
    workflow_nodebase ||--o{ workflow_nodelink : "节点连线"
    workflow_bill ||--o{ workflow_billfield : "billid 含字段"
    workflow_requestbase ||--o{ workflow_currentoperator : "requestid 当前处理"
    workflow_requestbase ||--o{ workflow_requestlog : "requestid 审批日志"
    workflow_requestbase ||--o{ wfc_form_data : "requestid 桥接业务数据"
    wfc_form_data ||--|| formtable_main_XXX : "dataid = form_data_id"
    formtable_main_XXX ||--o{ formtable_main_XXX_dtN : "form_data_id 主->明细"
    workflow_bill ||--|| formtable_main_XXX : "formid 对应建模表ID"
    hrmresource ||--o| hrmemployeedefined : "formdataid 人员自定义字段"
    workflow_currentoperator }o--|| hrmresource : "userid 处理人"
```

**读图要点：**
- `wfc_form_data` 是 E10 新增的「枢纽表」：左连流程实例（requestid），右连业务数据（dataid → form_data_id），是替代 E9 requestid 直连的关键。
- 业务主表 `formtable_main_XXX` 只与自己的明细表 `_dtN` 通过 form_data_id 一对多相连，不再持有 requestid。
- 处理人、审批日志最终都要落到 `hrmresource`（人员主表）才能显示姓名。

### 9.2 流程引擎核心表字段级明细

#### workflow_requestbase（流程实例主表）

| 字段 | 含义 | 备注 |
| :--- | :--- | :--- |
| requestid | 流程实例 ID（全局唯一） | 流程侧主键，发起即生成 |
| workflowid | 所属流程模板 ID | 关联 workflow_base |
| requestname | 流程标题 | 列表展示用 |
| nodename | 当前节点名称 | 冗余字段，便于查询 |
| nodeid | 当前节点 ID | 关联 workflow_nodebase |
| createdate / createtime | 创建日期 / 时间 | |
| createman | 创建人（对应 hrmresource） | |
| currentnode / currentnodetype | 当前节点、节点类型 | |
| isfinished / status | 是否结束、流程状态 | 判断归档依据 |
| lastoperator | 最后处理人 | |

#### wfc_form_data（流程-数据桥接中间表，E10 关联核心）

| 字段 | 含义 | 备注 |
| :--- | :--- | :--- |
| requestid | 流程实例 ID | 关联 workflow_requestbase |
| dataid | 业务数据 ID | 等于业务表 form_data_id |
| formid | 建模表单 ID | 定位 formtable_main_XXX |
| tenant_key | 租户标识 | E10 必带 |
| delete_type | 逻辑删除标记 | 查询固定 =0 |

#### formtable_main_XXX（建模业务主表）

| 字段 | 含义 | 备注 |
| :--- | :--- | :--- |
| form_data_id | 业务数据主键 | E10 取代 requestid 成为关联键 |
| 业务自定义字段 | 表单填写的各字段 | 字段名按建模配置生成 |
| form_biz_id / 状态类字段 | 部分模板的业务状态字段 | 视配置而定 |
| tenant_key / delete_type | 租户、逻辑删除 | 必带条件 |

#### workflow_currentoperator（当前处理 / 待办）

| 字段 | 含义 | 备注 |
| :--- | :--- | :--- |
| requestid | 流程实例 ID | |
| nodeid / nodelabel | 节点 ID / 名称 | |
| userid | 处理人 ID | 关联 hrmresource.id |
| isremark | 处理状态 | 如待办、已处理、转交等 |
| receivedate / operatelog | 接收时间、处理意见 | |

### 9.3 一条流程数据的端到端串讲

以「给定 requestid，取出流程基本信息 + 业务主表数据 + 当前待办人姓名」为例，E10 的标准 JOIN 链路为：

```sql
SELECT r.requestid, r.requestname, r.nodename,
       m.form_data_id, d.dataid, e.lastname AS 处理人
FROM   workflow_requestbase r
JOIN   wfc_form_data      d ON d.requestid = r.requestid
                           AND d.tenant_key = 'xxx' AND d.delete_type = 0
JOIN   formtable_main_8   m ON m.form_data_id = d.dataid
                           AND m.tenant_key = 'xxx' AND m.delete_type = 0
LEFT   JOIN workflow_currentoperator c ON c.requestid = r.requestid
LEFT   JOIN hrmresource e ON e.id = c.userid
WHERE  r.requestid = 110;
```

**链路记忆口诀：** 流程实例（workflow_requestbase）→ 桥接表（wfc_form_data）→ 业务表（formtable_main_XXX）→ 人员（hrmresource）。requestid 负责流程世界，form_data_id 负责数据世界，两者只在 wfc_form_data 里相遇。

---

## 附：核心要点速记

- **关联键**：E9 用 requestid 直连业务表；E10 用 form_data_id + 中间表 wfc_form_data 桥接，查询必带 tenant_key 与 delete_type=0。
- **引擎**：E10 流程引擎自研、微服务化，遵循 BPMN 2.0，API 优先。
- **多租户**：物理分库 + 逻辑分表 + 上下文透传 + 数据交换中心中转。
- **AI 融合**：通过 AI 连接器 + 动作流，覆盖表单搭建、填单、校验、审批全生命周期。
- **Agent 原理**：大模型+小模型+智能体三层协同，MCP 工具集执行，Agentic 自主规划。
- **语言**：底座 Java，AI Agent 算法层 Python。
- **核心表**：流程实例 workflow_requestbase + 桥接表 wfc_form_data；业务表 formtable_main_XXX（主键 form_data_id）；自定义字段拆分表 hrmemployeedefined / hrmdepartmentdefined / hrmsubcompanydefined（替代 E9 的 cus_fielddata）；workflow_form 系已废弃。
- **关联链路**：requestid（流程世界）与 form_data_id（数据世界）只在 wfc_form_data 桥接；端到端串法为 workflow_requestbase → wfc_form_data → formtable_main_XXX → hrmresource。
