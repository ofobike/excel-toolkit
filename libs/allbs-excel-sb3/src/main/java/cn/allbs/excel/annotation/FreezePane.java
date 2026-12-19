package cn.allbs.excel.annotation;

import java.lang.annotation.*;

/**
 * 冻结窗格注解
 * <p>
 * 用于在导出 Excel 时设置冻结窗格，固定表头行和/或首列，
 * 使用户在滚动时始终能看到表头和关键列。
 * </p>
 *
 * <p>使用示例：</p>
 * <pre>
 * // 冻结前2行（表头）
 * &#64;FreezePane(rows = 2)
 *
 * // 冻结前1列
 * &#64;FreezePane(cols = 1)
 *
 * // 冻结前2行和前1列
 * &#64;FreezePane(rows = 2, cols = 1)
 * </pre>
 *
 * <p>可放置位置：</p>
 * <ul>
 *     <li>方法级别：配合 {@link ExportExcel} 使用</li>
 *     <li>字段级别：配合 {@link Sheet} 使用</li>
 * </ul>
 *
 * @author ChenQi
 * @since 2025-11-26
 */
@Documented
@Target({ElementType.FIELD, ElementType.METHOD, ElementType.ANNOTATION_TYPE})
@Retention(RetentionPolicy.RUNTIME)
public @interface FreezePane {

    /**
     * 冻结的行数（从第1行开始计数）
     * <p>
     * 例如 rows=2 表示冻结前2行，滚动时前2行始终可见
     * </p>
     *
     * @return 冻结行数
     */
    int rows() default 0;

    /**
     * 冻结的列数（从第1列开始计数）
     * <p>
     * 例如 cols=1 表示冻结第1列，滚动时第1列始终可见
     * </p>
     *
     * @return 冻结列数
     */
    int cols() default 0;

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
