# T0-1 全库表分类与空白上下文风险清单

> 日期：2026-12-10
> 依据：`SpringBlade三层多租户体系-改造方案.md` T0-1
> 数据源：dev 库 `blade`（root/123456@127.0.0.1:3306），`information_schema.TABLES/COLUMNS` 实查 + 源码 grep
> 状态：**基线审计完成**，供 P0/P1 任务逐条处置

---

## 1. 汇总

| 指标 | 数量 | 说明 |
|---|---:|---|
| 总表/视图 | 337 | BASE TABLE 336 + VIEW 1 |
| 有 `tenant_id` | 293 | 含全局共享表（字段仅占位，不代表隔离） |
| 有 `TENANT_ID_`（Flowable） | 22 | 引擎表，不补小写 `tenant_id` |
| 有 `AUTO_INCREMENT` | 203 | 本地自增表，遵循 A2 策略保留 |
| 物理表无 `tenant_id`/`TENANT_ID_` | 21 | 全部为 `act_*`/`flw_*` 引擎表，合理 |
| VIEW | 1 | `v_backup_tables_info`，不可 ALTER |

逐表明细见本文附录（`_tmp_table_inventory.tsv` 原始导出）。

## 2. 空白上下文风险（最高优先级）

`blade-tool/blade-starter-tenant/src/main/java/org/springblade/core/tenant/BladeTenantHandler.java:84-88`：

```java
String tenantId = TenantUtil.getTenantId();
if (StringUtil.isBlank(tenantId)) {
    log.info("[BladeTenant#{}] → IGNORED: tenantId is blank/null!", ...);
    return true;   // 跳过租户过滤 → 可读全表
}
```

**危险点**：租户上下文缺失时不加任何过滤，等同于绕过隔离，比错误地落到默认租户 `000000` 更严重。
`TenantUtil` 使用 `NamedThreadLocal`（`blade-tool/.../TenantUtil.java:36-53`），异步/MQ/定时任务不会自动继承。

**处置**：T1-1 引入 `TenantContext.requireTenantId()` fail-closed；网关/AuthFilter 拒绝空白 `Tenant-Id`；合法无上下文场景（启动、health、job）显式声明 SYSTEM。

## 3. 后端隐式 `000000` 清单（15 处）

需逐条标注「可保留 SYSTEM / 必须显式传参」，由 T1-1/T1-2 处置。

| # | 位置 | 用途 | 建议 |
|---|---|---|---|
| 1 | `blade-common/cache/CacheNames.java:50-52` | `tenantKey()` 租户前缀 | 保留（工具方法，由调用方传 tenantId） |
| 2 | `blade-service/blade-doc/.../DocConstant.java:17` | 文档默认租户 | 评估是否改 SYSTEM 语义 |
| 3 | `blade-formmode/.../AuthSchemeServiceImpl.java:36` | 权限方案租户 | **必须显式传参** |
| 4 | `blade-formmode/.../FormDataServiceImpl.java:608` | 业务数据权限 | **必须显式传参** |
| 5 | `blade-formmode/.../FormDataServiceImpl.java:645` | 业务数据权限 | **必须显式传参** |
| 6 | `blade-formmode/.../FormRightServiceImpl.java:126` | 表单权限 | **必须显式传参** |
| 7 | `blade-formmode/.../ModeDataShareRuleServiceImpl.java:65` | 数据共享规则 | **必须显式传参** |
| 8 | `blade-system/.../PersonStatusFlowServiceImpl.java:87,208` | 人员状态流 | **必须显式传参** |
| 9 | `blade-system/.../UserCompleteStatusServiceImpl.java:47,93` | 用户完善状态 | **必须显式传参** |
| 10 | `blade-system/.../UserExtDataServiceImpl.java:58` | 用户扩展数据 | **必须显式传参** |
| 11 | `blade-workflow/.../WfCustomActionServiceImpl.java:409,431` | 自定义动作租户 | 评估：平台动作可保留 SYSTEM |
| 12 | `blade-auth/.../SocialTokenGranter.java:58` | 社交登录租户回退 | 保留（登录入口需默认租户） |
| 13 | `blade-auth/.../TokenUtil.java:44` | JWT 默认租户常量 | 保留但纳入 T1-1 语义统一 |
| 14 | `blade-workflow/.../WfDeadLetterJobScanner.java:115` | 死信扫描硬编码 `000000` | **必须改：从 job 取 tenantId** |
| 15 | `blade-gateway/.../AuthFilter.java:61-93` | JWT 校验未提取 tenant | **T1-1/T1-2 注入租户上下文** |

