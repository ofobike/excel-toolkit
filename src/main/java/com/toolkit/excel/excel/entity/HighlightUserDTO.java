package com.toolkit.excel.excel.entity;

import cn.allbs.excel.annotation.CellStyleDef;
import cn.allbs.excel.annotation.Condition;
import cn.allbs.excel.annotation.ConditionalStyle;
import com.alibaba.excel.annotation.ExcelProperty;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 条件高亮用户 DTO（金丝雀新功能 A）
 * 在 age 字段按阈值上色，导出 xlsx 后肉眼可见重点用户：
 *   age >= 50  -> 红底白字（资深）
 *   age >= 35  -> 黄底（中年）
 *   age <  35  -> 绿底（年轻）
 */
@Data
public class HighlightUserDTO {

    @ExcelProperty(value = "用户ID", index = 0)
    private Long id;

    @ExcelProperty(value = "用户名", index = 1)
    private String username;

    @ExcelProperty(value = "邮箱", index = 2)
    private String email;

    @ExcelProperty(value = "创建时间", index = 3)
    private LocalDateTime createTime;

    @ExcelProperty(value = "年龄", index = 4)
    @ConditionalStyle(conditions = {
            @Condition(value = ">=50", style = @CellStyleDef(backgroundColor = "#FF0000", fontColor = "#FFFFFF")),
            @Condition(value = ">=35", style = @CellStyleDef(backgroundColor = "#FFFF00")),
            @Condition(value = "<35", style = @CellStyleDef(backgroundColor = "#00FF00"))
    })
    private Integer age;

    @ExcelProperty(value = "状态", index = 5)
    private String status;
}
