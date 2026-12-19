package cn.allbs.excel.handle;

import cn.allbs.excel.annotation.ExcelImage;
import cn.allbs.excel.config.ExcelConfigProperties;
import cn.allbs.excel.annotation.ExportExcel;
import cn.allbs.excel.enhance.WriterBuilderEnhancer;
import cn.allbs.excel.kit.ExcelException;
import com.alibaba.excel.EasyExcel;
import com.alibaba.excel.ExcelWriter;
import com.alibaba.excel.converters.Converter;
import com.alibaba.excel.write.metadata.WriteSheet;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.CollectionUtils;

import jakarta.servlet.http.HttpServletResponse;
import java.lang.reflect.Field;
import java.util.List;

/**
 * 功能:
 *
 * @author ChenQi
 * @version 1.0
 * @since 2021/3/29
 */
@Slf4j
public class SingleSheetWriteHandler extends AbstractSheetWriteHandler {
    public SingleSheetWriteHandler(ExcelConfigProperties configProperties,
                                   ObjectProvider<List<Converter<?>>> converterProvider, WriterBuilderEnhancer excelWriterBuilderEnhance) {
        super(configProperties, converterProvider, excelWriterBuilderEnhance);
    }

    /**
     * obj 是List 且（list为空 或 list中的元素不是List）才返回true
     * 支持空List导出只有表头的Excel
     *
     * @param obj 返回对象
     * @return boolean
     */
    @Override
    public boolean support(Object obj) {
        if (obj instanceof List) {
            List<?> objList = (List<?>) obj;
            boolean isEmpty = objList.isEmpty();
            boolean firstIsList = !isEmpty && (objList.get(0) instanceof List);
            boolean result = isEmpty || !firstIsList;
            log.debug("[SingleSheetWriteHandler] support 判定 -> objClass: {}, isEmpty: {}, firstIsList: {}, result: {}",
                    obj != null ? obj.getClass().getName() : "null", isEmpty, firstIsList, result);
            // 支持空List或者非嵌套List
            return result;
        } else {
            throw new ExcelException("@ResponseExcel 返回值必须为List类型");
        }
    }

    /**
     * 单 sheet 导出核心实现
     * <p>
     * 调用链大致为：{@code ExportExcelReturnValueHandler -> AbstractSheetWriteHandler.export -> SingleSheetWriteHandler.write}
     * 这里负责根据返回值和注解信息，构建单个 {@link WriteSheet}，并将数据写入 / 填充到该 sheet 中。
     *
     * <ul>
     *     <li>obj：Controller 返回的对象，已在 {@link #support(Object)} 中保证为单层 List（或空 List）。</li>
     *     <li>response：HTTP 响应，用于输出 Excel 二进制流。</li>
     *     <li>responseExcel：方法上的 {@link ExportExcel} 注解，包含 sheet 配置、模板、是否 fill 等信息。</li>
     * </ul>
     */
    @Override
    public void write(Object obj, HttpServletResponse response, ExportExcel responseExcel) {
        log.info("====== 开始单 Sheet 导出 ======");
        List<?> eleList = (List<?>) obj;
        ExcelWriter excelWriter = getExcelWriter(response, responseExcel);

        WriteSheet sheet;
        int totalRows = eleList != null ? eleList.size() : 0;
        Class<?> dataClass = null;

        if (CollectionUtils.isEmpty(eleList)) {
            log.debug("数据为空，从注解获取数据类型");
            // 空数据时，尝试从注解中获取数据类型
            dataClass = responseExcel.sheets()[0].clazz();
            if (dataClass != Void.class) {
                // 如果指定了数据类型，使用该类型生成表头
                sheet = this.sheet(responseExcel.sheets()[0], dataClass, responseExcel.template(),
                        responseExcel.headGenerator(), responseExcel.onlyExcelProperty(), responseExcel.autoMerge(), totalRows);
            } else {
                // 未指定数据类型，只创建空sheet（无表头）
                sheet = EasyExcel.writerSheet(responseExcel.sheets()[0].sheetName()).build();
            }
        } else {
            // 有数据时，从第一个元素获取类型
            dataClass = eleList.get(0).getClass();
            sheet = this.sheet(responseExcel.sheets()[0], dataClass, responseExcel.template(),
                    responseExcel.headGenerator(), responseExcel.onlyExcelProperty(), responseExcel.autoMerge(), totalRows);
        }

        log.debug("数据类型: {}, 数据行数: {}, Sheet名称: {}",
                dataClass != null ? dataClass.getSimpleName() : "null",
                totalRows,
                responseExcel.sheets()[0].sheetName());

        // 自动注册图片处理器（如果数据类有@ExcelImage注解的字段）
        if (dataClass != null && hasImageFields(dataClass)) {
            ImageWriteHandler imageHandler = new ImageWriteHandler(dataClass);
            // 使用WriteSheet的registerWriteHandler方法注册
            sheet.setCustomWriteHandlerList(java.util.Collections.singletonList(imageHandler));
            log.debug("已注册图片处理器: dataClass={}", dataClass.getSimpleName());
        }

        // 填充 sheet
        if (responseExcel.fill()) {
            log.debug("使用填充模式写入数据");
            excelWriter.fill(eleList, sheet);
        } else {
            // 写入sheet
            log.debug("使用普通模式写入数据");
            excelWriter.write(eleList, sheet);
        }
        excelWriter.finish();
        log.info("单 Sheet 导出完成，共{}行数据", totalRows);
    }

    /**
     * 检查数据类是否包含图片字段
     */
    private boolean hasImageFields(Class<?> clazz) {
        if (clazz == null) {
            return false;
        }

        for (Field field : clazz.getDeclaredFields()) {
            if (field.isAnnotationPresent(ExcelImage.class)) {
                return true;
            }
        }

        return false;
    }
}
