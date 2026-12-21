package com.toolkit.excel.excel.entity;

import cn.allbs.excel.annotation.ExcelValidation;
import cn.allbs.excel.annotation.ValidationType;
import com.alibaba.excel.annotation.ExcelProperty;
import com.alibaba.excel.annotation.write.style.ColumnWidth;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 导入模板DTO - 用于测试 @ImportTemplate 注解
 * ImportTemplate 用在 @Sheet 注解内部，不在类上
 * 演示生成只含表头的模板，带说明文字和数据验证规则
 */
@Data
public class ImportTemplateDTO {

    /**
     * 姓名 - 必填，文本长度验证
     */
    @ExcelProperty(value = "* 姓名", index = 0)
    @ColumnWidth(15)
    @ExcelValidation(type = ValidationType.TEXT_LENGTH, minLength = 2, maxLength = 10, errorMessage = "姓名长度必须在2-10个字符之间", promptMessage = "请输入2-10个字符的姓名", showPromptBox = true)
    private String name;

    /**
     * 性别 - 必填，下拉列表验证
     */
    @ExcelProperty(value = "* 性别", index = 1)
    @ColumnWidth(10)
    @ExcelValidation(type = ValidationType.LIST, options = {"男", "女"}, errorMessage = "性别只能选择：男、女", promptMessage = "请选择性别", showPromptBox = true)
    private String gender;

    /**
     * 年龄 - 必填，整数范围验证
     */
    @ExcelProperty(value = "* 年龄", index = 2)
    @ColumnWidth(10)
    @ExcelValidation(type = ValidationType.INTEGER, min = 18, max = 65, errorMessage = "年龄必须在18-65之间", promptMessage = "请输入18-65之间的整数", showPromptBox = true)
    private Integer age;

    /**
     * 部门 - 必填，下拉列表验证
     */
    @ExcelProperty(value = "* 部门", index = 3)
    @ColumnWidth(15)
    @ExcelValidation(type = ValidationType.LIST, options = {"技术部", "市场部", "人力资源部", "财务部", "运营部"}, errorMessage = "请从下拉列表中选择部门", promptMessage = "请选择部门", showPromptBox = true)
    private String department;

    /**
     * 职位 - 必填
     */
    @ExcelProperty(value = "* 职位", index = 4)
    @ColumnWidth(15)
    @ExcelValidation(type = ValidationType.TEXT_LENGTH, minLength = 2, maxLength = 20, errorMessage = "职位长度必须在2-20个字符之间")
    private String position;

    /**
     * 邮箱 - 选填
     */
    @ExcelProperty(value = "邮箱", index = 5)
    @ColumnWidth(30)
    private String email;

    /**
     * 手机号 - 选填
     */
    @ExcelProperty(value = "手机号", index = 6)
    @ColumnWidth(15)
    @ExcelValidation(type = ValidationType.TEXT_LENGTH, minLength = 11, maxLength = 11, errorMessage = "手机号必须为11位数字", promptMessage = "请输入11位手机号", showPromptBox = true)
    private String phone;

    /**
     * 工资 - 选填，小数范围验证
     */
    @ExcelProperty(value = "工资", index = 7)
    @ColumnWidth(15)
    @ExcelValidation(type = ValidationType.DECIMAL, min = 3000.0, max = 100000.0, errorMessage = "工资必须在3000-100000之间", promptMessage = "请输入工资金额", showPromptBox = true)
    private BigDecimal salary;

    /**
     * 入职日期 - 选填，日期验证
     */
    @ExcelProperty(value = "入职日期", index = 8)
    @ColumnWidth(15)
    @ExcelValidation(type = ValidationType.DATE, dateFormat = "yyyy-MM-dd", errorMessage = "请输入有效的日期格式", promptMessage = "请输入日期，格式：yyyy-MM-dd", showPromptBox = true)
    private LocalDate hireDate;

    /**
     * 工作年限 - 选填
     */
    @ExcelProperty(value = "工作年限", index = 9)
    @ColumnWidth(12)
    @ExcelValidation(type = ValidationType.INTEGER, min = 0, max = 50, errorMessage = "工作年限必须大于等于0")
    private Integer workYears;

    /**
     * 备注 - 选填
     */
    @ExcelProperty(value = "备注", index = 10)
    @ColumnWidth(30)
    private String remark;
}