## 4. 前端隐式 `000000` 清单（91 处，40 文件）

关键文件分组：
- **请求层**：`requestErrorConfig.ts:406-414` —— 无 tenantId 时静默填 `000000`，应改 fail-closed 或显式 SYSTEM。
- **登录**：`pages/Login/Login.tsx:173,309,448,469` —— 登录表单默认值，可保留默认租户入口。
- **上传**：`components/ImageUploader/index.tsx:61,404,541`、`ImageUploaderWithZip`、`RichTextEditor` —— 手工拼 `Tenant-Id` 头，应统一走拦截器。
- **商城**：`pages/Mall/Product/ProductForm.tsx`(16+)、`Brand.tsx`、`Category.tsx`、`Order.tsx` —— 硬编码租户写业务数据，T2/P3 改造时逐项确认。
- **系统管理**：`pages/System/Tenant/Tenant.tsx`、`Role.tsx`、`Menu.tsx`、`User*.tsx` —— 平台管理场景，部分可保留 SYSTEM，须逐项标注。
- **服务层**：`services/file/index.ts`、`services/portal/index.ts:1211,1217`、`services/system/param.ts:24` —— 手工头，统一化。

**精度风险**：`pages/System/TenantPackage/TenantPackage.tsx:160` 使用 `checkedMenuKeys.map(k => Number(k))`，与 `Tenant.tsx:658-660` 的字符串口径矛盾，T2-2 必须修。

## 5. 全局共享表（不参与租户隔离）

依据文档 §22，配置模板 `doc/nacos/blade.yaml:305-314` 已列 `exclude-tables` 8 张：

```
blade_menu / blade_role_menu / blade_role_scope / blade_top_menu_setting
blade_tenant_package / blade_package_menu / blade_dict / blade_dict_option
```

**运行时状态未验证**（T0-3）：需在 Nacos 控制台确认配置已发布，否则 `TopMenuSetting`/`TenantPackage`（实体继承 `TenantEntity`）会被租户插件过滤，全局配置只对单租户可见。

## 6. 引擎表与动态业务表

- **22 张 `TENANT_ID_` 表**：`act_hi_actinst/comment/procinst/taskinst/tsk_log`、`act_id_user`、`act_re_deployment/model/procdef`、`act_ru_actinst/deadletter_job/event_subscr/execution/external_job/history_job/job/suspended_job/task/timer_job`、`flw_*` 等。
- **21 张无租户列的引擎表**：`act_evt_log/ge_bytearray/ge_property/hi_attachment/detail/entitylink/identitylink/varinst/id_bytearray/group/info/membership/priv/priv_mapping/property/token/procdef_info/ru_entitylink/identitylink/variable`、`flw_event_resource`。
- **动态业务表**：`formtable_main_*` / `modetable_main_*` / `flowtable_main_*` 由 `workflow_bill.table_name` 解析（`blade-formmode/.../FormDataServiceImpl.java:1104-1142`），原生 JDBC 绕过 MP 租户插件 → T4-2 需按数据源路由。

## 7. 无上下文/无过滤查询点（P1 处置）

| 位置 | 问题 | 处置 |
|---|---|---|
| `WfTaskActReader.appendActTenant:110-128` | 无租户时 warn 并**跳过过滤** | T1-4 改 fail-closed |
| `WfTaskActReader:775-782,1155-1262` | ~20 处按 ID 查询无 tenant 条件 | T1-4 补齐 |
| 各 `@Scheduled` job（`WfTimerJobScanner:80-88`、`WfTimeoutJob:143-153`、`WfDriftReconciler`、`WfDeadLetterJobScanner`） | 全局 `ACT_*` 扫描无租户来源 | T1-2 显式 tenantId |
| `RedisMessageRealtimePublisher:60` | `message:unread:{userId}` 无租户 | T3-1 补前缀 |
| `FeignHeaderRelayConfig.java:36-38` | Feign relay 不含 `Tenant-Id` | T1-2 补传 |

## 8. 验收状态

- [x] 337 表已全量导出并分类（附录）
- [x] 15 处后端隐式 `000000` 已列明并逐条给出建议
- [x] 91 处前端隐式 `000000` 已按文件分组
- [x] 空白上下文跳过滤根因已定位（`BladeTenantHandler:84-88`）
- [ ] 逐条处置由 T1-1/T1-2/T1-4/T3-1 承接（本任务只审计不改码）

