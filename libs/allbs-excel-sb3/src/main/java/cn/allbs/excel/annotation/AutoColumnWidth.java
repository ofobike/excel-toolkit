package cn.allbs.excel.annotation;

import java.lang.annotation.*;

/**
 * 列宽自适应注解
 * <p>
 * 用于在导出 Excel 时自动调整列宽，使其适应内容长度。
 * 支持设置最小列宽和最大列宽，防止列宽过小或过大。
 * </p>
 *
 * <p>使用示例：</p>
 * <pre>
 * // 默认自适应（所有列）
 * &#64;AutoColumnWidth
 *
 * // 设置最小和最大列宽
 * &#64;AutoColumnWidth(minWidth = 10, maxWidth = 50)
 *
 * // 只对特定字段生效
 * &#64;ExcelProperty("用户名")
 * &#64;AutoColumnWidth
 * private String username;
 * </pre>
 *
 * @author ChenQi
 * @since 2025-11-26
 */
@Documented
@Target({ElementType.FIELD, ElementType.METHOD, ElementType.ANNOTATION_TYPE})
@Retention(RetentionPolicy.RUNTIME)
public @interface AutoColumnWidth {

    /**
     * 最小列宽（字符数）
     * <p>
     * 列宽不会小于此值，防止列太窄
     * </p>
     *
     * @return 最小列宽
     */
    int minWidth() default 8;

    /**
     * 最大列宽（字符数）
     * <p>
     * 列宽不会超过此值，防止列太宽
     * </p>
     *
     * @return 最大列宽
     */
    int maxWidth() default 50;

    /**
     * 是否包含表头行计算列宽
     * <p>
     * true: 同时考虑表头和数据内容<br>
     * false: 只考虑数据内容
     * </p>
     *
     * @return 是否包含表头
     */
    boolean includeHeader() default true;

    /**
     * 是否启用
     * <p>
     * 设为 false 时忽略此注解
     * </p>
     *
     * @return 是否启用
     */
    boolean enabled() default true;
}
