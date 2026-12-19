package cn.allbs.excel.annotation;

import java.lang.annotation.*;

/**
 * 自动筛选注解
 * <p>
 * 用于在导出 Excel 时为表头添加自动筛选功能，
 * 用户可以通过下拉菜单对数据进行筛选和排序。
 * </p>
 *
 * <p>使用示例：</p>
 * <pre>
 * // 为所有列启用筛选
 * &#64;AutoFilter
 *
 * // 指定筛选范围（从第1列到第5列）
 * &#64;AutoFilter(fromColumn = 0, toColumn = 4)
 *
 * // 在 Sheet 级别配置
 * &#64;Sheet(sheetName = "用户列表")
 * &#64;AutoFilter
 * public List&lt;UserDTO&gt; exportUsers() { ... }
 * </pre>
 *
 * @author ChenQi
 * @since 2025-11-26
 */
@Documented
@Target({ElementType.FIELD, ElementType.METHOD, ElementType.ANNOTATION_TYPE})
@Retention(RetentionPolicy.RUNTIME)
public @interface AutoFilter {

    /**
     * 筛选范围的起始列索引（从0开始）
     * <p>
     * 默认 -1 表示从第1列开始
     * </p>
     *
     * @return 起始列索引
     */
    int fromColumn() default -1;

    /**
     * 筛选范围的结束列索引（从0开始）
     * <p>
     * 默认 -1 表示到最后1列
     * </p>
     *
     * @return 结束列索引
     */
    int toColumn() default -1;

    /**
     * 筛选范围的起始行索引（从0开始）
     * <p>
     * 默认 -1 表示从第1行（表头行）开始
     * </p>
     *
     * @return 起始行索引
     */
    int fromRow() default -1;

    /**
     * 筛选范围的结束行索引（从0开始）
     * <p>
     * 默认 -1 表示到最后一行
     * </p>
     *
     * @return 结束行索引
     */
    int toRow() default -1;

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
