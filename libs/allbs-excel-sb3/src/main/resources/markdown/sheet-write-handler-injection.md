# Spring 集合注入解读：SheetWriteHandler 是怎么进来的

## 核心结论
- Spring 启动时会先创建容器里所有 `SheetWriteHandler` 类型的 Bean。
- 创建 `ExportExcelReturnValueHandler` Bean 时，构造参数写成 `List<SheetWriteHandler>`，Spring 会把上一步找到的所有实现类打包成一个已排序的 List 传进来。
- 因为使用了构造器注入，`sheetWriteHandlerList` 字段在对象出生时就已经装满了这些实现类。

## 关键代码定位
- 配置类：`cn.allbs.excel.ExcelHandlerConfiguration`
  - `@Bean responseExcelReturnValueHandler(List<SheetWriteHandler> sheetWriteHandlerList)`
  - 返回：`new ExportExcelReturnValueHandler(sheetWriteHandlerList)`
- 处理类：`cn.allbs.excel.aop.ExportExcelReturnValueHandler`
  - 字段：`private final List<SheetWriteHandler> sheetWriteHandlerList;`
  - `@RequiredArgsConstructor` 自动生成匹配的构造器。

## Spring 是怎么做的（时间线）
1. **确定扫描范围**：`@SpringBootApplication` 默认扫描启动类所在包及子包（可用 `@ComponentScan` 自定义）。
2. **扫描候选 Bean**：找出带 `@Component` 及派生注解的类，以及 `@Configuration` 里标了 `@Bean` 的方法，登记为 BeanDefinition（“员工档案”）。
3. **实例化 Bean**：根据 BeanDefinition `new` 出对象；`@Bean` 方法则是调用方法返回对象。
4. **依赖注入 & 初始化**：按类型注入构造参数/字段/Setter；执行 `@PostConstruct`、`InitializingBean` 等回调。
5. **注册进容器**：默认单例 Bean 入驻容器，供后续依赖引用。
6. **集合注入发生点**：当创建 `ExportExcelReturnValueHandler` 时，Spring 看到参数是 `List<SheetWriteHandler>`，就从容器里拿出所有此类型 Bean，按 `@Order`/`Ordered` 排序组成 List，传入构造器。

## 形象比喻
- 所有 `SheetWriteHandler` 实现类 = “导出专家”员工。
- Spring 容器 = 人事部/行政部，负责招人、登记。
- `ExportExcelReturnValueHandler` = 调度员上岗时说：“给我一份所有导出专家的名单（List<SheetWriteHandler>）。”
- Spring 把已登记的导出专家按顺序打包成 List，交给调度员，所以字段一开始就有完整名单。

## 条件/顺序说明
- `@ConditionalOnMissingBean`：容器里没同类/同名 Bean 时才注册（可被业务自定义 Bean 覆盖）。
- `@ConditionalOnBean`：只有存在指定 Bean 时才注册。
- `@Order`/`Ordered`：只影响同类型集合注入时的排序，不影响是否注册。

## 自己扩展一个 Handler 的验证方法
1. 新增实现类，标注 `@Component` 并加 `@Order(x)`（或在配置里 `@Bean` 返回）。
2. 启动后触发导出，在 `ExportExcelReturnValueHandler` 打印 `sheetWriteHandlerList`，会看到你的类已经出现在列表里。

