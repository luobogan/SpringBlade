package org.springblade.workflow.config;

import com.baomidou.mybatisplus.core.incrementer.DefaultIdentifierGenerator;
import com.baomidou.mybatisplus.core.incrementer.IdentifierGenerator;
import org.springblade.workflow.entity.WfInstance;
import org.springblade.workflow.service.helper.WfSeqIdGenerator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/**
 * 流程实例ID生成器：仅对 {@link WfInstance} 使用内存自增 ID（从 1 开始），
 * 其它实体委托 MyBatis-Plus 默认雪花生成器，行为不变。
 *
 * <p>为什么不用 {@code @TableId(type=AUTO)}：WfInstance 继承 TenantEntity → BaseEntity，
 * id 字段定义在 BaseEntity。子类重声明同名字段会导致 Lombok getter/setter 与 MP 反射访问
 * 不同字段（setId 后 getId 仍为 null），且 MP 继承场景下不回填 AUTO id，最终
 * wf_form_snapshot.inst_id 为 null 报 500。本方案在 insert 前由应用层生成 ID 写入
 * BaseEntity.id，getId() 全程一致，无回填问题。</p>
 *
 * <p>发号复用 {@link WfSeqIdGenerator} 的同一个 AtomicLong，与 bizTaskId 共享全局序列，
 * 不用转换表、不用数据库。单实例部署下保证唯一，重启后从 1 重新计数。</p>
 */
@Configuration
public class WfInstanceIdGeneratorConfig {

	private final WfSeqIdGenerator seqIdGenerator;
	private final DefaultIdentifierGenerator delegate = new DefaultIdentifierGenerator();

	public WfInstanceIdGeneratorConfig(WfSeqIdGenerator seqIdGenerator) {
		this.seqIdGenerator = seqIdGenerator;
	}

	@Bean
	@Primary
	public IdentifierGenerator wfIdentifierGenerator() {
		return new IdentifierGenerator() {
			@Override
			public boolean assignId(Object entity) {
				return entity instanceof WfInstance || delegate.assignId(entity);
			}

			@Override
			public Number nextId(Object entity) {
				if (entity instanceof WfInstance) {
					return seqIdGenerator.nextId();
				}
				return delegate.nextId(entity);
			}

			@Override
			public String nextUUID(Object entity) {
				return delegate.nextUUID(entity);
			}
		};
	}
}
