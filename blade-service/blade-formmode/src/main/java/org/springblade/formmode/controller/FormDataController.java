package org.springblade.formmode.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springblade.core.boot.ctrl.BladeController;
import org.springblade.core.secure.annotation.PreAuth;
import org.springblade.core.secure.utils.SecureUtil;
import org.springblade.core.log.exception.ServiceException;
import org.springblade.core.tool.api.R;
import org.springblade.core.tool.utils.StringUtil;
import org.springblade.workflow.constant.WorkflowConstant;
import org.springblade.formmode.dto.FieldDefinitionDTO;
import org.springblade.formmode.dto.FormDataDTO;
import org.springblade.formmode.dto.FormDataSaveDTO;
import org.springblade.formmode.service.IFieldDefinitionService;
import org.springblade.formmode.service.IFormDataService;
import org.springblade.formmode.enums.RightType;
import org.springblade.formmode.service.IFormModeService;
import org.springblade.formmode.service.IFormRightService;
import org.springblade.formmode.vo.FormDataVO;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;

import jakarta.validation.Valid;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 表单数据控制器
 *
 * 对应 既有规范 的 ModeDataManager (数据CRUD)
 */
@RestController
// 路径统一：后端原为 /form/data，前端 formDataApi 用 /form-data，
// 此处同时暴露两个路径，保证新旧调用方均可命中，避免联调阻塞（文档 3.4-7）
// 网关对 blade-formmode 做 StripPrefix，前端实际命中无前缀路径 /form/data、/form-data；
// Feign 直连（IFormmodeClient）使用带前缀路径 /api/blade-formmode/form/data。
// 两类路径均暴露，保证网关调用与 Feign 直连都能命中。
@RequestMapping({"/api/blade-formmode/form/data", "/api/blade-formmode/form-data", "/form/data", "/form-data"})
@Tag(name = "表单数据", description = "表单数据的增删改查")
@RequiredArgsConstructor
@Slf4j
public class FormDataController extends BladeController {

    private final IFormDataService formDataService;
    private final IFormModeService formModeService;
    private final IFormRightService formRightService;
    private final IFieldDefinitionService fieldDefinitionService;

    // ── 模块权限校验开关（非流程场景，对标 既有规范 moderightinfo 的 7 种 righttype）──
    // 写操作默认强制：checkRight 在「该模块未配置任何权限」时放行，故默认开启对无配置模块零影响；
    /** 写操作（新建/编辑/删除）是否强制模块权限校验 */
    @Value("${blade.formmode.right-check.enforce:true}")
    private boolean writeRightEnforce;
    /** 读操作（详情/分页）是否强制模块权限校验；默认 false（先 warn 观察，灰度后再开） */
    @Value("${blade.formmode.right-check.enforce-read:false}")
    private boolean readRightEnforce;
    /** 安全档位：strict 时模块权限校验异常 fail-closed（拒绝写操作） */
    @Value("${blade.formmode.security.profile:compat}")
    private String securityProfile;

    /**
     * 模块操作权限校验（非流程场景）。
     *
     * <p>语义（{@link IFormRightService#checkRight}）：该模块<b>未配置任何权限时放行</b>；
     * 配置了但当前用户（角色/部门/人员，objid=0 表示全部）未命中则拒绝。</p>
     *
     * <p>兜底策略：解析不到 modeId（表单未建模块 / 数据模型 int 溢出）时放行；
     * 校验过程异常也降级为放行 + 告警——权限链路故障不应阻断业务主流程。</p>
     *
     * @param modeId  模块ID（modeinfo.id）
     * @param type    权限类型
     * @param enforce true=未通过则抛异常拒绝；false=仅告警（灰度观察模式）
     */
    private void assertModeRight(Long modeId, RightType type, boolean enforce) {
        if (modeId == null) {
            return;
        }
        boolean ok;
        try {
            ok = formRightService.checkRight(modeId, type.getCode(), SecureUtil.getUserId());
        } catch (Exception e) {
            if ("strict".equalsIgnoreCase(securityProfile)) {
                log.error("[formmode] 模块权限校验异常，strict 档位拒绝. modeId={}, type={}, err={}", modeId, type, e.getMessage());
                throw new org.springblade.core.log.exception.ServiceException("模块权限校验失败，拒绝操作");
            }
            log.warn("[formmode] 模块权限校验异常，按放行处理. modeId={}, type={}, err={}", modeId, type, e.getMessage());
            return;
        }
        if (ok) {
            return;
        }
        if (enforce) {
            throw new ServiceException("无权执行该操作（" + type.getName() + "不足）");
        }
        log.warn("[formmode] 模块权限校验未通过（观察模式，未阻断）. modeId={}, type={}, user={}",
            modeId, type, SecureUtil.getUserId());
    }

