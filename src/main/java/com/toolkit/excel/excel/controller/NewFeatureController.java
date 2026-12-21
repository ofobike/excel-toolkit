package com.toolkit.excel.excel.controller;

import com.toolkit.excel.excel.entity.HyperlinkDataDTO;
import com.toolkit.excel.excel.entity.ImportTemplateDTO;
import com.toolkit.excel.excel.service.TestDataService;

import cn.allbs.excel.annotation.ExportExcel;
import cn.allbs.excel.annotation.ImportExcel;
import cn.allbs.excel.annotation.ImportTemplate;
import cn.allbs.excel.annotation.Sheet;
import cn.allbs.excel.vo.ErrorMessage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.util.CollectionUtils;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 新功能测试控制器
 * 演示 @ExcelHyperlink 超链接导出 和 @ImportTemplate 导入模板下载
 */
@RestController
@RequestMapping("/api/new-feature")
@CrossOrigin(origins = "*")
public class NewFeatureController {

    @Autowired
    private TestDataService testDataService;

    // ==================== @ExcelHyperlink 超链接导出 ====================

    /**
     * 1. 超链接导出 - URL链接
     * 演示 @ExcelHyperlink 注解为单元格添加可点击的URL链接
     */
    @GetMapping("/hyperlink/url")
    @ExportExcel(
        name = "项目链接列表",
        sheets = @Sheet(sheetName = "项目信息")
    )
    public List<HyperlinkDataDTO> hyperlinkUrlExport(@RequestParam(defaultValue = "10") int count) {
        return testDataService.generateHyperlinkData(count);
    }

    /**
     * 2. 超链接导出 - 邮箱链接
     * 演示 @ExcelHyperlink 注解为单元格添加可点击的邮箱链接
     * 点击邮箱链接可直接打开邮件客户端
     */
    @GetMapping("/hyperlink/email")
    @ExportExcel(
        name = "联系人邮箱列表",
        sheets = @Sheet(sheetName = "联系人")
    )
    public List<HyperlinkDataDTO> hyperlinkEmailExport(@RequestParam(defaultValue = "10") int count) {
        return testDataService.generateHyperlinkData(count);
    }

    /**
     * 3. 超链接导出 - 文件链接
     * 演示 @ExcelHyperlink 注解为单元格添加可点击的文件链接
     * 点击文件链接可打开本地文件
     */
    @GetMapping("/hyperlink/file")
    @ExportExcel(
        name = "附件文件列表",
        sheets = @Sheet(sheetName = "文件信息")
    )
    public List<HyperlinkDataDTO> hyperlinkFileExport(@RequestParam(defaultValue = "10") int count) {
        return testDataService.generateHyperlinkData(count);
    }

    /**
     * 4. 超链接导出 - 混合类型
     * 演示在一个Sheet中同时使用URL、邮箱、文件三种超链接类型
     */
    @GetMapping("/hyperlink/all")
    @ExportExcel(
        name = "超链接综合示例",
        sheets = @Sheet(sheetName = "综合信息")
    )
    public List<HyperlinkDataDTO> hyperlinkAllExport(@RequestParam(defaultValue = "15") int count) {
        return testDataService.generateHyperlinkData(count);
    }

    // ==================== @ImportTemplate 导入模板下载 ====================

    /**
     * 5. 下载导入模板 - 基本模板
     * 演示 @ImportTemplate 注解生成带说明文字的导入模板
     * 模板包含：标题行、说明文字行、表头行、数据验证规则
     */
    @GetMapping("/import-template/basic")
    @ExportExcel(
        name = "员工导入模板",
        sheets = @Sheet(
            sheetName = "员工信息",
            clazz = ImportTemplateDTO.class,
            importTemplate = @ImportTemplate(
                enabled = true,
                description = "请按照以下格式填写员工信息，所有带*号的字段为必填项。姓名2-10字，年龄18-65，工资3000-100000，日期格式yyyy-MM-dd。",
                descriptionRow = 0
            )
        )
    )
    public List<ImportTemplateDTO> downloadBasicTemplate() {
        // 返回空列表，只生成表头和说明文字
        return java.util.Collections.emptyList();
    }

