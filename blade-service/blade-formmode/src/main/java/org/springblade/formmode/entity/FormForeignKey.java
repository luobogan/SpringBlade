package org.springblade.formmode.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 表单开发外键配置实体
 * 对应数据库表：lowcode_dbform_field_foreignkey
 *
 * <p>与 JeeLowCode 一致：外键是元数据（主附表绑定/回填），不生成物理 FOREIGN KEY 约束。</p>
 */
@Data
@TableName("lowcode_dbform_field_foreignkey")
@Schema(name = "表单外键配置", description = "表单开发外键配置")
public class FormForeignKey {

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

    @TableField("field_code")
    @Schema(name = "外键字段编码")
    private String fieldCode;

    @TableField("main_table")
    @Schema(name = "外键主表名")
    private String mainTable;

    @TableField("main_field")
    @Schema(name = "外键主键字段")
    private String mainField;
}
