package org.springblade.workflow.resolver;

import org.junit.jupiter.api.Test;
import org.springblade.workflow.entity.WfNodeOperator;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * E9 签字顺序（0–999.99）排序单测：引擎 MI sequential 严格按 List 顺序派单，
 * 故 resolveWithForm 拍平前的排序值直接决定依次审批的先后。
 */
class WfOperatorSignSortTest {

    private static WfNodeOperator op(String objId, String sort, Integer groupNo) {
        WfNodeOperator o = new WfNodeOperator();
        o.setObjId(objId);
        o.setSignSortValue(sort);
        o.setGroupNo(groupNo);
        return o;
    }

    private static List<String> objIds(List<WfNodeOperator> ops) {
        List<String> out = new ArrayList<>();
        for (WfNodeOperator o : ops) out.add(o.getObjId());
        return out;
    }

    @Test
    void 有排序值_按数值升序含小数() {
        List<WfNodeOperator> in = List.of(
            op("C", "2.5", 1), op("A", "0.5", 1), op("B", "1", 1));
        assertEquals(List.of("A", "B", "C"), objIds(WfOperatorResolver.sortOperatorsBySignOrder(in)));
    }

    @Test
    void 无排序值_原样返回同一实例_存量零回归() {
        List<WfNodeOperator> in = List.of(op("A", null, 1), op("B", null, 2));
        assertSame(in, WfOperatorResolver.sortOperatorsBySignOrder(in));
    }

    @Test
    void 部分有排序值_无值排最后且保持相对顺序() {
        List<WfNodeOperator> in = List.of(
            op("X", null, 1), op("B", "2", 1), op("Y", null, 2), op("A", "1", 1));
        assertEquals(List.of("A", "B", "X", "Y"),
            objIds(WfOperatorResolver.sortOperatorsBySignOrder(in)));
    }

    @Test
    void 相同排序值_按groupNo次级排序() {
        List<WfNodeOperator> in = List.of(
            op("A", "1", 2), op("B", "1", 1));
        assertEquals(List.of("B", "A"), objIds(WfOperatorResolver.sortOperatorsBySignOrder(in)));
    }

    @Test
    void 越界或非数字_视为无值排最后() {
        List<WfNodeOperator> in = List.of(
            op("BAD", "abc", 1), op("HIGH", "1000", 1), op("OK", "3.5", 1));
        assertEquals(List.of("OK", "BAD", "HIGH"),
            objIds(WfOperatorResolver.sortOperatorsBySignOrder(in)));
    }
}
