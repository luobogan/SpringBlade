package org.springblade.workflow.service.helper;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Component;

import java.sql.PreparedStatement;
import java.sql.Statement;

/**
 * workflow 统一自增 ID 生成器。
 *
 * <p>替代 IdWorker.getId() 雪花ID。用于「不 insert 业务表、但需要预先拿到全局唯一 bigint id」的
 * 场景（如 bizTaskId 直写 Flowable 的 BIZ_TASK_ID_ 列）。底层是 {@code wf_id_seq} 序列表的
 * AUTO_INCREMENT，每次调用分配一个小自增 bigint，前端 JSON 不会精度丢失。</p>
 */
@Component
public class WfSeqIdGenerator {

    private final JdbcTemplate jdbcTemplate;

    public WfSeqIdGenerator(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** 分配一个新的全局自增 bigint id */
    public Long nextId() {
        KeyHolder holder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(
                "INSERT INTO wf_id_seq () VALUES ()", Statement.RETURN_GENERATED_KEYS);
            return ps;
        }, holder);
        Number key = holder.getKey();
        if (key == null) {
            throw new IllegalStateException("分配自增ID失败：wf_id_seq 未返回 generated key");
        }
        return key.longValue();
    }
}
