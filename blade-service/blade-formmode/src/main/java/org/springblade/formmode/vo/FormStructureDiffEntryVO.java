package org.springblade.formmode.vo;

import lombok.Data;

/**
 * 版本差异明细行。
 *
 * <p>changeType 取 added / removed / changed，与前端 VersionDiffModal 的标签语义一致。</p>
 */
@Data
public class FormStructureDiffEntryVO {

	/** 差异分区：BASIC / FIELD / LAYOUT / OPTION / EXTEND / GROUP / FOREIGN_KEY / INDEX */
	private String section;

	/** 分区内自然键，如字段名、布局类型+节点、明细表序号 */
	private String key;

	/** 发生变化的属性名 */
	private String field;

	private String oldValue;

	private String newValue;

	private String changeType;
}
