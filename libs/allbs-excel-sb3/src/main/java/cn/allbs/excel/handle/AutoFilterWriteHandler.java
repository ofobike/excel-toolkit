package cn.allbs.excel.handle;

import cn.allbs.excel.annotation.AutoFilter;
import com.alibaba.excel.write.handler.SheetWriteHandler;
import com.alibaba.excel.write.metadata.holder.WriteSheetHolder;
import com.alibaba.excel.write.metadata.holder.WriteWorkbookHolder;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellRangeAddress;

/**
 * 自动筛选写处理器
 * <p>
 * 在 Sheet 创建后，根据 {@link AutoFilter} 注解配置为表头添加自动筛选功能。
 * 用户可以通过下拉菜单对数据进行筛选和排序。
 * </p>
 *
 * <p>筛选原理：</p>
 * <ul>
 *     <li>使用 Sheet.setAutoFilter(CellRangeAddress) 设置筛选范围</li>
 *     <li>筛选范围指定表头行的起止列</li>
 *     <li>Excel 会自动为范围内的每个表头单元格添加下拉筛选按钮</li>
 * </ul>
 *
 * @author ChenQi
 * @since 2025-11-26
 */
@Slf4j
public class AutoFilterWriteHandler implements SheetWriteHandler {

    /**
     * 筛选范围的起始列索引
     */
    private final int fromColumn;

    /**
     * 筛选范围的结束列索引
     */
    private final int toColumn;

    /**
     * 筛选范围的起始行索引
     */
    private final int fromRow;

    /**
     * 筛选范围的结束行索引
     */
    private final int toRow;

    /**
     * 构造函数（为所有列启用筛选）
     */
    public AutoFilterWriteHandler() {
        this(-1, -1, -1, -1);
    }

    /**
     * 构造函数（指定列范围）
     *
     * @param fromColumn 起始列索引
     * @param toColumn   结束列索引
     */
    public AutoFilterWriteHandler(int fromColumn, int toColumn) {
        this(fromColumn, toColumn, -1, -1);
    }

    /**
     * 构造函数（完整范围）
     *
     * @param fromColumn 起始列索引
     * @param toColumn   结束列索引
     * @param fromRow    起始行索引
     * @param toRow      结束行索引
     */
    public AutoFilterWriteHandler(int fromColumn, int toColumn, int fromRow, int toRow) {
        this.fromColumn = fromColumn;
        this.toColumn = toColumn;
        this.fromRow = fromRow;
        this.toRow = toRow;
    }

    @Override
    public void beforeSheetCreate(WriteWorkbookHolder writeWorkbookHolder, WriteSheetHolder writeSheetHolder) {
        // 不需要处理
    }

    @Override
    public void afterSheetCreate(WriteWorkbookHolder writeWorkbookHolder, WriteSheetHolder writeSheetHolder) {
        Sheet sheet = writeSheetHolder.getSheet();

        // 确定筛选范围
        int actualFromRow = fromRow >= 0 ? fromRow : 0;
        int actualToRow = toRow >= 0 ? toRow : sheet.getLastRowNum();
        int actualFromColumn = fromColumn >= 0 ? fromColumn : 0;
        int actualToColumn = toColumn >= 0 ? toColumn : getLastColumnIndex(sheet);

        // 创建筛选范围
        CellRangeAddress filterRange = new CellRangeAddress(
                actualFromRow, actualToRow, actualFromColumn, actualToColumn
        );

        // 设置自动筛选
        sheet.setAutoFilter(filterRange);

        log.info("自动筛选设置完成: 范围=行[{}-{}],列[{}-{}]",
                actualFromRow, actualToRow, actualFromColumn, actualToColumn);
    }

    /**
     * 获取最后一列的索引
     * <p>
     * 遍历表头行（第0行）获取最大的列索引
     * </p>
     *
     * @param sheet 工作表
     * @return 最后一列的索引
     */
    private int getLastColumnIndex(Sheet sheet) {
        int maxColumn = 0;
        // 遍历前几行获取最大列数
        for (int i = 0; i <= Math.min(5, sheet.getLastRowNum()); i++) {
            var row = sheet.getRow(i);
            if (row != null) {
                maxColumn = Math.max(maxColumn, row.getLastCellNum() - 1);
            }
        }
        return Math.max(maxColumn, 0);
    }
}
