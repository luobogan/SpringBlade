package org.springblade.formmode.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * 表单结构版本快照运行期元信息。
 *
 * <p>回显链路按业务行/流程实例的 form_version 取对应快照的字段集，
 * 用于前端裁剪初始值（只保留版本内字段，不凭空补当前新字段）。</p>
 */
@Data
@Schema(description = "表单结构版本快照元信息")
public class FormSnapshotInfoVO implements Serializable {

	@Serial
	private static final long serialVersionUID = 1L;

	@Schema(description = "指定版本快照是否存在（false=快照缺失，回显回退当前结构）")
	private Boolean snapshotFound;

	@Schema(description = "实际命中的版本号")
	private Integer versionNo;

	@Schema(description = "版本快照内的字段名集合（含字段编码、数据库列名及明细表前缀形式）")
	private List<String> fieldNames;

}