    /** 字段配置完成校验：未配置字段时禁止新增/编辑/单元格写入 */
    private void assertFieldConfigured(Long formId) {
        if (formId == null || !fieldDefinitionService.isConfigured(String.valueOf(formId))) {
            throw new ServiceException("请先完成字段配置，再进行数据编辑操作");
        }
    }

    /**
     * 保存表单数据（新建/编辑）
     */
    @PostMapping("/save")
    @PreAuth(WorkflowConstant.HAS_ROLE_WORKFLOW)
    public R<Long> save(@Valid @RequestBody FormDataDTO formDataDTO) {
        Long dataId = formDataService.saveFormData(formDataDTO);
        return R.data(dataId, "数据保存成功");
    }

    /**
     * 按「表单ID」写入业务数据（新增/更新一行，返回业务数据ID）。
     *
     * <p>供 blade-workflow 发起流程时创建业务数据行：返回的 id 即 {@code wf_instance.data_id}。
     * 与 {@link #save} 不同，本接口按 {@code workflow_bill.table_name} 解析真实表名，不依赖
     * modeinfo 模块，故对迁移过来的表单（表名与表单ID不一致）同样可用。</p>
     *
     * <p>Feign 直连路径：{@code POST /form-data/save-by-form}（不带 /api/blade-formmode 前缀）。</p>
     *
     * <p><b>鉴权</b>：本接口是「发起流程时创建业务数据行 + 回填 request_id」的落点，
     * 由 blade-workflow 以<b>当前用户身份</b>（Feign 透传 token）调用。普通员工发起自己的申请时
     * 也会走到这里，故只要求「已登录」（{@link WorkflowConstant#HAS_AUTH}）—— 否则会出现
     * 「流程能发起，但业务表没有对应行 / request_id 没回填」（L3 自检 business_row_ready=0）。</p>
     */
    @PostMapping("/save-by-form")
    @PreAuth(WorkflowConstant.HAS_AUTH)
    public R<Long> saveByForm(@Valid @RequestBody FormDataSaveDTO dto) {
        Long dataId = formDataService.saveBusinessData(dto);
        return R.data(dataId, "业务数据保存成功");
    }

    /**
     * 按「表单ID」新增业务数据行（前端契约：POST /form-data/{formId}）。
     *
     * <p>按前端 {@code dataApi.create(formId, fieldMap)}：路径携带 formId，请求体为
     * 字段名→值的 Map。内部复用 {@link #saveByForm} 同口径的 {@code saveBusinessData}，
     * 按 {@code workflow_bill.table_name} 定位真实业务表，仅写入存在的列。</p>
     *
     * <p>前端独立「新增数据」页面（/formmode/formview/aae?mode=add）即命中本接口。</p>
     */
    @PostMapping("/{formId}")
    @PreAuth(WorkflowConstant.HAS_ROLE_WORKFLOW)
    public R<Long> createByForm(@PathVariable Long formId,
                                @RequestBody Map<String, Object> fieldValues) {
        assertFieldConfigured(formId);
        assertModeRight(formRightService.resolveModeIdByFormId(formId), RightType.CREATE, writeRightEnforce);
        FormDataSaveDTO dto = new FormDataSaveDTO();
        dto.setFormId(formId);
        // ⚠️ 前端 buildSubmitValues 把明细行放在 body.detailRows；必须拆出来设为 DTO 字段，
        // 否则 detailRows 会被当成主表字段忽略、明细表永远不落库。
        dto.setFieldValues(stripDetailRows(fieldValues, dto));
        Long dataId = formDataService.saveBusinessData(dto);
        return R.data(dataId, "业务数据新增成功");
    }

