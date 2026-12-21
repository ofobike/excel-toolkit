package com.toolkit.excel.excel.entity;

import cn.allbs.excel.annotation.ExcelHyperlink;
import com.alibaba.excel.annotation.ExcelProperty;
import com.alibaba.excel.annotation.write.style.ColumnWidth;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 超链接数据DTO - 用于测试 @ExcelHyperlink 注解
 * 演示为单元格添加URL/邮箱/文件链接
 */
@Data
public class HyperlinkDataDTO {

    @ExcelProperty(value = "项目ID", index = 0)
    @ColumnWidth(10)
    private Long id;

    @ExcelProperty(value = "项目名称", index = 1)
    @ColumnWidth(25)
    private String projectName;

    /**
     * 项目链接 - URL类型超链接
     * 点击可跳转到网页
     */
    @ExcelProperty(value = "项目链接", index = 2)
    @ColumnWidth(35)
    @ExcelHyperlink(type = ExcelHyperlink.HyperlinkType.URL)
    private String projectUrl;

    /**
     * 负责人邮箱 - 邮箱类型超链接
     * 点击可打开邮件客户端
     */
    @ExcelProperty(value = "负责人邮箱", index = 3)
    @ColumnWidth(30)
    @ExcelHyperlink(type = ExcelHyperlink.HyperlinkType.EMAIL)
    private String email;

    /**
     * 附件路径 - 文件类型超链接
     * 点击可打开本地文件
     */
    @ExcelProperty(value = "附件路径", index = 4)
    @ColumnWidth(40)
    @ExcelHyperlink(type = ExcelHyperlink.HyperlinkType.FILE)
    private String filePath;

    /**
     * 项目预算
     */
    @ExcelProperty(value = "项目预算", index = 5)
    @ColumnWidth(15)
    private BigDecimal budget;

    /**
     * 创建时间
     */
    @ExcelProperty(value = "创建时间", index = 6)
    @ColumnWidth(20)
    private LocalDateTime createTime;

    /**
     * 项目状态
     */
    @ExcelProperty(value = "状态", index = 7)
    @ColumnWidth(10)
    private String status;

    /**
     * 备注链接 - URL类型超链接，用于跳转到备注详情页
     */
    @ExcelProperty(value = "备注详情", index = 8)
    @ColumnWidth(30)
    @ExcelHyperlink(type = ExcelHyperlink.HyperlinkType.URL)
    private String remarkUrl;
}