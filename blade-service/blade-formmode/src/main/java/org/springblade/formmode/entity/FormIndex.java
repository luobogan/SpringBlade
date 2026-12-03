package org.springblade.formmode.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 表单开发索引配置实体
 * 对应数据库表：lowcode_dbform_index（历史导入表，index_field 存逗号分隔字段编码）
 */
@Data
@TableName("lowcode_dbform_index")
@Schema(name = "表单索引配置", description = "表单开发索引配置")
public class FormIndex {

    @TableId(value = "id", type = IdType.INPUT)
    @Schema(name = "主键ID")
    private Long id;

    @TableField("tenant_id")
    private String tenantId;

    @TableField("create_user")
    private Long createUser;

    @TableField("create_time")
    private java.time.LocalDateTime createTime;

    @TableField("create_dept")
    private Long createDept;

    @TableField("update_user")
    private Long updateUser;

    @TableField("update_time")
    private java.time.LocalDateTime updateTime;

    @TableField("is_deleted")
    private Integer isDeleted;

    @TableField("status")
    private Integer status;

    @TableField("dbform_id")
    @Schema(name = "表单ID")
    private Long formId;

    @TableField("detail_table")
    @Schema(name = "所属表：0主表，>0明细表序号")
    private Integer detailTable;

    @TableField("index_name")
    @Schema(name = "索引名称")
    private String indexName;

    @TableField("index_field")
    @Schema(name = "索引字段（逗号分隔）")
    private String indexFieldCodeList;

    @TableField("index_type")
    @Schema(name = "索引类型：normal/unique")
    private String indexType;
}
