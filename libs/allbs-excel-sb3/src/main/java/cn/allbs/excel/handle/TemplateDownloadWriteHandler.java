package cn.allbs.excel.handle;

import cn.allbs.excel.annotation.ImportTemplate;
import com.alibaba.excel.write.handler.SheetWriteHandler;
import com.alibaba.excel.write.metadata.holder.WriteSheetHolder;
import com.alibaba.excel.write.metadata.holder.WriteWorkbookHolder;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddress;

import java.lang.reflect.Field;

/**
 * 导入模板下载写处理器
 * <p>
 * 在 Sheet 创建后，根据 {@link ImportTemplate} 注解配置生成导入模板。
 * 模板模式下只保留表头行，可选择性添加说明文字和样式。
 * </p>
 *
 * <p>模板特性：</p>
 * <ul>
 *     <li>只包含表头行，不包含数据行</li>
 *     <li>可选添加模板说明文字</li>
 *     <li>保留数据验证规则（下拉列表等）</li>
 *     <li>保留条件格式规则</li>
 * </ul>
 *
 * @author ChenQi
 * @since 2025-11-26
 */
@Slf4j
public class TemplateDownloadWriteHandler implements SheetWriteHandler {

    /**
     * 数据类
     */
    private final Class<?> dataClass;

    /**
     * 模板说明文字
     */
    private final String description;

    /**
     * 说明文字所在行
     */
    private final int descriptionRow;

    /**
     * 构造函数
     *
     * @param dataClass    数据类
     * @param description  说明文字
     * @param descriptionRow 说明文字所在行
     */
    public TemplateDownloadWriteHandler(Class<?> dataClass, String description, int descriptionRow) {
        this.dataClass = dataClass;
        this.description = description;
        this.descriptionRow = descriptionRow;
    }

    /**
     * 从注解配置创建处理器
     *
     * @param dataClass 数据类
     * @param template  模板注解配置
     * @return 处理器实例
     */
    public static TemplateDownloadWriteHandler fromAnnotation(Class<?> dataClass, ImportTemplate template) {
        return new TemplateDownloadWriteHandler(
            dataClass,
            template.description(),
            template.descriptionRow()
        );
    }

    @Override
    public void beforeSheetCreate(WriteWorkbookHolder writeWorkbookHolder, WriteSheetHolder writeSheetHolder) {
        // 不需要处理
    }

    @Override
    public void afterSheetCreate(WriteWorkbookHolder writeWorkbookHolder, WriteSheetHolder writeSheetHolder) {
        Sheet sheet = writeSheetHolder.getSheet();
        Workbook workbook = writeWorkbookHolder.getWorkbook();

        // 如果有说明文字，添加到指定行
        if (description != null && !description.isEmpty()) {
            addDescriptionRow(sheet, workbook);
        }

        // 设置模板样式
        setTemplateStyle(sheet, workbook);

        log.info("导入模板生成完成: dataClass={}, description={}",
                dataClass.getSimpleName(),
                description != null && !description.isEmpty() ? description : "无");
    }

    /**
     * 添加说明文字行
     *
     * @param sheet    工作表
     * @param workbook 工作簿
     */
    private void addDescriptionRow(Sheet sheet, Workbook workbook) {
        // 获取或创建说明行
        Row descRow = sheet.getRow(descriptionRow);
        if (descRow == null) {
            descRow = sheet.createRow(descriptionRow);
        }

        // 获取表头列数
        Row headerRow = sheet.getRow(0);
        if (headerRow == null) {
            return;
        }
        int lastColNum = headerRow.getLastCellNum();

        // 合并说明行的所有列
        if (lastColNum > 1) {
            sheet.addMergedRegion(new CellRangeAddress(
                descriptionRow, descriptionRow, 0, lastColNum - 1
            ));
        }

        // 设置说明文字
        Cell descCell = descRow.createCell(0);
        descCell.setCellValue(description);

        // 设置说明文字样式
        CellStyle descStyle = workbook.createCellStyle();
        Font descFont = workbook.createFont();
        descFont.setColor(IndexedColors.GREY_50_PERCENT.getIndex());
        descFont.setItalic(true);
        descFont.setFontHeightInPoints((short) 10);
        descStyle.setFont(descFont);
        descStyle.setWrapText(true);
        descStyle.setAlignment(HorizontalAlignment.LEFT);
        descCell.setCellStyle(descStyle);

        // 自动调整说明行高度
        descRow.setHeight((short) -1);

        log.debug("已添加模板说明: row={}, text={}", descriptionRow, description);
    }

    /**
     * 设置模板样式
     * <p>
     * 为表头行添加特殊样式，标识这是模板文件
     * </p>
     *
     * @param sheet    工作表
     * @param workbook 工作簿
     */
    private void setTemplateStyle(Sheet sheet, Workbook workbook) {
        Row headerRow = sheet.getRow(0);
        if (headerRow == null) {
            return;
        }

        // 为表头添加浅蓝色背景
        CellStyle headerStyle = workbook.createCellStyle();
        headerStyle.setFillForegroundColor(IndexedColors.LIGHT_CORNFLOWER_BLUE.getIndex());
        headerStyle.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        headerStyle.setAlignment(HorizontalAlignment.CENTER);

        // 设置表头字体加粗
        Font headerFont = workbook.createFont();
        headerFont.setBold(true);
        headerStyle.setFont(headerFont);

        // 应用样式到表头单元格
        for (int i = 0; i < headerRow.getLastCellNum(); i++) {
            Cell cell = headerRow.getCell(i);
            if (cell != null) {
                cell.setCellStyle(headerStyle);
            }
        }

        // 冻结表头行
        if (description != null && !description.isEmpty()) {
            // 如果有说明行，冻结说明行和表头行
            sheet.createFreezePane(0, descriptionRow + 2);
        } else {
            // 否则只冻结表头行
            sheet.createFreezePane(0, 1);
        }

        log.debug("已设置模板样式: 表头背景色=浅蓝色, 冻结行数={}",
                description != null && !description.isEmpty() ? descriptionRow + 2 : 1);
    }
}
