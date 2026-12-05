package org.springblade.formmode.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;
import java.util.Map;

/**
 * Excel 导入预览结果。
 *
 * <p>解析 Excel 后不直接落库，先返回表头→字段映射和行数据供用户确认；
 * 确认后由 {@code /form-data/{formId}/excel-import/confirm} 走 saveBusinessData 批量写入。</p>
 */
@Data
@Schema(description = "Excel 导入预览")
public class ExcelImportPreviewDTO implements Serializable {

	@Serial
	private static final long serialVersionUID = 1L;

	@Schema(description = "Excel 表头 → 字段DB列名映射（未匹配的列为 null）")
	private Map<String, String> headerMapping;

	@Schema(description = "被流程级规则/只读权限过滤掉的列名")
	private List<String> skippedFields;

	@Schema(description = "解析出的行数据（key=字段DB列名）")
	private List<Map<String, Object>> rows;

	@Schema(description = "解析错误行（行号 → 错误信息）")
	private Map<Integer, String> errors;

	@Schema(description = "总行数")
	private Integer total;
}
