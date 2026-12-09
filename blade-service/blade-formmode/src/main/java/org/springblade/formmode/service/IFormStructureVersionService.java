package org.springblade.formmode.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import org.springblade.formmode.vo.FormStructureDiffVO;
import org.springblade.formmode.vo.FormStructureLogVO;
import org.springblade.formmode.vo.FormStructureVersionVO;

/**
 * 表单结构版本控制服务。
 */
public interface IFormStructureVersionService {

	/**
	 * 在结构发生变更后捕获版本；若与最新版本无实质差异则不产生新版本。
	 *
	 * @param formId     表单ID（workflow_bill.id）
	 * @param changeType CREATE/UPDATE/ROLLBACK/MANUAL
	 * @param summary    变更摘要
	 */
	void capture(Long formId, String changeType, String summary);

	/**
	 * 强制捕获版本（用于回滚等必须留痕的场景）。
	 */
	void captureForced(Long formId, String changeType, String summary);

	IPage<FormStructureVersionVO> listVersions(Long formId, Integer current, Integer size);

	FormStructureVersionVO getVersion(Long versionId);

	FormStructureDiffVO diff(Long fromVersionId, Long toVersionId);

	/**
	 * 回滚到指定版本，并自动追加一条回滚版本。
	 */
	boolean rollback(Long versionId);

	IPage<FormStructureLogVO> listLogs(Long formId, Integer current, Integer size, String action);
}
