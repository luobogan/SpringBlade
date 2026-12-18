package org.springblade.formmode.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import org.springblade.formmode.entity.FormLayout;
import org.springblade.formmode.vo.FormSnapshotInfoVO;
import org.springblade.formmode.vo.FormStructureDiffVO;
import org.springblade.formmode.vo.FormStructureLogVO;
import org.springblade.formmode.vo.FormStructureVersionVO;
import org.springblade.formmode.vo.FormVersionConfirmVO;
import org.springblade.formmode.vo.FormVersionPreviewVO;

import java.util.List;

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
	 * @return 捕获是否成功（无差异跳过也算成功；落库/序列化失败返回 false）
	 */
	boolean capture(Long formId, String changeType, String summary);

	/**
	 * 强制捕获版本（用于回滚等必须留痕的场景）。
	 *
	 * @return 捕获是否成功
	 */
	boolean captureForced(Long formId, String changeType, String summary);

	/**
	 * 捕获预览（摘要锁）：只读计算字段变更方案、下一版本号与当前结构指纹，不落库。
	 */
	FormVersionPreviewVO preview(Long formId, String changeType, String summary);

	/**
	 * 确认捕获（摘要锁）：按 formId 加锁后重算方案与指纹，与预览回传值不一致则拒绝（conflict=true），
	 * 一致才创建版本；无实质变化时不新建版本，仅对齐 current_version。
	 */
	FormVersionConfirmVO confirm(Long formId, String changeType, String summary,
		String expectedFingerprint, Integer expectedNextVersionNo, String expectedPlanHash);

	IPage<FormStructureVersionVO> listVersions(Long formId, Integer current, Integer size);

	FormStructureVersionVO getVersion(Long versionId);

	/**
	 * 读取指定版本的布局快照（由 structure_json.layouts 还原）。
	 *
	 * @param formId    表单ID
	 * @param versionNo 版本号（空返回 null）
	 * @return null=快照不存在/无法解析（调用方回退当前布局）；空列表=快照存在但无布局
	 */
	List<FormLayout> getSnapshotLayouts(Long formId, Integer versionNo);

	/**
	 * 读取指定版本快照的字段元信息（字段名集合 + 快照是否存在）。
	 *
	 * @param formId    表单ID
	 * @param versionNo 版本号（空取最新快照）
	 */
	FormSnapshotInfoVO getSnapshotInfo(Long formId, Integer versionNo);

	FormStructureDiffVO diff(Long fromVersionId, Long toVersionId);

	/**
	 * 回滚到指定版本，并自动追加一条回滚版本。
	 */
	boolean rollback(Long versionId);

	IPage<FormStructureLogVO> listLogs(Long formId, Integer current, Integer size, String action);
}
