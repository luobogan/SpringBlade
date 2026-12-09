package org.springblade.workflow.service.helper;

import org.springblade.core.redis.cache.BladeRedis;
import org.springframework.stereotype.Component;

/**
 * workflow 统一 ID 生成器（Redis INCR 全局自增，从 1 开始）。
 *
 * <p>用于「不 insert 业务表、但需要预先拿到全局唯一 bigint id」的场景
 * （如 bizTaskId 直写 Flowable 的 BIZ_TASK_ID_ 列、业务建行失败时的 dataId 占位、
 * 以及 WfInstanceIdGeneratorConfig 对流程实例 ID 的发号）。</p>
 *
 * <p>演进：wf_id_seq 表（依赖数据库，表缺失导致 500）→ AtomicLong（重启归零、
 * 多实例撞号）→ Redis INCR。Redis 的 INCR 是原子操作，跨 JVM 全局唯一，
 * 服务重启/多实例部署都不会重复；key 不设过期，序列持续递增。</p>
 */
@Component
public class WfSeqIdGenerator {

	/** 全局序列 key（不设过期；Redis 中不存在时首次 INCR 返回 1） */
	private static final String SEQ_KEY = "blade:workflow:seq";

	private final BladeRedis bladeRedis;

	public WfSeqIdGenerator(BladeRedis bladeRedis) {
		this.bladeRedis = bladeRedis;
	}

	/** 全局唯一自增 ID（Redis 原子 INCR，跨实例、跨重启唯一） */
	public Long nextId() {
		Long id = bladeRedis.incr(SEQ_KEY);
		if (id == null || id < 1) {
			throw new IllegalStateException("Redis 自增发号失败：key=" + SEQ_KEY);
		}
		return id;
	}
}
