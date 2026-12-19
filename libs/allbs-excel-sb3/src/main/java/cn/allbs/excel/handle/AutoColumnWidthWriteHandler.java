package cn.allbs.excel.handle;

import cn.allbs.excel.annotation.AutoColumnWidth;
import com.alibaba.excel.write.handler.SheetWriteHandler;
import com.alibaba.excel.write.metadata.holder.WriteSheetHolder;
import com.alibaba.excel.write.metadata.holder.WriteWorkbookHolder;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.*;

import java.nio.charset.StandardCharsets;

/**
 * 列宽自适应写处理器
 * <p>
 * 在 Sheet 创建后，根据 {@link AutoColumnWidth} 注解配置自动调整列宽。
 * 列宽会根据内容长度自动计算，支持设置最小和最大列宽限制。
 * </p>
 *
 * <p>列宽计算规则：</p>
 * <ul>
 *     <li>遍历每一列的所有行，计算最大内容宽度</li>
 *     <li>中文字符按2个字符宽度计算</li>
 *     <li>列宽 = 最大内容宽度 + 2（留白）</li>
 *     <li>限制在 [minWidth, maxWidth] 范围内</li>
 * </ul>
 *
 * @author ChenQi
 * @since 2025-11-26
 */
@Slf4j
public class AutoColumnWidthWriteHandler implements SheetWriteHandler {

    /**
     * 最小列宽（字符数）
     */
    private final int minWidth;

    /**
     * 最大列宽（字符数）
     */
    private final int maxWidth;

    /**
     * 是否包含表头行
     */
    private final boolean includeHeader;

    /**
     * 构造函数（使用默认值）
     */
    public AutoColumnWidthWriteHandler() {
        this(8, 50, true);
    }

    /**
     * 构造函数
     *
     * @param minWidth      最小列宽
     * @param maxWidth      最大列宽
     * @param includeHeader 是否包含表头
     */
    public AutoColumnWidthWriteHandler(int minWidth, int maxWidth, boolean includeHeader) {
        this.minWidth = minWidth;
        this.maxWidth = maxWidth;
        this.includeHeader = includeHeader;
    }

    @Override
    public void beforeSheetCreate(WriteWorkbookHolder writeWorkbookHolder, WriteSheetHolder writeSheetHolder) {
        // 不需要处理
    }

    @Override
    public void afterSheetCreate(WriteWorkbookHolder writeWorkbookHolder, WriteSheetHolder writeSheetHolder) {
        Sheet sheet = writeSheetHolder.getSheet();

        // 获取最后一行和最后一列
        int lastRowNum = sheet.getLastRowNum();
        if (lastRowNum < 0) {
            log.debug("Sheet 为空，跳过列宽自适应");
            return;
        }

        // 获取列数（从表头行获取）
        Row headerRow = sheet.getRow(0);
        if (headerRow == null) {
            log.debug("表头行不存在，跳过列宽自适应");
            return;
        }
        int lastColumnNum = headerRow.getLastCellNum();

        log.debug("开始计算列宽自适应: 行数={}, 列数={}", lastRowNum + 1, lastColumnNum);

        // 遍历每一列，计算最大宽度
        for (int col = 0; col < lastColumnNum; col++) {
            int maxColumnWidth = 0;

            // 确定起始行
            int startRow = includeHeader ? 0 : 1;

            for (int rowNum = startRow; rowNum <= lastRowNum; rowNum++) {
                Row row = sheet.getRow(rowNum);
                if (row == null) {
                    continue;
                }

                Cell cell = row.getCell(col);
                if (cell == null) {
                    continue;
                }

                // 计算单元格内容宽度
                int cellWidth = getCellWidth(cell);
                maxColumnWidth = Math.max(maxColumnWidth, cellWidth);
            }

            // 应用最小/最大列宽限制
            int finalWidth = Math.max(minWidth, Math.min(maxWidth, maxColumnWidth + 2));

            // 设置列宽（Excel 列宽单位是1/256个字符宽度）
            sheet.setColumnWidth(col, finalWidth * 256);

            log.trace("列{} 设置宽度: {} 字符", col, finalWidth);
        }

        log.info("列宽自适应设置完成: 共{}列", lastColumnNum);
    }

    /**
     * 计算单元格内容宽度
     * <p>
     * 根据单元格类型计算内容的字符宽度，中文字符按2个字符计算。
     * </p>
     *
     * @param cell 单元格
     * @return 内容宽度（字符数）
     */
    private int getCellWidth(Cell cell) {
        if (cell == null) {
            return 0;
        }

        CellType cellType = cell.getCellType();
        String content;

        switch (cellType) {
            case STRING:
                content = cell.getStringCellValue();
                break;
            case NUMERIC:
                if (DateUtil.isCellDateFormatted(cell)) {
                    content = "yyyy-MM-dd HH:mm:ss";
                } else {
                    content = String.valueOf(cell.getNumericCellValue());
                }
                break;
            case BOOLEAN:
                content = String.valueOf(cell.getBooleanCellValue());
                break;
            case FORMULA:
                content = cell.getCellFormula();
                break;
            default:
                return 0;
        }

        if (content == null || content.isEmpty()) {
            return 0;
        }

        // 计算宽度：中文字符按2个字符计算，其他按1个字符计算
        int width = 0;
        for (char c : content.toCharArray()) {
            // CJK 统一汉字范围：0x4E00-0x9FFF
            // CJK 扩展A范围：0x3400-0x4DBF
            // 全角字符范围：0xFF00-0xFFEF
            if (isChinese(c)) {
                width += 2;
            } else {
                width += 1;
            }
        }

        return width;
    }

    /**
     * 判断字符是否为中文字符
     *
     * @param c 字符
     * @return 是否为中文
     */
    private boolean isChinese(char c) {
        // CJK 统一汉字
        if (c >= 0x4E00 && c <= 0x9FFF) {
            return true;
        }
        // CJK 扩展A
        if (c >= 0x3400 && c <= 0x4DBF) {
            return true;
        }
        // 全角字符
        if (c >= 0xFF00 && c <= 0xFFEF) {
            return true;
        }
        return false;
    }
}