    /**
     * 6. 下载导入模板 - 带示例数据
     * 演示 @ImportTemplate 注解生成带示例数据的导入模板
     * 模板包含：标题行、说明文字行、表头行、示例数据行、数据验证规则
     */
    @GetMapping("/import-template/with-samples")
    @ExportExcel(
        name = "员工导入模板-带示例",
        sheets = @Sheet(
            sheetName = "员工信息",
            clazz = ImportTemplateDTO.class,
            importTemplate = @ImportTemplate(
                enabled = true,
                description = "请按照以下格式填写员工信息，所有带*号的字段为必填项。",
                descriptionRow = 0
            )
        )
    )
    public List<ImportTemplateDTO> downloadTemplateWithSamples(@RequestParam(defaultValue = "3") int sampleCount) {
        return testDataService.generateImportTemplateSamples(sampleCount);
    }

    /**
     * 7. 带验证的导入 - 使用导入模板
     * 演示使用 @ImportTemplate 生成的模板进行数据导入
     * 支持数据验证和错误信息返回
     */
    @PostMapping("/import-template/import")
    public ResponseEntity<?> importWithTemplate(
            @ImportExcel List<ImportTemplateDTO> employees,
            @RequestAttribute(name = "excelErrors", required = false) List<ErrorMessage> excelErrors
    ) {
        Map<String, Object> result = new HashMap<>();

        if (!CollectionUtils.isEmpty(excelErrors)) {
            // 返回结构化的错误信息
            List<Map<String, Object>> structuredErrors = new java.util.ArrayList<>();

            excelErrors.forEach(em -> {
                em.getFieldErrors().forEach(fe -> {
                    Map<String, Object> error = new HashMap<>();
                    error.put("lineNum", em.getLineNum());
                    error.put("fieldName", fe.getFieldName());
                    error.put("errorType", fe.getErrorType());
                    error.put("message", fe.getMessage());
                    error.put("fullMessage", fe.getFullMessage());
                    structuredErrors.add(error);
                });
            });

            result.put("success", false);
            result.put("message", "数据验证失败");
            result.put("errors", structuredErrors);
            result.put("validCount", employees.size());
            result.put("errorCount", excelErrors.stream().mapToInt(ErrorMessage::getErrorCount).sum());
            return ResponseEntity.badRequest().body(result);
        }

        result.put("success", true);
        result.put("message", "导入成功");
        result.put("count", employees.size());
        result.put("data", employees);
        return ResponseEntity.ok(result);
    }

    /**
     * 8. 带验证的导入 - 跳过错误行
     * 演示使用 @ImportTemplate 生成的模板进行数据导入
     * 支持跳过校验错误，只导入正确的数据
     */
    @PostMapping("/import-template/import-skip-errors")
    public ResponseEntity<?> importWithTemplateSkipErrors(
            @ImportExcel List<ImportTemplateDTO> employees,
            @RequestAttribute(name = "excelErrors", required = false) List<ErrorMessage> excelErrors
    ) {
        Map<String, Object> result = new HashMap<>();

        int totalRows = employees.size() + (excelErrors != null ? excelErrors.size() : 0);
        int successCount = employees.size();
        int errorCount = excelErrors != null ? excelErrors.size() : 0;

        if (!CollectionUtils.isEmpty(excelErrors)) {
            // 返回错误摘要
            List<String> errorSummary = excelErrors.stream()
                    .limit(10)
                    .flatMap(em -> em.getErrorMessages().stream()
                            .map(msg -> "行号 " + em.getLineNum() + "：" + msg))
                    .collect(Collectors.toList());
            if (errorCount > 10) {
                errorSummary.add("... 还有 " + (errorCount - 10) + " 行错误数据被跳过");
            }

            result.put("success", true);
            result.put("message", String.format("导入完成（跳过了 %d 行错误数据）", errorCount));
            result.put("successCount", successCount);
            result.put("errorCount", errorCount);
            result.put("totalRows", totalRows);
            result.put("skipRate", String.format("%.2f%%", (errorCount * 100.0 / totalRows)));
            result.put("errorSummary", errorSummary);
        } else {
            result.put("success", true);
            result.put("message", "导入成功");
            result.put("successCount", successCount);
            result.put("errorCount", 0);
            result.put("totalRows", totalRows);
        }

        // 返回预览数据
        result.put("previewData", employees.size() > 10 ? employees.subList(0, 10) : employees);
        result.put("hasMore", employees.size() > 10);

        return ResponseEntity.ok(result);
    }
}