package cn.allbs.excel.aop;

import cn.allbs.excel.annotation.ExcelChart;
import cn.allbs.excel.annotation.ExportExcel;
import cn.allbs.excel.annotation.ExportProgress;
import cn.allbs.excel.annotation.SheetWriteHandler;
import cn.allbs.excel.constant.ExcelConstants;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.MethodParameter;
import org.springframework.util.Assert;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.method.support.HandlerMethodReturnValueHandler;
import org.springframework.web.method.support.ModelAndViewContainer;

import jakarta.servlet.http.HttpServletResponse;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 功能:
 *
 * @author ChenQi
 * @version 1.0
 * @since 2021/3/29
 */
@Slf4j
@RequiredArgsConstructor
public class ExportExcelReturnValueHandler implements HandlerMethodReturnValueHandler {
    private final List<SheetWriteHandler> sheetWriteHandlerList;

    /**
     * 导出进度注解的请求属性 Key
     */
    public static final String EXPORT_PROGRESS_KEY = ExcelConstants.REQUEST_ATTR_EXPORT_PROGRESS;


    /**
     * 只处理@ExportExcel 声明的方法
     *
     * @param parameter 方法签名
     * @return 是否处理
     */
    @Override
    public boolean supportsReturnType(MethodParameter parameter) {
        return parameter.getMethodAnnotation(ExportExcel.class) != null;
    }
    /**
     * 处理带有 @ExportExcel 注解的方法返回值,将数据导出为 Excel 文件
     *
     * @param object 方法返回的数据对象
     * @param parameter 方法参数元数据
     * @param mavContainer ModelAndView 容器
     * @param nativeWebRequest 原生 Web 请求对象
     */
    public void handleReturnValue(Object object,
                                  MethodParameter parameter,
                                  ModelAndViewContainer mavContainer,
                                  NativeWebRequest nativeWebRequest) {

        log.info("====== 开始处理 Excel 导出 ======");
        log.debug("Method: {}.{}", parameter.getContainingClass().getSimpleName(), parameter.getMethod().getName());
        log.debug("Return object type: {}", object != null ? object.getClass().getSimpleName() : "null");

        // ============================================
        // 1. 校验注解是否存在
        // ============================================
        log.debug("步骤1: 开始校验注解和响应对象");

        // 获取 HttpServletResponse 对象,用于后续写入 Excel 数据流
        HttpServletResponse response = nativeWebRequest.getNativeResponse(HttpServletResponse.class);
        if (response == null) {
            log.error("HttpServletResponse 为 null,无法继续处理 Excel 导出");
            Assert.state(false, "No HttpServletResponse");
        }
        log.debug("HttpServletResponse 获取成功");

        // 获取方法上的 @ExportExcel 注解,该注解包含 Excel 导出的配置信息
        ExportExcel responseExcel = parameter.getMethodAnnotation(ExportExcel.class);
        if (responseExcel == null) {
            log.error("方法 {}.{} 缺少 @ExportExcel 注解",
                    parameter.getContainingClass().getSimpleName(),
                    parameter.getMethod().getName());
            Assert.state(false, "No @ResponseExcel");
        }
        log.info("@ExportExcel 注解获取成功: name={}, sheets={}",
                responseExcel.name(), responseExcel.sheets().length);

        // 标记请求已被处理,阻止 Spring MVC 继续进行视图解析
        mavContainer.setRequestHandled(true);
        log.debug("请求已标记为已处理,跳过视图解析");

        // ============================================
        // 2. 处理导出进度配置
        // ============================================
        log.debug("步骤2: 开始处理导出进度配置");

        // 获取 @ExportProgress 注解,用于配置大数据量导出时的进度跟踪功能
        ExportProgress exportProgress = parameter.getMethodAnnotation(ExportProgress.class);
        RequestAttributes requestAttributes = RequestContextHolder.getRequestAttributes();

        if (requestAttributes == null) {
            log.warn("RequestAttributes 为 null,无法保存导出进度配置");
        }

        // 如果启用了进度跟踪功能,将配置保存到请求属性中供后续使用
        if (exportProgress != null && exportProgress.enabled() && requestAttributes != null) {
            requestAttributes.setAttribute(EXPORT_PROGRESS_KEY, exportProgress, RequestAttributes.SCOPE_REQUEST);
        } else if (exportProgress != null && !exportProgress.enabled()) {
            log.debug("@ExportProgress 注解存在但未启用");
        } else {
            log.debug("未配置 @ExportProgress 注解,跳过进度跟踪");
        }

        // ============================================
        // 3. 处理图表配置(支持单图表和多图表)
        // ============================================
        log.debug("步骤3: 开始处理图表配置");

        if (requestAttributes != null) {
            // 用于存储所有图表配置的列表
            List<ExcelChart> chartList = new ArrayList<>();

            // 3.1 处理单个图表配置
            log.debug("步骤3.1: 检查单图表配置");
            if (responseExcel.chart() != null && responseExcel.chart().enabled()) {
                chartList.add(responseExcel.chart());
                log.info("单图表配置已添加: title={}, type={}, xAxis={}, yAxis={}, position=({},{})",
                        responseExcel.chart().title(),
                        responseExcel.chart().type(),
                        responseExcel.chart().xAxisField(),
                        Arrays.toString(responseExcel.chart().yAxisFields()),
                        responseExcel.chart().endRow(),
                        responseExcel.chart().endColumn());
            } else if (responseExcel.chart() != null && !responseExcel.chart().enabled()) {
                log.debug("单图表配置存在但未启用");
            } else {
                log.debug("未配置单图表");
            }

            // 3.2 处理多图表配置
            log.debug("步骤3.2: 检查多图表配置");
            if (responseExcel.charts() != null && responseExcel.charts().length > 0) {
                log.info("发现多图表配置,共 {} 个图表定义", responseExcel.charts().length);
                int enabledCount = 0;
                for (int i = 0; i < responseExcel.charts().length; i++) {
                    ExcelChart chart = responseExcel.charts()[i];
                    if (chart != null && chart.enabled()) {
                        chartList.add(chart);
                        enabledCount++;
                        log.info("多图表配置已添加 [{}]: title={}, type={}, xAxis={}, yAxis={}, position=({},{})",
                                i, chart.title(), chart.type(), chart.xAxisField(),
                                Arrays.toString(chart.yAxisFields()),
                                chart.endRow(), chart.endColumn());
                    } else if (chart != null && !chart.enabled()) {
                        log.debug("图表 [{}] 配置存在但未启用", i);
                    } else {
                        log.warn("图表 [{}] 配置为 null,已跳过", i);
                    }
                }
                log.info("多图表处理完成: 定义 {} 个,已启用 {} 个", responseExcel.charts().length, enabledCount);
            } else {
                log.debug("未配置多图表");
            }

            // 3.3 将图表配置保存到请求属性中
            if (!chartList.isEmpty()) {
                requestAttributes.setAttribute(ExcelConstants.REQUEST_ATTR_EXPORT_CHARTS, chartList, RequestAttributes.SCOPE_REQUEST);
                log.info("图表配置已保存到请求属性: 共 {} 个图表", chartList.size());

                // 打印详细的图表汇总信息
                if (log.isDebugEnabled()) {
                    for (int i = 0; i < chartList.size(); i++) {
                        ExcelChart chart = chartList.get(i);
                        log.debug("图表汇总 [{}]: title='{}', type={}, dataRange={}行",
                                i, chart.title(), chart.type(), chart.endRow() - chart.endColumn() + 1);
                    }
                }
            } else {
                log.info("未配置任何启用的图表");
            }
        } else {
            log.warn("RequestAttributes 为 null,无法保存图表配置");
        }

        // ============================================
        // 4. 执行实际的 Excel 导出操作
        // ============================================
        log.info("步骤4: 开始查找并执行 Excel 导出处理器");
        log.debug("可用的处理器数量: {}", sheetWriteHandlerList.size());

        if (sheetWriteHandlerList.isEmpty()) {
            log.error("没有注册任何 SheetWriteHandler,无法处理 Excel 导出");
            throw new IllegalStateException("No SheetWriteHandler registered");
        }

        // 从已注册的处理器列表中查找支持当前数据对象的处理器,并执行导出
        boolean handlerFound = false;
        Class<?> returnType = (object != null ? object.getClass() : null);
        log.debug("开始根据返回值类型选择处理器, 返回值类型: {}", returnType != null ? returnType.getName() : "null");

        for (int i = 0; i < sheetWriteHandlerList.size(); i++) {
            var handler = sheetWriteHandlerList.get(i);
            String handlerName = handler.getClass().getSimpleName();
            log.debug("检查处理器 [{}]: {}", i, handlerName);
            boolean support;
            try {
                support = handler.support(object);
            } catch (Exception e) {
                log.error("处理器 [{}] 在执行 support 时抛出异常, 将忽略该处理器。异常信息: {}", handlerName, e.getMessage(), e);
                continue;
            }

            log.debug("处理器 [{}] support(object) 结果: {}", handlerName, support);

            if (support) {
                handlerFound = true;
                log.info("选择处理器: {}", handlerName);

                try {
                    log.info("开始执行 Excel 导出...");
                    long startTime = System.currentTimeMillis();

                    handler.export(object, response, responseExcel);

                    long endTime = System.currentTimeMillis();
                    log.info("Excel 导出成功完成,耗时: {} ms", endTime - startTime);
                } catch (Exception e) {
                    log.error("Excel 导出失败: {}", e.getMessage(), e);
                    throw e;
                }
                break;
            }
        }

        if (!handlerFound) {
            log.error("未找到支持该数据类型的处理器: {}", object != null ? object.getClass().getName() : "null");
            throw new IllegalStateException("No suitable SheetWriteHandler found for object type: " +
                    (object != null ? object.getClass().getName() : "null"));
        }

        log.info("====== Excel 导出处理完成 ======");
    }
}
