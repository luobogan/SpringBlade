package org.springblade.workflow.service.helper;

import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicLong;

/**
 * workflow 统一 ID 生成器（内存自增，从 1 开始）。
 *
 * <p>用于「不 insert 业务表、但需要预先拿到全局唯一 bigint id」的场景
 * （如 bizTaskId 直写 Flowable 的 BIZ_TASK_ID_ 列、业务建行失败时的 dataId 占位）。</p>
 *
 * <p>2026-12-09：此前实现依赖 wf_id_seq 数据库序列表，表缺失会导致流程发起 500；
 * 改为内存 {@link AtomicLong} 发号，不依赖任何表。存量 ID 为雪花（19 位），
 * 与新发的小整数不冲突。单实例部署下保证唯一；重启后计数器从 1 重新开始。</p>
 */
@Component
public class WfSeqIdGenerator {

	private static final AtomicLong SEQ = new AtomicLong(0);

	/** 全局唯一自增 ID（进程内，从 1 开始） */
	public Long nextId() {
		return SEQ.incrementAndGet();
	}
}
