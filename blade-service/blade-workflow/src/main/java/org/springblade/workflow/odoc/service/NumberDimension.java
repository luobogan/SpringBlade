package org.springblade.workflow.odoc.service;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;

/**
 * 流程编号流水维度。未启用的维度统一为 -1。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class NumberDimension {

    public static final Long NONE_LONG = -1L;
    public static final Integer NONE_INT = -1;
    public static final String NONE_STRING = "-1";

    private Long defId;
    private Long formId;
    private Integer year;
    private Integer month;
    private Integer day;
    private Long fieldId;
    private String fieldValue;
    private Long supSubCompanyId;
    private Long subCompanyId;
    private Long departmentId;

    /** 默认按当前日期产生年/月/日维度，其余维度未启用。 */
    public static NumberDimension defaults(Long defId, Long formId) {
        LocalDate now = LocalDate.now();
        return NumberDimension.builder()
            .defId(defId == null ? NONE_LONG : defId)
            .formId(formId == null ? NONE_LONG : formId)
            .year(now.getYear())
            .month(now.getMonthValue())
            .day(now.getDayOfMonth())
            .fieldId(NONE_LONG)
            .fieldValue(NONE_STRING)
            .supSubCompanyId(NONE_LONG)
            .subCompanyId(NONE_LONG)
            .departmentId(NONE_LONG)
            .build();
    }
}
