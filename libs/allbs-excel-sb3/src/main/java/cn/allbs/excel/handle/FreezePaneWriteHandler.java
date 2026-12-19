package cn.allbs.excel.handle;

import cn.allbs.excel.annotation.FreezePane;
import com.alibaba.excel.write.handler.SheetWriteHandler;
import com.alibaba.excel.write.metadata.holder.WriteSheetHolder;
import com.alibaba.excel.write.metadata.holder.WriteWorkbookHolder;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.Sheet;

/**
 * 冻结窗格写处理器
 * <p>
 * 在 Sheet 创建后，根据 {@link FreezePane} 注解配置设置冻结窗格。
 * 冻结窗格可以使用户在滚动时始终看到表头行和关键列。
 * </p>
 *
 * <p>冻结原理：</p>
 * <ul>
 *     <li>freezePane(rowSplit, colSplit) 中的参数表示"分割线"的位置</li>
 *     <li>rowSplit=2 表示在第2行下方分割，前2行被冻结</li>
 *     <li>colSplit=1 表示在第1列右侧分割，第1列被冻结</li>
 * </ul>
 *
 * @author ChenQi
 * @since 2025-11-26
 */
@Slf4j
public class FreezePaneWriteHandler implements SheetWriteHandler {

    /**
     * 冻结的行数
     */
    private final int rows;

    /**
     * 冻结的列数
     */
    private final int cols;

    /**
     * 构造函数
     *
     * @param rows 冻结行数
     * @param cols 冻结列数
     */
    public FreezePaneWriteHandler(int rows, int cols) {
        this.rows = rows;
        this.cols = cols;
    }

    @Override
    public void beforeSheetCreate(WriteWorkbookHolder writeWorkbookHolder, WriteSheetHolder writeSheetHolder) {
        // 不需要处理
    }

    @Override
    public void afterSheetCreate(WriteWorkbookHolder writeWorkbookHolder, WriteSheetHolder writeSheetHolder) {
        if (rows <= 0 && cols <= 0) {
            log.debug("冻结行数和列数都为0，跳过冻结窗格设置");
            return;
        }

        Sheet sheet = writeSheetHolder.getSheet();

        // 设置冻结窗格
        // freezePane(rowSplit, colSplit, topRow, leftColumn)
        // rowSplit: 垂直分割位置（冻结的行数）
        // colSplit: 水平分割位置（冻结的列数）
        // topRow: 滚动后可见的第一行（可选，默认是 rowSplit）
        // leftColumn: 滚动后可见的第一列（可选，默认是 colSplit）
        sheet.createFreezePane(cols, rows);

        log.info("冻结窗格设置完成: 冻结{}行{}列", rows, cols);
    }
}
