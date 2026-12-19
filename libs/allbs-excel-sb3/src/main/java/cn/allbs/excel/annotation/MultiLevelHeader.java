package cn.allbs.excel.annotation;

import java.lang.annotation.*;

/**
 * 多级表头注解
 * <p>
 * 用于在实体类或字段上定义多级表头结构，支持分组表头显示。
 * 例如：将"订单号"、"金额"归类到"订单信息"分组下。
 * </p>
 *
 * <p>使用示例：</p>
 * <pre>
 * &#64;ExcelProperty("订单号")
 * &#64;MultiLevelHeader(group = "订单信息", level = 1)
 * private String orderNo;
 *
 * &#64;ExcelProperty("金额")
 * &#64;MultiLevelHeader(group = "订单信息", level = 1)
 * private BigDecimal amount;
 *
 * &#64;ExcelProperty("商品名称")
 * &#64;MultiLevelHeader(group = "商品信息", level = 1)
 * private String productName;
 * </pre>
 *
 * <p>导出效果：</p>
 * <pre>
 * | 订单信息       | 商品信息   |
 * | 订单号 | 金额  | 商品名称   |
 * |--------|-------|------------|
 * | 001    | 100   | 手机       |
 * </pre>
 *
 * @author ChenQi
 * @since 2025-11-26
 */
@Documented
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
public @interface MultiLevelHeader {

    /**
     * 分组名称（上级表头名称）
     * <p>
     * 多个字段设置相同的 group 会被归入同一个分组
     * </p>
     *
     * @return 分组名称
     */
    String group();

    /**
     * 表头层级（从1开始）
     * <p>
     * 1 = 一级分组表头（紧挨着数据表头上方）<br>
     * 2 = 二级分组表头（在一级表头上方）<br>
     * 以此类推
     * </p>
     *
     * @return 层级
     */
    int level() default 1;

    /**
     * 分组在表头中的起始列名（可选）
     * <p>
     * 如果不指定，将自动根据同组字段的位置计算
     * </p>
     *
     * @return 起始列名
     */
    String startColumn() default "";

    /**
     * 分组在表头中的结束列名（可选）
     * <p>
     * 如果不指定，将自动根据同组字段的位置计算
     * </p>
     *
     * @return 结束列名
     */
    String endColumn() default "";
}
