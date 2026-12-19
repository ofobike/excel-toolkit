package cn.allbs.excel.handle;

import cn.allbs.excel.annotation.ExcelLine;
import cn.allbs.excel.kit.Validators;
import cn.allbs.excel.vo.ErrorMessage;
import cn.allbs.excel.vo.FieldError;
import com.alibaba.excel.annotation.ExcelProperty;
import com.alibaba.excel.event.AnalysisEventListener;
import lombok.extern.slf4j.Slf4j;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.metadata.ConstraintDescriptor;
import java.lang.reflect.Field;
import java.util.*;

/**
 * AnalysisEventListener 基类
 * <p>
 * 提供通用的验证逻辑和行号设置，子类只需关注图片处理等差异化逻辑
 * </p>
 *
 * @author ChenQi
 */
@Slf4j
public abstract class ListAnalysisEventListener<T> extends AnalysisEventListener<T> {

    /**
     * 获取 excel 解析的对象列表
     *
     * @return 集合
     */
    public abstract List<T> getList();

    /**
     * 获取异常校验结果
     *
     * @return 集合
     */
    public abstract List<ErrorMessage> getErrors();

    /**
     * 处理数据验证（通用模板方法）
     * <p>
     * 执行 JSR-303 验证，如果有错误则构建 ErrorMessage，否则设置行号并返回 true
     * </p>
     *
     * @param data              数据对象
     * @param lineNum           当前行号
     * @param errorMessageList  错误信息列表
     * @return true 如果验证通过，false 如果有验证错误
     */
    protected boolean processValidation(T data, Long lineNum, List<ErrorMessage> errorMessageList) {
        Set<ConstraintViolation<T>> violations = Validators.validate(data);
        if (!violations.isEmpty()) {
            Set<FieldError> fieldErrorSet = new HashSet<>();
            violations.forEach(violation -> {
                try {
                    String propertyName = violation.getPropertyPath().toString();
                    Field field = data.getClass().getDeclaredField(propertyName);
                    field.setAccessible(true);

                    // 获取字段名称（Excel 列名）
                    String fieldName = Optional.ofNullable(field.getAnnotation(ExcelProperty.class))
                            .map(anno -> anno.value()[0])
                            .orElse(field.getName());

                    // 获取错误消息
                    String message = violation.getMessage();

                    // 获取错误类型（从约束注解中提取）
                    String errorType = extractErrorType(violation);

                    // 获取字段值
                    Object fieldValue = null;
                    try {
                        fieldValue = field.get(data);
                    } catch (Exception e) {
                        log.trace("获取字段值失败: field={}, error={}", field.getName(), e.getMessage());
                    }

                    // 智能拼接完整错误消息：如果消息中已包含字段名，则不重复添加
                    String fullMessage;
                    if (message != null && (message.contains(fieldName) || message.startsWith(fieldName))) {
                        fullMessage = message;
                    } else {
                        fullMessage = "【" + fieldName + "】" + message;
                    }

                    // 构建 FieldError 对象
                    FieldError fieldError = FieldError.builder()
                            .fieldName(fieldName)
                            .propertyName(propertyName)
                            .errorType(errorType)
                            .message(message)
                            .fullMessage(fullMessage)
                            .fieldValue(fieldValue)
                            .build();

                    fieldErrorSet.add(fieldError);
                } catch (Exception e) {
                    log.error("字段解析错误: {}", e.getMessage(), e);
                }
            });
            errorMessageList.add(new ErrorMessage(lineNum, fieldErrorSet));
            return false;
        }

        // 验证通过，设置行号
        setLineNum(data, lineNum);
        return true;
    }

    /**
     * 设置行号字段
     *
     * @param data    数据对象
     * @param lineNum 行号
     */
    protected void setLineNum(T data, Long lineNum) {
        Field[] fields = data.getClass().getDeclaredFields();
        for (Field field : fields) {
            if (field.isAnnotationPresent(ExcelLine.class) && field.getType() == Long.class) {
                try {
                    field.setAccessible(true);
                    field.set(data, lineNum);
                } catch (IllegalAccessException e) {
                    log.error("设置行号失败: {}", e.getMessage(), e);
                }
            }
        }
    }

    /**
     * 从约束违反对象中提取错误类型
     *
     * @param violation 约束违反对象
     * @return 错误类型名称
     */
    protected String extractErrorType(ConstraintViolation<?> violation) {
        try {
            ConstraintDescriptor<?> descriptor = violation.getConstraintDescriptor();
            Class<?> annotationType = descriptor.getAnnotation().annotationType();
            return annotationType.getSimpleName();
        } catch (Exception e) {
            log.debug("无法提取错误类型: {}", e.getMessage());
            return "Unknown";
        }
    }
}
