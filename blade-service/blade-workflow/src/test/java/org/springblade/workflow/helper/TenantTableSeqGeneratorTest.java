package org.springblade.workflow.helper;

import org.junit.jupiter.api.Test;
import org.springblade.core.redis.cache.BladeRedis;
import org.springblade.workflow.service.helper.TenantTableSeqGenerator;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * T0-4 按表发号器单元测试。
 * 验证：key 格式、水位参数传递、返回值、异常分支。
 */
class TenantTableSeqGeneratorTest {

    @SuppressWarnings("unchecked")
    private TenantTableSeqGenerator generatorReturning(Object executeResult) {
        BladeRedis bladeRedis = mock(BladeRedis.class);
        RedisTemplate<String, Object> template = mock(RedisTemplate.class);
        when(bladeRedis.getRedisTemplate()).thenReturn(template);
        when(template.execute(any(DefaultRedisScript.class), anyList(), any(Object[].class)))
            .thenReturn(executeResult);
        return new TenantTableSeqGenerator(bladeRedis);
    }

    @Test
    void nextId_returnsRedisValue() {
        TenantTableSeqGenerator gen = generatorReturning(4000000036L);
        Long id = gen.nextId("wf_process_definition", 4000000035L);
        assertEquals(4000000036L, id);
    }

    @Test
    void nextId_usesTablePrefixedKeyAndFloor() {
        BladeRedis bladeRedis = mock(BladeRedis.class);
        @SuppressWarnings("unchecked")
        RedisTemplate<String, Object> template = mock(RedisTemplate.class);
        when(bladeRedis.getRedisTemplate()).thenReturn(template);
        when(template.execute(any(DefaultRedisScript.class), anyList(), any(Object[].class)))
            .thenReturn(4000000100L);

        new TenantTableSeqGenerator(bladeRedis).nextId("wf_instance", 4000000000L);

        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<List<String>> keysCap = org.mockito.ArgumentCaptor.forClass(List.class);
        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<Object[]> argsCap = org.mockito.ArgumentCaptor.forClass(Object[].class);
        verify(template).execute(any(DefaultRedisScript.class), keysCap.capture(), argsCap.capture());
        assertEquals(Collections.singletonList("blade:id:seq:wf_instance"), keysCap.getValue());
        assertArrayEquals(new Object[]{"4000000000", "1"}, argsCap.getValue());
    }

    @Test
    void nextId_nullResultThrows() {
        TenantTableSeqGenerator gen = generatorReturning(null);
        assertThrows(IllegalStateException.class, () -> gen.nextId("wf_instance", 0));
    }

    @Test
    void nextId_blankTableThrows() {
        TenantTableSeqGenerator gen = generatorReturning(1L);
        assertThrows(IllegalArgumentException.class, () -> gen.nextId("  ", 0));
    }

    @Test
    void nextId_negativeFloorClampedToZero() {
        BladeRedis bladeRedis = mock(BladeRedis.class);
        @SuppressWarnings("unchecked")
        RedisTemplate<String, Object> template = mock(RedisTemplate.class);
        when(bladeRedis.getRedisTemplate()).thenReturn(template);
        when(template.execute(any(DefaultRedisScript.class), anyList(), any(Object[].class))).thenReturn(1L);

        new TenantTableSeqGenerator(bladeRedis).nextId("wf_instance", -100);

        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<Object[]> argsCap = org.mockito.ArgumentCaptor.forClass(Object[].class);
        verify(template).execute(any(DefaultRedisScript.class), anyList(), argsCap.capture());
        assertEquals("0", argsCap.getValue()[0]);
    }
}
