package cn.allbs.excel.annotation;

import java.lang.annotation.*;

/**
 * 导入模板下载注解
 * <p>
 * 用于在导出 Excel 时生成可供导入使用的模板文件。
 * 模板文件只包含表头和数据验证规则，不包含数据行。
 * </p>
 *
 * <p>使用示例：</p>
 * <pre>
 * // 在 @Sheet 上配置模板下载
 * &#64;Sheet(sheetName = "用户导入模板", clazz = UserDTO.class, importTemplate = true)
 * </pre>
 *
 * @author ChenQi
 * @since 2025-11-26
 */
@Documented
@Target(ElementType.ANNOTATION_TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface ImportTemplate {

    /**
     * 是否启用模板模式
     * <p>
     * true: 只导出表头，不导出数据<br>
     * false: 正常导出（默认）
     * </p>
     *
     * @return 是否启用
     */
    boolean enabled() default true;

    /**
     * 模板说明文字
     * <p>
     * 如果配置了说明，会在表头下方添加一行说明文字
     * </p>
     *
     * @return 说明文字
     */
    String description() default "";

    /**
     * 说明文字所在行（从0开始）
     * <p>
     * 默认在表头下方第1行（索引为1）
     * </p>
     *
     * @return 行索引
     */
    int descriptionRow() default 1;
}
