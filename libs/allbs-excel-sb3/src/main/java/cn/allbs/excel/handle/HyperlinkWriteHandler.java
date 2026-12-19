package cn.allbs.excel.handle;

import cn.allbs.excel.annotation.ExcelHyperlink;
import cn.allbs.excel.annotation.ExcelHyperlink.HyperlinkType;
import com.alibaba.excel.write.handler.RowWriteHandler;
import com.alibaba.excel.write.metadata.holder.WriteSheetHolder;
import com.alibaba.excel.write.metadata.holder.WriteTableHolder;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.*;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;

/**
 * 超链接写处理器
 * <p>
 * 在每行写入后，根据 {@link ExcelHyperlink} 注解配置为单元格添加超链接。
 * 支持 URL、文件、邮箱三种超链接类型。
 * </p>
 *
 * <p>处理流程：</p>
 * <ul>
 *     <li>扫描数据类字段上的 @ExcelHyperlink 注解</li>
 *     <li>记录需要添加超链接的列索引和类型</li>
 *     <li>每行写入后，为对应单元格创建超链接</li>
 * </ul>
 *
 * @author ChenQi
 * @since 2025-11-26
 */
@Slf4j
public class HyperlinkWriteHandler implements RowWriteHandler {

    /**
     * 数据类
     */
    private final Class<?> dataClass;

    /**
     * 列索引 -> 超链接类型映射
     */
    private final Map<Integer, HyperlinkType> hyperlinkColumnMap;

    /**
     * 构造函数
     *
     * @param dataClass 数据类
     */
    public HyperlinkWriteHandler(Class<?> dataClass) {
        this.dataClass = dataClass;
        this.hyperlinkColumnMap = new HashMap<>();
        initHyperlinkColumns();
    }

    /**
     * 初始化超链接列映射
     * <p>
     * 扫描 dataClass 的所有字段，找到带有 @ExcelHyperlink 注解的字段，
     * 根据 @ExcelProperty 的 index 属性确定列索引。
     * </p>
     */
    private void initHyperlinkColumns() {
        Field[] fields = dataClass.getDeclaredFields();
        int columnIndex = 0;

        for (Field field : fields) {
            // 跳过静态和 transient 字段
            if (java.lang.reflect.Modifier.isStatic(field.getModifiers()) ||
                java.lang.reflect.Modifier.isTransient(field.getModifiers())) {
                continue;
            }

            // 检查是否有 @ExcelProperty 注解（确定列顺序）
            com.alibaba.excel.annotation.ExcelProperty excelProperty =
                field.getAnnotation(com.alibaba.excel.annotation.ExcelProperty.class);

            if (excelProperty != null) {
                // 检查是否有 @ExcelHyperlink 注解
                ExcelHyperlink hyperlink = field.getAnnotation(ExcelHyperlink.class);
                if (hyperlink != null && hyperlink.enabled()) {
                    // 使用 @ExcelProperty 的 index 属性作为列索引
                    int index = excelProperty.index();
                    int colIndex = index >= 0 ? index : columnIndex;
                    hyperlinkColumnMap.put(colIndex, hyperlink.type());
                    log.debug("注册超链接列: field={}, column={}, type={}",
                            field.getName(), colIndex, hyperlink.type());
                }
                columnIndex++;
            }
        }
    }

    @Override
    public void beforeRowCreate(WriteSheetHolder writeSheetHolder, WriteTableHolder writeTableHolder,
                                Integer rowIndex, Integer relativeRowIndex, Boolean isHead) {
        // 不需要处理
    }

    @Override
    public void afterRowCreate(WriteSheetHolder writeSheetHolder, WriteTableHolder writeTableHolder,
                               Row row, Integer relativeRowIndex, Boolean isHead) {
        // 不需要处理
    }

    @Override
    public void afterRowDispose(WriteSheetHolder writeSheetHolder, WriteTableHolder writeTableHolder,
                                Row row, Integer relativeRowIndex, Boolean isHead) {
        // 跳过表头行
        if (isHead != null && isHead) {
            return;
        }

        // 为空数据行跳过
        if (row == null) {
            return;
        }

        // 获取 Workbook（通过 sheet 间接获取）
        Sheet sheet = writeSheetHolder.getSheet();
        Workbook workbook = sheet.getWorkbook();
        CreationHelper creationHelper = workbook.getCreationHelper();

        // 遍历需要添加超链接的列
        for (Map.Entry<Integer, HyperlinkType> entry : hyperlinkColumnMap.entrySet()) {
            int colIndex = entry.getKey();
            HyperlinkType type = entry.getValue();

            Cell cell = row.getCell(colIndex);
            if (cell == null || cell.getCellType() != CellType.STRING) {
                continue;
            }

            String url = cell.getStringCellValue();
            if (url == null || url.isEmpty()) {
                continue;
            }

            // 根据类型创建超链接
            org.apache.poi.common.usermodel.HyperlinkType poiType = convertHyperlinkType(type);
            Hyperlink hyperlink = creationHelper.createHyperlink(poiType);
            hyperlink.setAddress(url);

            // 设置超链接
            cell.setHyperlink(hyperlink);

            // 设置超链接字体样式（蓝色下划线）
            CellStyle style = workbook.createCellStyle();
            Font font = workbook.createFont();
            font.setUnderline(Font.U_SINGLE);
            font.setColor(IndexedColors.BLUE.getIndex());
            style.setFont(font);
            cell.setCellStyle(style);

            log.trace("已添加超链接: row={}, col={}, type={}, url={}",
                    row.getRowNum(), colIndex, type, url);
        }
    }

    /**
     * 转换超链接类型为 POI 类型
     *
     * @param type 注解中的超链接类型
     * @return POI 超链接类型
     */
    private org.apache.poi.common.usermodel.HyperlinkType convertHyperlinkType(HyperlinkType type) {
        switch (type) {
            case URL:
                return org.apache.poi.common.usermodel.HyperlinkType.URL;
            case FILE:
                return org.apache.poi.common.usermodel.HyperlinkType.FILE;
            case EMAIL:
                return org.apache.poi.common.usermodel.HyperlinkType.EMAIL;
            default:
                return org.apache.poi.common.usermodel.HyperlinkType.URL;
        }
    }
}