    /**
     * 按「表单ID」更新业务数据行（前端契约：PUT /form-data/{formId}/{dataId}）。
     *
     * <p>按前端 {@code dataApi.update(formId, dataId, fieldMap)}。dataId 非空即走
     * {@code saveBusinessData} 的更新分支（按 id 更新该行存在的列）。</p>
     */
    @PutMapping("/{formId}/{dataId}")
    @PreAuth(WorkflowConstant.HAS_ROLE_WORKFLOW)
    public R<Long> updateByForm(@PathVariable Long formId,
                                @PathVariable Long dataId,
                                @RequestBody Map<String, Object> fieldValues) {
        assertFieldConfigured(formId);
        assertModeRight(formRightService.resolveModeIdByFormId(formId), RightType.EDIT, writeRightEnforce);
        FormDataSaveDTO dto = new FormDataSaveDTO();
        dto.setFormId(formId);
        dto.setDataId(dataId);
        dto.setFieldValues(stripDetailRows(fieldValues, dto));
        Long id = formDataService.saveBusinessData(dto);
        return R.data(id, "业务数据更新成功");
    }

    /**
     * 按「单元格」更新业务数据（通用列表行内编辑专用）。
     *
     * <p>前端契约：{@code PUT /form-data/{formId}/{dataId}/cell}，body = {@code {fieldName, value}}。</p>
     *
     * <p>与 {@link #updateByForm}（整体覆盖）的差异：<b>只更新指定的一个字段</b>，
     * 其余字段一律保留库中原值 —— 通用列表的行内编辑只能提交「这一格改了什么」，
     * 若走整体覆盖会把未加载/未渲染的字段清空。</p>
     */
    @PutMapping("/{formId}/{dataId}/cell")
    @PreAuth(WorkflowConstant.HAS_ROLE_WORKFLOW)
    public R<Boolean> updateCellByForm(@PathVariable Long formId,
                                       @PathVariable Long dataId,
                                       @RequestBody Map<String, Object> payload,
                                       @RequestParam(required = false) String resourceCode) {
        assertFieldConfigured(formId);
        assertModeRight(formRightService.resolveModeIdByFormId(formId), RightType.EDIT, writeRightEnforce);
        if (payload == null) {
            throw new ServiceException("请求体不能为空");
        }
        Object fieldName = payload.get("fieldName");
        Boolean ok = formDataService.updateFormDataCell(formId, dataId,
            fieldName == null ? null : String.valueOf(fieldName), payload.get("value"), resourceCode);
        return R.data(ok, ok ? "单元格更新成功" : "未更新到数据");
    }

    /**
     * 按「表单ID」批量删除业务数据行（前端契约：POST /form-data/{formId}/batch-delete）。
     *
     * <p>按前端 {@code dataApi.batchDelete(formId, ids)}（body=ids 数组）。
     * 复用 {@code deleteBusinessData}（按 {@code workflow_bill.table_name} 定位真实表）。</p>
     */
    @PostMapping("/{formId}/batch-delete")
    @PreAuth(WorkflowConstant.HAS_ROLE_WORKFLOW)
    public R<Boolean> batchDeleteByForm(@PathVariable Long formId,
                                        @RequestBody List<Long> dataIds) {
        assertModeRight(formRightService.resolveModeIdByFormId(formId), RightType.DELETE, writeRightEnforce);
        if (dataIds == null || dataIds.isEmpty()) {
            return R.success("批量删除成功");
        }
        for (Long dataId : dataIds) {
            formDataService.deleteBusinessData(formId, dataId);
        }
        return R.success("批量删除成功");
    }

    /**
     * 获取数据详情
     */
    @GetMapping("/{modeId}/{dataId}")
    @PreAuth(WorkflowConstant.HAS_AUTH)
    public R<FormDataVO> detail(@PathVariable Long modeId, @PathVariable Long dataId) {
        assertModeRight(modeId, RightType.DETAIL, readRightEnforce);
        FormDataVO result = formDataService.getFormDataById(modeId, dataId);
        return result != null ? R.data(result) : R.fail("数据不存在");
    }

    /**
     * 分页查询数据
     */
    @PostMapping("/page/{modeId}")
    @PreAuth(WorkflowConstant.HAS_AUTH)
    public R<Page<Map<String, Object>>> page(@PathVariable Long modeId,
                                              @RequestParam(defaultValue = "1") long current,
                                              @RequestParam(defaultValue = "10") long size,
                                              @RequestBody(required = false) Map<String, Object> params) {
        assertModeRight(modeId, RightType.VIEW, readRightEnforce);
        Page<?> page = new Page<>(current, size);
        Page<Map<String, Object>> result = formDataService.pageFormData(modeId, page, params);
        return R.data(result);
    }

