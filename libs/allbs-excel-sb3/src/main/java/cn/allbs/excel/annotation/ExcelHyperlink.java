package cn.allbs.excel.annotation;

import java.lang.annotation.*;

/**
 * 超链接导出注解
 * <p>
 * 用于在导出 Excel 时为单元格添加超链接。
 * 支持 URL、文件链接、邮箱链接等类型。
 * </p>
 *
 * <p>使用示例：</p>
 * <pre>
 * // URL 超链接
 * &#64;ExcelProperty("官网")
 * &#64;ExcelHyperlink(type = HyperlinkType.URL)
 * private String website;
 *
 * // 邮箱链接
 * &#64;ExcelProperty("邮箱")
 * &#64;ExcelHyperlink(type = HyperlinkType.EMAIL)
 * private String email;
 * </pre>
 *
 * @author ChenQi
 * @since 2025-11-26
 */
@Documented
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
public @interface ExcelHyperlink {

    /**
     * 超链接类型
     * <p>
     * URL: 网页链接<br>
     * FILE: 文件链接<br>
     * EMAIL: 邮箱链接
     * </p>
     *
     * @return 超链接类型
     */
    HyperlinkType type() default HyperlinkType.URL;

    /**
     * 是否启用
     *
     * @return 是否启用
     */
    boolean enabled() default true;

    /**
     * 超链接类型枚举
     */
    enum HyperlinkType {
        /** 网页链接 */
        URL,
        /** 文件链接 */
        FILE,
        /** 邮箱链接 */
        EMAIL
    }
}
