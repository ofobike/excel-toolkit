package cn.allbs.excel.handle;

import cn.allbs.excel.annotation.MultiLevelHeader;
import com.alibaba.excel.annotation.ExcelProperty;
import com.alibaba.excel.write.handler.SheetWriteHandler;
import com.alibaba.excel.write.metadata.holder.WriteSheetHolder;
import com.alibaba.excel.write.metadata.holder.WriteWorkbookHolder;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddress;

import java.lang.reflect.Field;
import java.util.*;

/**
 * 多级表头写处理器
 * <p>
 * 自动检测实体类中的 {@link MultiLevelHeader} 注解，在表头上方添加分组表头行。
 * 支持多层级分组，自动计算合并区域。
 * </p>
 *
 * <p>处理流程：</p>
 * <ol>
 *     <li>扫描实体类字段，收集所有带 {@link MultiLevelHeader} 注解的字段</li>
 *     <li>按层级分组，计算每个分组的起止列位置</li>
 *     <li>在 Sheet 创建后，插入分组表头行并合并单元格</li>
 * </ol>
 *
 * @author ChenQi
 * @since 2025-11-26
 */
@Slf4j
public class MultiLevelHeaderWriteHandler implements SheetWriteHandler {

    /**
     * 数据类型
     */
    private final Class<?> dataClass;

    /**
     * 分组信息缓存
     * key: 层级
     * value: 该层级的分组列表（按列顺序排列）
     */
    private final Map<Integer, List<GroupInfo>> levelGroupMap = new TreeMap<>();

    /**
     * 最大层级数
     */
    private int maxLevel = 0;

    /**
     * 构造函数
     *
     * @param dataClass 数据类型（实体类）
     */
    public MultiLevelHeaderWriteHandler(Class<?> dataClass) {
        this.dataClass = dataClass;
        initGroupInfo();
    }

    /**
     * 初始化分组信息
     * <p>
     * 扫描实体类的所有字段，收集 {@link MultiLevelHeader} 注解信息，
     * 按层级分组并计算每个分组的列范围。
     * </p>
     */
    private void initGroupInfo() {
        if (dataClass == null) {
            return;
        }

        // 收集字段的列索引和分组信息
        // key: group名称 -> 该分组包含的列索引列表
        Map<String, GroupBuilder> groupBuilderMap = new LinkedHashMap<>();
        // 记录每个 group 对应的 level
        Map<String, Integer> groupLevelMap = new HashMap<>();

        Field[] fields = dataClass.getDeclaredFields();
        int columnIndex = 0;

        for (Field field : fields) {
            ExcelProperty excelProperty = field.getAnnotation(ExcelProperty.class);
            MultiLevelHeader multiLevelHeader = field.getAnnotation(MultiLevelHeader.class);

            if (excelProperty == null) {
                continue;
            }

            // 获取实际列索引
            int index = excelProperty.index() >= 0 ? excelProperty.index() : columnIndex;

            if (multiLevelHeader != null) {
                String group = multiLevelHeader.group();
                int level = multiLevelHeader.level();

                // 更新最大层级
                maxLevel = Math.max(maxLevel, level);

                // 获取或创建分组构建器
                GroupBuilder builder = groupBuilderMap.computeIfAbsent(group, k -> new GroupBuilder());
                builder.addColumnIndex(index);
                builder.setLevel(level);

                groupLevelMap.put(group, level);

                log.debug("字段 {} 归入分组 '{}', 层级={}, 列索引={}",
                        field.getName(), group, level, index);
            }

            // 更新列索引
            columnIndex = Math.max(columnIndex, index + 1);
        }

        // 将分组信息按层级组织
        for (Map.Entry<String, GroupBuilder> entry : groupBuilderMap.entrySet()) {
            String groupName = entry.getKey();
            GroupBuilder builder = entry.getValue();
            int level = builder.getLevel();

            GroupInfo groupInfo = new GroupInfo();
            groupInfo.groupName = groupName;
            groupInfo.startColumn = builder.getMinColumn();
            groupInfo.endColumn = builder.getMaxColumn();

            levelGroupMap.computeIfAbsent(level, k -> new ArrayList<>()).add(groupInfo);
        }

        log.info("多级表头初始化完成: 数据类={}, 最大层级={}, 分组数={}",
                dataClass.getSimpleName(), maxLevel, groupBuilderMap.size());
    }