    /**
     * 按「数据权限规则」分页查询业务数据（数据权限 · 列表预览专用）。
     *
     * <p>与 {@code /page/{modeId}} 的差异：叠加 {@code blade_scope_data} 的列清单
     * （scope_field）与行级规则（scope_column / scope_type / scope_value），
     * 语义与 {@code BladeDataScopeHandler#sqlCondition} 一致。</p>
     *
     * <p>用途：数据权限的「列表预览」必须展示<b>当前数据权限配置下的真实数据</b>，
     * 而不是 mock 数据。</p>
     *
     * @param modeId       表单ID
     * @param current      页码
     * @param size         每页条数
     * @param resourceCode 资源编号（= 菜单 code），用于定位数据权限规则；为空则不套规则
     * @param params       过滤条件（字段名 → 值，LIKE 模糊）
     */
    @PostMapping("/page-scope/{modeId}")
    @PreAuth(WorkflowConstant.HAS_AUTH)
    public R<Page<Map<String, Object>>> pageByScope(@PathVariable Long modeId,
                                                    @RequestParam(defaultValue = "1") long current,
                                                    @RequestParam(defaultValue = "10") long size,
                                                    @RequestParam(required = false) String resourceCode,
                                                    @RequestBody(required = false) Map<String, Object> params) {
        Page<?> page = new Page<>(current, size);
        Page<Map<String, Object>> result = formDataService.pageFormDataByScope(modeId, page, params, resourceCode);
        return R.data(result);
    }

    /**
     * 删除数据
     */
    @DeleteMapping("/{modeId}/{dataId}")
    @PreAuth(WorkflowConstant.HAS_ROLE_WORKFLOW)
    public R<Boolean> delete(@PathVariable Long modeId, @PathVariable Long dataId) {
        boolean result = formDataService.deleteFormData(modeId, dataId);
        return result ? R.success("数据删除成功") : R.fail("数据不存在");
    }

    /**
     * 按「表单ID」删除业务数据行（供 blade-workflow 删除草稿清理业务行）。
     *
     * <p>与 {@code /save-by-form} 对称：按 {@code workflow_bill.table_name} 解析真实表名，
     * 不依赖 modeinfo 模块。鉴权同 {@code /save-by-form}——仅要求「已登录」
     * （{@link WorkflowConstant#HAS_AUTH}），由 blade-workflow 以当前用户身份（Feign 透传 token）调用。</p>
     */
    @DeleteMapping("/by-form")
    @PreAuth(WorkflowConstant.HAS_AUTH)
    public R<Boolean> deleteByForm(@RequestParam("formId") Long formId,
                                   @RequestParam("dataId") Long dataId) {
        boolean result = formDataService.deleteBusinessData(formId, dataId);
        return result ? R.success("业务数据删除成功") : R.fail("数据不存在");
    }

    /**
     * 按「表单ID + 数据ID」读取业务数据行（含自定义字段值）。
     *
     * <p>与 {@code /by-form} 删除对称：按 {@code workflow_bill.table_name} 定位真实业务表，
     * 返回 {@link FormDataVO#getFieldValues()}（字段名→值，已过滤系统字段）。
     * 供 blade-workflow 公文套红时按表单字段填充书签（Feign 透传 token，仅要求已登录）。</p>
     */
    @GetMapping("/by-form")
    @PreAuth(WorkflowConstant.HAS_AUTH)
    public R<FormDataVO> getByForm(@RequestParam("formId") Long formId,
                                   @RequestParam("dataId") String dataIdStr) {
        Long dataId = parseOptionalLong(dataIdStr);
        if (dataId == null) {
            return R.fail("数据ID非法");
        }
        FormDataVO result = formDataService.getFormDataById(formId, dataId);
        return result != null ? R.data(result) : R.fail("数据不存在");
    }