## 附录：逐表清单

格式：`表名 | 类型 | has_tenant | has_ACT_tenant | has_autoinc`

```
```
| 表名 | 类型 | has_tenant | has_ACT_tenant | has_autoinc |
|---|---|---:|---:|---:|
| act_evt_log | BASE TABLE | 0 | 0 | 1 |
| act_ge_bytearray | BASE TABLE | 0 | 0 | 0 |
| act_ge_property | BASE TABLE | 0 | 0 | 0 |
| act_hi_actinst | BASE TABLE | 0 | 1 | 0 |
| act_hi_attachment | BASE TABLE | 0 | 0 | 0 |
| act_hi_comment | BASE TABLE | 0 | 1 | 0 |
| act_hi_detail | BASE TABLE | 0 | 0 | 0 |
| act_hi_entitylink | BASE TABLE | 0 | 0 | 0 |
| act_hi_identitylink | BASE TABLE | 0 | 0 | 0 |
| act_hi_procinst | BASE TABLE | 0 | 1 | 0 |
| act_hi_taskinst | BASE TABLE | 0 | 1 | 0 |
| act_hi_tsk_log | BASE TABLE | 0 | 1 | 1 |
| act_hi_varinst | BASE TABLE | 0 | 0 | 0 |
| act_id_bytearray | BASE TABLE | 0 | 0 | 0 |
| act_id_group | BASE TABLE | 0 | 0 | 0 |
| act_id_info | BASE TABLE | 0 | 0 | 0 |
| act_id_membership | BASE TABLE | 0 | 0 | 0 |
| act_id_priv | BASE TABLE | 0 | 0 | 0 |
| act_id_priv_mapping | BASE TABLE | 0 | 0 | 0 |
| act_id_property | BASE TABLE | 0 | 0 | 0 |
| act_id_token | BASE TABLE | 0 | 0 | 0 |
| act_id_user | BASE TABLE | 0 | 1 | 0 |
| act_procdef_info | BASE TABLE | 0 | 0 | 0 |
| act_re_deployment | BASE TABLE | 0 | 1 | 0 |
| act_re_model | BASE TABLE | 0 | 1 | 0 |
| act_re_procdef | BASE TABLE | 0 | 1 | 0 |
| act_ru_actinst | BASE TABLE | 0 | 1 | 0 |
| act_ru_deadletter_job | BASE TABLE | 0 | 1 | 0 |
| act_ru_entitylink | BASE TABLE | 0 | 0 | 0 |
| act_ru_event_subscr | BASE TABLE | 0 | 1 | 0 |
| act_ru_execution | BASE TABLE | 0 | 1 | 0 |
| act_ru_external_job | BASE TABLE | 0 | 1 | 0 |
| act_ru_history_job | BASE TABLE | 0 | 1 | 0 |
| act_ru_identitylink | BASE TABLE | 0 | 0 | 0 |
| act_ru_job | BASE TABLE | 0 | 1 | 0 |
| act_ru_suspended_job | BASE TABLE | 0 | 1 | 0 |
| act_ru_task | BASE TABLE | 0 | 1 | 0 |
| act_ru_timer_job | BASE TABLE | 0 | 1 | 0 |
| act_ru_variable | BASE TABLE | 0 | 0 | 0 |
| addresses | BASE TABLE | 1 | 0 | 1 |
| blade_client | BASE TABLE | 1 | 0 | 0 |
| blade_code | BASE TABLE | 1 | 0 | 0 |
| blade_code_rule | BASE TABLE | 1 | 0 | 0 |
| blade_datasource | BASE TABLE | 1 | 0 | 0 |
| blade_dept | BASE TABLE | 1 | 0 | 1 |
| blade_dict | BASE TABLE | 1 | 0 | 0 |
| blade_hrm_field | BASE TABLE | 1 | 0 | 0 |
| blade_hrm_field_group | BASE TABLE | 1 | 0 | 0 |
| blade_log_api | BASE TABLE | 1 | 0 | 0 |
| blade_log_error | BASE TABLE | 1 | 0 | 0 |
| blade_log_usual | BASE TABLE | 1 | 0 | 0 |
| blade_menu | BASE TABLE | 1 | 0 | 1 |
| blade_menu_component | BASE TABLE | 1 | 0 | 1 |
| blade_menu_share | BASE TABLE | 1 | 0 | 1 |
| blade_message | BASE TABLE | 1 | 0 | 0 |
| blade_message_attachment | BASE TABLE | 1 | 0 | 0 |
| blade_message_notice_config | BASE TABLE | 1 | 0 | 0 |
| blade_message_read_log | BASE TABLE | 1 | 0 | 0 |
| blade_message_session | BASE TABLE | 1 | 0 | 0 |
| blade_message_session_member | BASE TABLE | 1 | 0 | 0 |
| blade_notice | BASE TABLE | 1 | 0 | 0 |
| blade_oss | BASE TABLE | 1 | 0 | 0 |
| blade_package_menu | BASE TABLE | 1 | 0 | 0 |
| blade_param | BASE TABLE | 1 | 0 | 0 |
| blade_person_status_flow | BASE TABLE | 1 | 0 | 0 |
| blade_person_status_flow_record | BASE TABLE | 1 | 0 | 0 |
| blade_portal_account_setting | BASE TABLE | 1 | 0 | 1 |
| blade_portal_config | BASE TABLE | 1 | 0 | 1 |
| blade_portal_default | BASE TABLE | 1 | 0 | 1 |
| blade_portal_element | BASE TABLE | 1 | 0 | 1 |
| blade_portal_element_lib | BASE TABLE | 1 | 0 | 1 |
| blade_portal_element_register | BASE TABLE | 1 | 0 | 1 |
| blade_portal_element_setting | BASE TABLE | 1 | 0 | 1 |
| blade_portal_element_style | BASE TABLE | 1 | 0 | 1 |
| blade_portal_element_template | BASE TABLE | 1 | 0 | 1 |
| blade_portal_grid_layout | BASE TABLE | 1 | 0 | 1 |
| blade_portal_grid_layout_share | BASE TABLE | 1 | 0 | 1 |
| blade_portal_layout | BASE TABLE | 1 | 0 | 1 |
| blade_portal_log | BASE TABLE | 1 | 0 | 1 |
| blade_portal_login_template | BASE TABLE | 1 | 0 | 1 |
| blade_portal_material | BASE TABLE | 1 | 0 | 1 |
| blade_portal_menu | BASE TABLE | 1 | 0 | 1 |
| blade_portal_menu_share | BASE TABLE | 1 | 0 | 1 |
| blade_portal_menu_style | BASE TABLE | 1 | 0 | 1 |
| blade_portal_news_template | BASE TABLE | 1 | 0 | 1 |
| blade_portal_page | BASE TABLE | 1 | 0 | 1 |
| blade_portal_page_share | BASE TABLE | 1 | 0 | 1 |
| blade_portal_page_stat | BASE TABLE | 1 | 0 | 1 |
| blade_portal_page_visitor | BASE TABLE | 1 | 0 | 1 |
| blade_portal_plugin | BASE TABLE | 1 | 0 | 1 |
| blade_portal_quick_search | BASE TABLE | 1 | 0 | 1 |
| blade_portal_quick_search_share | BASE TABLE | 1 | 0 | 1 |
| blade_portal_setting | BASE TABLE | 1 | 0 | 1 |
| blade_portal_synergy_area | BASE TABLE | 1 | 0 | 1 |
| blade_portal_theme | BASE TABLE | 1 | 0 | 1 |
| blade_portal_user_default | BASE TABLE | 1 | 0 | 1 |
| blade_portal_user_layout | BASE TABLE | 1 | 0 | 1 |
| blade_portal_user_theme | BASE TABLE | 1 | 0 | 1 |
| blade_post | BASE TABLE | 1 | 0 | 1 |
| blade_region | BASE TABLE | 1 | 0 | 0 |
| blade_report_file | BASE TABLE | 1 | 0 | 0 |
| blade_role | BASE TABLE | 1 | 0 | 1 |
| blade_role_menu | BASE TABLE | 1 | 0 | 1 |
| blade_role_menu_name | BASE TABLE | 1 | 0 | 1 |
| blade_role_scope | BASE TABLE | 1 | 0 | 0 |
| blade_scope_api | BASE TABLE | 1 | 0 | 0 |
| blade_scope_data | BASE TABLE | 1 | 0 | 1 |
| blade_scope_field | BASE TABLE | 1 | 0 | 1 |
| blade_tenant | BASE TABLE | 1 | 0 | 1 |
| blade_tenant_package | BASE TABLE | 1 | 0 | 1 |
| blade_top_menu | BASE TABLE | 1 | 0 | 0 |
| blade_top_menu_setting | BASE TABLE | 1 | 0 | 0 |
| blade_user | BASE TABLE | 1 | 0 | 1 |
| blade_user_complete_status | BASE TABLE | 1 | 0 | 0 |
| blade_user_ext_data | BASE TABLE | 1 | 0 | 0 |
| blade_user_oauth | BASE TABLE | 1 | 0 | 0 |
| defaultvalue | BASE TABLE | 1 | 0 | 0 |
| doc_custom_field | BASE TABLE | 1 | 0 | 0 |
| doc_custom_field_value | BASE TABLE | 1 | 0 | 0 |
| doc_detail | BASE TABLE | 1 | 0 | 0 |
| doc_detail_content | BASE TABLE | 1 | 0 | 0 |
| doc_detail_log | BASE TABLE | 1 | 0 | 0 |
| doc_dummy_detail | BASE TABLE | 1 | 0 | 0 |
| doc_engine_setting | BASE TABLE | 1 | 0 | 0 |
| doc_image_file | BASE TABLE | 1 | 0 | 0 |
| doc_mould | BASE TABLE | 1 | 0 | 0 |
| doc_praise | BASE TABLE | 1 | 0 | 0 |
| doc_recycle | BASE TABLE | 1 | 0 | 0 |
| doc_reply | BASE TABLE | 1 | 0 | 0 |
| doc_score | BASE TABLE | 1 | 0 | 0 |
| doc_sec_category | BASE TABLE | 1 | 0 | 0 |
| doc_sec_category_approve_wf_detail | BASE TABLE | 1 | 0 | 0 |
| doc_sec_category_coder | BASE TABLE | 1 | 0 | 0 |
| doc_sec_category_doc_property | BASE TABLE | 1 | 0 | 0 |
| doc_share | BASE TABLE | 1 | 0 | 0 |
| download_log | BASE TABLE | 1 | 0 | 0 |
| flow_def_bridge | BASE TABLE | 1 | 0 | 1 |
| flw_channel_definition | BASE TABLE | 0 | 1 | 0 |
| flw_event_definition | BASE TABLE | 0 | 1 | 0 |
| flw_event_deployment | BASE TABLE | 0 | 1 | 0 |
| flw_event_resource | BASE TABLE | 0 | 0 | 0 |
| form_dir_auth | BASE TABLE | 1 | 0 | 1 |
| form_layout | BASE TABLE | 1 | 0 | 1 |
| form_layout_type_name | BASE TABLE | 1 | 0 | 1 |
| form_manage_auth_scope | BASE TABLE | 1 | 0 | 1 |
| form_structure_version | BASE TABLE | 1 | 0 | 1 |
| form_structure_version_log | BASE TABLE | 1 | 0 | 1 |
| formtable_main_14 | BASE TABLE | 1 | 0 | 1 |
| formtable_main_14_dt1 | BASE TABLE | 1 | 0 | 1 |
| formtable_main_2 | BASE TABLE | 1 | 0 | 1 |
| formtable_main_2_dt1 | BASE TABLE | 1 | 0 | 1 |
| formtable_main_2_dt2 | BASE TABLE | 1 | 0 | 1 |
| formtable_main_2_dt3 | BASE TABLE | 1 | 0 | 1 |
| formtable_main_2_dt4 | BASE TABLE | 1 | 0 | 1 |
| formtable_main_2_dt5 | BASE TABLE | 1 | 0 | 1 |
| formtable_main_2_dt6 | BASE TABLE | 1 | 0 | 1 |
| formtable_main_2_dt7 | BASE TABLE | 1 | 0 | 1 |
| id_renumber_mapping | BASE TABLE | 1 | 0 | 0 |
| imagefile | BASE TABLE | 1 | 0 | 0 |
| lowcode_dbform | BASE TABLE | 1 | 0 | 1 |
| lowcode_dbform_button | BASE TABLE | 1 | 0 | 1 |
| lowcode_dbform_enhance_java | BASE TABLE | 1 | 0 | 1 |
| lowcode_dbform_enhance_js | BASE TABLE | 1 | 0 | 1 |
| lowcode_dbform_enhance_sql | BASE TABLE | 1 | 0 | 1 |
| lowcode_dbform_field | BASE TABLE | 1 | 0 | 1 |
| lowcode_dbform_field_foreignkey | BASE TABLE | 1 | 0 | 1 |
| lowcode_dbform_field_query | BASE TABLE | 1 | 0 | 1 |
| lowcode_dbform_field_web | BASE TABLE | 1 | 0 | 1 |
| lowcode_dbform_index | BASE TABLE | 1 | 0 | 1 |
| lowcode_dbform_role_button | BASE TABLE | 1 | 0 | 1 |
| lowcode_dbform_role_field | BASE TABLE | 1 | 0 | 1 |
| lowcode_dbform_summary | BASE TABLE | 1 | 0 | 1 |
| lowcode_desform | BASE TABLE | 1 | 0 | 0 |
| lowcode_group_dbform | BASE TABLE | 1 | 0 | 0 |
| lowcode_group_desform | BASE TABLE | 1 | 0 | 0 |
| lowcode_log_history_desform | BASE TABLE | 1 | 0 | 0 |
| mailresourcefile | BASE TABLE | 1 | 0 | 1 |
| mall_address | BASE TABLE | 1 | 0 | 1 |
| mall_addresses | BASE TABLE | 1 | 0 | 1 |
| mall_admin | BASE TABLE | 1 | 0 | 1 |
| mall_admin_role_backup | BASE TABLE | 1 | 0 | 1 |
| mall_admin_role_migration | BASE TABLE | 1 | 0 | 1 |
| mall_brand | BASE TABLE | 1 | 0 | 1 |
| mall_cart | BASE TABLE | 1 | 0 | 1 |
| mall_category | BASE TABLE | 1 | 0 | 1 |
| mall_category_attribute | BASE TABLE | 1 | 0 | 1 |
| mall_category_attribute_value | BASE TABLE | 1 | 0 | 1 |
| mall_category_brand | BASE TABLE | 1 | 0 | 1 |
| mall_category_param_template | BASE TABLE | 1 | 0 | 1 |
| mall_coupon | BASE TABLE | 1 | 0 | 1 |
| mall_logistics | BASE TABLE | 1 | 0 | 1 |
| mall_member_account | BASE TABLE | 1 | 0 | 1 |
| mall_member_benefit | BASE TABLE | 1 | 0 | 1 |
| mall_member_growth_log | BASE TABLE | 1 | 0 | 1 |
| mall_member_level | BASE TABLE | 1 | 0 | 1 |
| mall_member_points_log | BASE TABLE | 1 | 0 | 1 |
| mall_order | BASE TABLE | 1 | 0 | 1 |
| mall_order_item | BASE TABLE | 1 | 0 | 1 |
| mall_payment | BASE TABLE | 1 | 0 | 1 |
| mall_permission_backup | BASE TABLE | 1 | 0 | 1 |
| mall_product | BASE TABLE | 1 | 0 | 1 |
| mall_product_album_image | BASE TABLE | 1 | 0 | 1 |
| mall_product_attribute_value | BASE TABLE | 1 | 0 | 1 |
| mall_product_channel | BASE TABLE | 1 | 0 | 1 |
| mall_product_color | BASE TABLE | 1 | 0 | 1 |
| mall_product_image | BASE TABLE | 1 | 0 | 1 |
| mall_product_param | BASE TABLE | 1 | 0 | 1 |
| mall_product_relation | BASE TABLE | 1 | 0 | 1 |
| mall_product_size | BASE TABLE | 1 | 0 | 1 |
| mall_product_sku | BASE TABLE | 1 | 0 | 1 |
| mall_product_spec_attribute | BASE TABLE | 1 | 0 | 1 |
| mall_product_spec_value | BASE TABLE | 1 | 0 | 1 |
| mall_product_specification | BASE TABLE | 1 | 0 | 1 |
| mall_promotion | BASE TABLE | 1 | 0 | 1 |
| mall_promotion_product | BASE TABLE | 1 | 0 | 1 |
| mall_refund | BASE TABLE | 1 | 0 | 1 |
| mall_review | BASE TABLE | 1 | 0 | 1 |
| mall_review_image | BASE TABLE | 1 | 0 | 1 |
| mall_role_backup | BASE TABLE | 1 | 0 | 1 |
| mall_role_menu_migration | BASE TABLE | 1 | 0 | 1 |
| mall_role_permission_backup | BASE TABLE | 1 | 0 | 1 |
| mall_sales_channel | BASE TABLE | 1 | 0 | 1 |
| mall_sku_stock_log | BASE TABLE | 1 | 0 | 1 |
| mall_user_coupon | BASE TABLE | 1 | 0 | 1 |
| mode_auth_scheme | BASE TABLE | 1 | 0 | 1 |
| mode_browser | BASE TABLE | 1 | 0 | 1 |
| mode_browser_type | BASE TABLE | 1 | 0 | 1 |
| mode_customsearch | BASE TABLE | 1 | 0 | 1 |
| mode_customsearchbutton | BASE TABLE | 1 | 0 | 1 |
| mode_customtree | BASE TABLE | 1 | 0 | 1 |
| mode_customtreedetail | BASE TABLE | 1 | 0 | 1 |
| mode_expressionbase | BASE TABLE | 1 | 0 | 1 |
| mode_field_auth_group | BASE TABLE | 1 | 0 | 1 |
| mode_field_auth_subject | BASE TABLE | 1 | 0 | 1 |
| mode_fieldtype | BASE TABLE | 1 | 0 | 1 |
| mode_form_field_extend | BASE TABLE | 1 | 0 | 1 |
| mode_form_field_option | BASE TABLE | 1 | 0 | 1 |
| mode_formextend | BASE TABLE | 1 | 0 | 1 |
| mode_impexp_recorddetail | BASE TABLE | 1 | 0 | 1 |
| mode_pageexpand | BASE TABLE | 1 | 0 | 1 |
| mode_triggerworkflowset | BASE TABLE | 1 | 0 | 1 |
| mode_triggerworkflowsetdetail | BASE TABLE | 1 | 0 | 1 |
| mode_workflowtomodeset | BASE TABLE | 1 | 0 | 1 |
| modeattrlinkage | BASE TABLE | 1 | 0 | 1 |
| modecode | BASE TABLE | 1 | 0 | 1 |
| modecodedetail | BASE TABLE | 1 | 0 | 1 |
| modedatasharerule | BASE TABLE | 1 | 0 | 1 |
| modefieldauthorize | BASE TABLE | 1 | 0 | 1 |
| modeformfield | BASE TABLE | 1 | 0 | 1 |
| modeformgroup | BASE TABLE | 1 | 0 | 1 |
| modeinfo | BASE TABLE | 1 | 0 | 1 |
| moderightinfo | BASE TABLE | 1 | 0 | 1 |
| modetreefield | BASE TABLE | 1 | 0 | 1 |
| user_id_mapping | BASE TABLE | 1 | 0 | 1 |
| v_backup_tables_info | VIEW | 0 | 0 | 0 |
| wf_approval_log | BASE TABLE | 1 | 0 | 1 |
| wf_custom_action | BASE TABLE | 1 | 0 | 1 |
| wf_custom_action_audit | BASE TABLE | 1 | 0 | 1 |
| wf_custom_operation | BASE TABLE | 1 | 0 | 1 |
| wf_custom_operation_action | BASE TABLE | 1 | 0 | 1 |
| wf_custom_operation_right | BASE TABLE | 1 | 0 | 1 |
| wf_definition_gray | BASE TABLE | 1 | 0 | 1 |
| wf_ext_task | BASE TABLE | 1 | 0 | 1 |
| wf_form_snapshot | BASE TABLE | 1 | 0 | 1 |
| wf_free_link | BASE TABLE | 1 | 0 | 1 |
| wf_free_node | BASE TABLE | 1 | 0 | 1 |
| wf_instance | BASE TABLE | 1 | 0 | 1 |
| wf_matrix | BASE TABLE | 1 | 0 | 1 |
| wf_matrix_data | BASE TABLE | 1 | 0 | 1 |
| wf_matrix_field | BASE TABLE | 1 | 0 | 1 |
| wf_migration_map | BASE TABLE | 1 | 0 | 1 |
| wf_monitor_scope | BASE TABLE | 1 | 0 | 1 |
| wf_node_config_audit | BASE TABLE | 1 | 0 | 1 |
| wf_node_default_sign | BASE TABLE | 1 | 0 | 1 |
| wf_node_detail_filter | BASE TABLE | 1 | 0 | 1 |
| wf_node_detail_perm | BASE TABLE | 1 | 0 | 1 |
| wf_node_field_perm | BASE TABLE | 1 | 0 | 1 |
| wf_node_link | BASE TABLE | 1 | 0 | 1 |
| wf_node_operator | BASE TABLE | 1 | 0 | 1 |
| wf_node_recycle | BASE TABLE | 1 | 0 | 1 |
| wf_node_timeout | BASE TABLE | 1 | 0 | 1 |
| wf_number_biz_log | BASE TABLE | 1 | 0 | 0 |
| wf_odoc_dict | BASE TABLE | 1 | 0 | 1 |
| wf_odoc_doc | BASE TABLE | 1 | 0 | 0 |
| wf_odoc_doc_bookmark | BASE TABLE | 1 | 0 | 0 |
| wf_odoc_doc_type_change | BASE TABLE | 1 | 0 | 0 |
| wf_odoc_doc_type_change_revision | BASE TABLE | 1 | 0 | 0 |
| wf_odoc_doc_version | BASE TABLE | 1 | 0 | 0 |
| wf_odoc_exchange_inner | BASE TABLE | 1 | 0 | 0 |
| wf_odoc_exchange_setting | BASE TABLE | 1 | 0 | 0 |
| wf_odoc_gbt_profile | BASE TABLE | 1 | 0 | 0 |
| wf_odoc_layout_file | BASE TABLE | 1 | 0 | 0 |
| wf_odoc_list_set | BASE TABLE | 1 | 0 | 0 |
| wf_odoc_meta | BASE TABLE | 1 | 0 | 0 |
| wf_odoc_mould | BASE TABLE | 1 | 0 | 1 |
| wf_odoc_mould_bookmark | BASE TABLE | 1 | 0 | 0 |
| wf_odoc_mould_field_map | BASE TABLE | 1 | 0 | 0 |
| wf_odoc_number | BASE TABLE | 1 | 0 | 1 |
| wf_odoc_number_abbr | BASE TABLE | 1 | 0 | 0 |
| wf_odoc_number_request | BASE TABLE | 1 | 0 | 0 |
| wf_odoc_number_reserved | BASE TABLE | 1 | 0 | 0 |
| wf_odoc_number_seq | BASE TABLE | 1 | 0 | 0 |
| wf_odoc_opinion | BASE TABLE | 1 | 0 | 0 |
| wf_odoc_print_set | BASE TABLE | 1 | 0 | 0 |
| wf_odoc_process_set | BASE TABLE | 1 | 0 | 1 |
| wf_odoc_receive_group | BASE TABLE | 1 | 0 | 0 |
| wf_odoc_receive_unit | BASE TABLE | 1 | 0 | 0 |
| wf_odoc_request | BASE TABLE | 1 | 0 | 0 |
| wf_odoc_seal | BASE TABLE | 1 | 0 | 0 |
| wf_odoc_secret_rule | BASE TABLE | 1 | 0 | 0 |
| wf_odoc_setting | BASE TABLE | 1 | 0 | 0 |
| wf_odoc_sign_flow | BASE TABLE | 1 | 0 | 0 |
| wf_odoc_sign_notify | BASE TABLE | 1 | 0 | 0 |
| wf_odoc_sign_signer | BASE TABLE | 1 | 0 | 0 |
| wf_odoc_supervise | BASE TABLE | 1 | 0 | 0 |
| wf_odoc_supervise_setting | BASE TABLE | 1 | 0 | 0 |
| wf_process_definition | BASE TABLE | 1 | 0 | 1 |
| wf_process_node | BASE TABLE | 1 | 0 | 1 |
| wf_subflow_request | BASE TABLE | 1 | 0 | 0 |
| wf_supervise_config | BASE TABLE | 1 | 0 | 1 |
| wf_supervise_operator | BASE TABLE | 1 | 0 | 1 |
| wf_task | BASE TABLE | 1 | 0 | 1 |
| wf_test_log | BASE TABLE | 1 | 0 | 1 |
| wf_timeout_recalc_snapshot | BASE TABLE | 1 | 0 | 1 |
| wf_travel_finance_event | BASE TABLE | 1 | 0 | 1 |
| wf_travel_finance_item | BASE TABLE | 1 | 0 | 1 |
| wf_travel_finance_payment | BASE TABLE | 1 | 0 | 1 |
| wf_travel_finance_projection | BASE TABLE | 1 | 0 | 0 |
| wf_travel_finance_receipt | BASE TABLE | 1 | 0 | 1 |
| wf_travel_finance_reimburse | BASE TABLE | 1 | 0 | 1 |
| wf_workflow_attention | BASE TABLE | 1 | 0 | 1 |
| wf_workflow_type | BASE TABLE | 1 | 0 | 1 |
| workflow_bill | BASE TABLE | 1 | 0 | 1 |
| workflow_billfield | BASE TABLE | 1 | 0 | 1 |
| workflow_browserurl | BASE TABLE | 1 | 0 | 0 |
| workflow_formbase | BASE TABLE | 1 | 0 | 0 |
| workflow_formula | BASE TABLE | 1 | 0 | 1 |
```
```
