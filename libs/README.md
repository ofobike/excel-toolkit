# libs — allbs-excel Spring Boot 3 / Jakarta 适配版

## 背景

项目原来依赖 `cn.allbs:allbs-excel:3.3.0-javax`（Spring Boot 2 / `javax.servlet` / `javax.validation`）。
升级到 Spring Boot 3 后，`javax.*` 不再可用，而 allbs-excel 官方最新发布版本（GitHub / Maven Central 的 3.2.0，以及 3.3.0-javax）仍然基于 `javax` 命名空间，
没有可直接使用的 Jakarta / Spring Boot 3 正式版本。为了在不改写 11 个功能模块（基础导出、高级导出、图表、嵌套导出、导入、嵌套导入、字典、图片、异步导入、预览、进度）和现有接口路径的前提下完成升级，
这里采用**自行适配**的方案：把 allbs-excel 3.3.0 源码改造为 Jakarta 版本，版本号记为 `3.3.1-SB3`。

## 目录说明

| 路径 | 说明 |
| --- | --- |
| `libs/allbs-excel-sb3/` | 适配后的 allbs-excel 源码（`cn.allbs.excel` 全部 126 个源文件 + 资源 + pom） |
| `libs/maven-repo/` | 由源码重新打好的构件（`allbs-excel-3.3.1-SB3.jar` / `.pom`），作为本地 file 仓库被主工程 `pom.xml` 引用 |

主工程 `pom.xml` 通过以下配置从仓库内解析构件，因此 `mvn clean package` / `mvn spring-boot:run` 不依赖本机 `~/.m2` 里是否提前安装过该构件：

```xml
<repositories>
    <repository>
        <id>vendored-libs</id>
        <url>file:///${project.basedir}/libs/maven-repo</url>
    </repository>
</repositories>
```

## 相对 allbs-excel 3.3.0 的适配改动

1. `javax.servlet.*`、`javax.validation.*`、`javax.annotation.*` 替换为对应的 `jakarta.*`（`javax.imageio.*` 属于 JDK 标准库，保持不变）。
2. Spring Boot 自动配置注册方式从 `META-INF/spring.factories` 迁移为 `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`，
   自动配置类改为 `@AutoConfiguration`。
3. 编译目标升级为 Java 17，依赖升级/对齐到 Spring Boot 3.5.16、`jakarta.servlet-api:6.0.0`、EasyExcel 4.0.3、commons-compress 1.28.0。
4. Lombok 作用域改为 `provided`（仅编译期使用），主工程不再传递依赖 Lombok。
5. 包名、注解（`@ExportExcel`、`@ImportExcel`、`@Sheet`、`@NestedProperty`、`@FlattenList` 等）与公开 API 保持不变，主工程业务代码仅改了 `javax` → `jakarta` 的 import。

## 重新构建构件

修改 `libs/allbs-excel-sb3` 源码后，按下面步骤刷新 `libs/maven-repo` 中的构件：

```powershell
cd libs\allbs-excel-sb3
mvn clean package
copy target\allbs-excel-3.3.1-SB3.jar ..\maven-repo\cn\allbs\allbs-excel\3.3.1-SB3\
copy pom.xml ..\maven-repo\cn\allbs\allbs-excel\3.3.1-SB3\allbs-excel-3.3.1-SB3.pom
```

> 注意：如果本机 `~/.m2` 里已经缓存过同名同版本的 `cn.allbs:allbs-excel:3.3.1-SB3`，Maven 会优先使用本地缓存。
> 重新构建后验证时，请用 `mvn -U` 并删除本地仓库中的 `cn/allbs/allbs-excel/3.3.1-SB3` 目录，或提升版本号。

## 能力变化与风险

- **能力**：11 个功能模块的导出/导入逻辑均来自原 allbs-excel 3.3.x 源码，只做 Jakarta / Boot 3 适配，未删减功能；接口路径与前端页面调用保持不变。
- **风险**：
  1. 这是仓库内自维护的 fork，上游 allbs-excel 后续若发布 Jakarta 版本或新特性，需要手工合并同步。
  2. `libs/maven-repo` 中提交了约 380KB 的预编译 jar；源码在 `libs/allbs-excel-sb3`，可按上文重新构建。
  3. 本项目回归验证覆盖了全部 GET 导出/模板接口及主要导入、嵌套导入、字典导入、图片导入、异步导入、预览、SSE 进度接口，但未覆盖所有参数组合和 Office 客户端的全部渲染细节。
- **许可**：allbs-excel 上游为 Apache License 2.0。