    private Long parseOptionalLong(String value) {
        if (value == null || !value.matches("\\d+")) {
            return null;
        }
        try {
            return Long.valueOf(value);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 按「表单ID + 数据ID」读取<b>明细表数据</b>（补齐明细持久化缺口）。
     *
     * <p>明细物理表（{@code {主表名}_dtN}）此前无读取入口，导致明细只存在于流程快照 JSON，
     * 无法查询 / 统计 / 关联。本端点按 {@code workflow_bill.table_name} 定位主表，再从
     * information_schema 动态发现其明细表并逐表取行。</p>
     *
     * <p>返回 {@code 明细表名 → 行列表}；该表单无明细时返回空对象（不报错）。
     * 鉴权同 {@code /by-form}——仅要求已登录（Feign 透传 token）。</p>
     */
    @GetMapping("/by-form/detail")
    @PreAuth(WorkflowConstant.HAS_AUTH)
    public R<Map<String, List<Map<String, Object>>>> getDetailByForm(@RequestParam("formId") Long formId,
                                                                     @RequestParam("dataId") Long dataId) {
        return R.data(formDataService.getDetailData(formId, dataId));
    }

    /**
     * 批量删除数据
     */
    @DeleteMapping("/batch/{modeId}")
    @PreAuth(WorkflowConstant.HAS_ROLE_WORKFLOW)
    public R<Boolean> batchDelete(@PathVariable Long modeId, @RequestBody List<Long> dataIds) {
        boolean result = formDataService.batchDeleteFormData(modeId, dataIds);
        return result ? R.success("批量删除成功") : R.fail("删除失败");
    }

    /**
     * 获取字段定义
     */
    @GetMapping("/fields/{modeId}")
    public R<List<FieldDefinitionDTO>> getFields(@PathVariable Long modeId) {
        List<FieldDefinitionDTO> fields = formModeService.getFieldDefinitions(modeId);
        return R.data(fields);
    }

    /**
     * 获取字段定义（前端契约：GET /form-data/{formId}/fields）
     *
     * <p>与 {@link #getFields} 语义一致，仅路径顺序不同以按前端 {@code formDataApi.getFieldDefinitions}；
     * 网关 StripPrefix 后前端命中的正是无前缀的 /form-data/{formId}/fields。</p>
     */
    @GetMapping("/{formId}/fields")
    public R<List<FieldDefinitionDTO>> getFieldsByForm(@PathVariable Long formId) {
        List<FieldDefinitionDTO> fields = formModeService.getFieldDefinitions(formId);
        return R.data(fields);
    }

    /**
     * 从请求 Map 中拆出 detailRows 到 DTO，避免明细行被当作主表字段忽略。
     * 支持前端两种传法：顶层 detailRows，或嵌在 fieldValues.detailRows（历史行为）。
     */
    @SuppressWarnings("unchecked")
    private Map<String, Object> stripDetailRows(Map<String, Object> body, FormDataSaveDTO dto) {
        Map<String, Object> fields = new java.util.LinkedHashMap<>(body == null ? java.util.Collections.emptyMap() : body);
        Object dr = fields.remove("detailRows");
        if (dr instanceof Map) {
            dto.setDetailRows((Map<String, List<Map<String, Object>>>) dr);
        }
        return fields;
    }

    /**
     * Excel 批量导入预览（不落库）：解析表头→字段映射、按流程级无需导入字段过滤。
     * skipFields 由调用方从 workflow 流程级 function_settings.fieldNotImport 读取后传入。
     */
    @PostMapping(value = "/{formId}/excel-import", consumes = "multipart/form-data")
    @PreAuth(WorkflowConstant.HAS_ROLE_WORKFLOW)
    public R<org.springblade.formmode.dto.ExcelImportPreviewDTO> previewExcelImport(
        @PathVariable Long formId,
        @RequestParam("file") org.springframework.web.multipart.MultipartFile file,
        @RequestParam(value = "skipFields", required = false) String skipFields,
        @RequestParam(value = "detailTable", required = false) Integer detailTable) {
        try {
            List<String> skips = new ArrayList<>();
            if (StringUtil.isNotBlank(skipFields)) {
                for (String s : skipFields.split("[,，;；\\s]+")) {
                    if (StringUtil.isNotBlank(s)) {
                        skips.add(s.trim());
                    }
                }
            }
            return R.data(formDataService.previewExcelImport(formId, file.getBytes(), skips, detailTable));
        } catch (org.springblade.core.log.exception.ServiceException e) {
            throw e;
        } catch (Exception e) {
            throw new org.springblade.core.log.exception.ServiceException("解析 Excel 失败: " + e.getMessage());
        }
    }

    /** 确认导入：把预览的行数据批量写入业务表 */
    @PostMapping("/{formId}/excel-import/confirm")
    @PreAuth(WorkflowConstant.HAS_ROLE_WORKFLOW)
    @SuppressWarnings("unchecked")
    public R<Integer> confirmExcelImport(
        @PathVariable Long formId,
        @RequestBody Map<String, Object> payload) {
        Object rowsObj = payload == null ? null : payload.get("rows");
        if (!(rowsObj instanceof java.util.List)) {
            return R.fail("导入数据格式错误：缺少 rows");
        }
        return R.data(formDataService.confirmExcelImport(formId, (java.util.List<Map<String, Object>>) rowsObj));
    }

}