    @Override
    public void beforeSheetCreate(WriteWorkbookHolder writeWorkbookHolder, WriteSheetHolder writeSheetHolder) {
        // 不需要处理
    }

    @Override
    public void afterSheetCreate(WriteWorkbookHolder writeWorkbookHolder, WriteSheetHolder writeSheetHolder) {
        if (maxLevel == 0 || levelGroupMap.isEmpty()) {
            log.debug("没有多级表头配置，跳过处理");
            return;
        }

        Sheet sheet = writeSheetHolder.getSheet();
        Row headerRow = sheet.getRow(0);

        if (headerRow == null) {
            log.warn("表头行不存在，跳过多级表头处理");
            return;
        }

        // 获取表头行数（EasyExcel 默认表头在第0行）
        // 需要在表头上方插入分组行，所以先移动现有行
        int rowsToInsert = maxLevel;

        log.info("开始创建多级表头: 需要插入{}行分组表头", rowsToInsert);

        // 从最大层级开始向下插入（先插入最高层级）
        for (int level = maxLevel; level >= 1; level--) {
            List<GroupInfo> groups = levelGroupMap.get(level);
            if (groups == null) {
                continue;
            }

            // 在第0行插入新行（表头上方）
            sheet.shiftRows(0, sheet.getLastRowNum(), 1, true, false);
            Row groupRow = sheet.createRow(0);

            // 设置分组表头
            for (GroupInfo group : groups) {
                // 设置分组名称（写在起始列）
                Cell cell = groupRow.createCell(group.startColumn);
                cell.setCellValue(group.groupName);

                // 设置单元格样式
                CellStyle style = sheet.getWorkbook().createCellStyle();
                Font font = sheet.getWorkbook().createFont();
                font.setBold(true);
                style.setFont(font);
                style.setAlignment(HorizontalAlignment.CENTER);
                style.setVerticalAlignment(VerticalAlignment.CENTER);
                cell.setCellStyle(style);

                // 合并单元格（如果分组包含多列）
                if (group.startColumn != group.endColumn) {
                    CellRangeAddress mergeRegion = new CellRangeAddress(
                            0, 0, group.startColumn, group.endColumn
                    );
                    sheet.addMergedRegion(mergeRegion);
                    log.debug("合并分组 '{}': 列{}-{}", group.groupName, group.startColumn, group.endColumn);
                }

                log.debug("创建分组表头: level={}, group={}, 列{}-{}",
                        level, group.groupName, group.startColumn, group.endColumn);
            }
        }

        log.info("多级表头创建完成: 共{}个层级, {}个分组",
                maxLevel, levelGroupMap.values().stream().mapToInt(List::size).sum());
    }

    /**
     * 分组信息
     */
    private static class GroupInfo {
        /** 分组名称 */
        String groupName;
        /** 起始列索引 */
        int startColumn;
        /** 结束列索引 */
        int endColumn;
    }

    /**
     * 分组构建器（用于收集列索引）
     */
    private static class GroupBuilder {
        private int level = 1;
        private final List<Integer> columnIndexes = new ArrayList<>();

        void addColumnIndex(int index) {
            columnIndexes.add(index);
        }

        void setLevel(int level) {
            this.level = level;
        }

        int getLevel() {
            return level;
        }

        int getMinColumn() {
            return columnIndexes.stream().min(Integer::compareTo).orElse(0);
        }

        int getMaxColumn() {
            return columnIndexes.stream().max(Integer::compareTo).orElse(0);
        }
    }
}
