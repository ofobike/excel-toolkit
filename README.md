# Excel Toolkit

基于 [allbs-excel](https://github.com/chenqi92/allbs-excel) 的 Excel 导入导出工具集，使用 Spring Boot 构建。

## 特性

- 注解驱动的 Excel 导入导出
- 多 Sheet 导出、模板导出
- 图表、水印、批注、加密
- 字典转换、数据脱敏
- 嵌套对象、扁平化属性
- 异步导入、进度推送 (SSE)
- 导入预览与确认

## 快速开始

### 环境要求

- JDK 17+（Spring Boot 3 最低要求；已在 JDK 25 下编译运行验证，Docker 运行环境为 JDK 21）
- Maven 3.6+

### 构建与运行

```bash
mvn clean package
mvn spring-boot:run
```

访问 http://localhost:8088 打开测试页面。

### 独立测试

运行 `src/main/java/com/toolkit/excel/test/` 下的 main 方法，输出文件到 `D:/excel-output/`。

## Nacos 配置读取示例（Controller 读取 + 动态刷新）

本例演示“在 Nacos 新增/修改配置 → Spring Boot 读取 → Controller 返回”的完整链路。

- 配置绑定类：`com.toolkit.excel.config.DemoAppProperties`（`@ConfigurationProperties(prefix = "demo.app")` + `@RefreshScope`）
- 验证接口：`GET /api/nacos-config`（`com.toolkit.excel.controller.NacosConfigController`）

### 1. 在 Nacos 创建配置

启动 Nacos（默认地址 `127.0.0.1:8848`，可用环境变量 `NACOS_ADDR` 覆盖），在控制台 **配置管理 → 配置列表** 新建配置：

| 项目 | 值 |
| --- | --- |
| Data ID | `excel-backend.yaml` |
| Group | `DEFAULT_GROUP` |
| 配置格式 | `YAML` |

配置内容示例：

```yaml
# excel-backend 配置示例：端口由 application-dev.yml 覆盖，此处可放任意配置占位

# Nacos 动态配置读取示例：对应 DemoAppProperties（前缀 demo.app）
demo:
  app:
    app-name: excel-toolkit-nacos-demo
    version: 1.0.0
    feature-switch: true
```

> `application.yml` 已通过 `spring.config.import: nacos:excel-backend.yaml` 引入该 data-id，无需再改启动配置。
> 若某项未配置，则使用 `DemoAppProperties` 中的默认值：`app-name=excel-toolkit`、`version=1.0.0`、`feature-switch=false`。

### 2. 启动应用

```bash
mvn spring-boot:run
```

`application-dev.yml` 中端口为 `8088`。注：本项目已升级到 Spring Boot 3.5.16 + Java 17，使用自行适配 Jakarta 的 `allbs-excel:3.3.1-SB3`（源码与构件随仓库提供，见 `libs/README.md`），构建与运行请使用 JDK 17 及以上版本。

### 3. curl 验证

启动日志出现 `Started ExcelToolKitApplication` 后执行：

```bash
curl http://localhost:8088/api/nacos-config
```

返回示例：

```json
{
  "success": true,
  "message": "当前生效的 Nacos 配置（前缀 demo.app，支持动态刷新）",
  "dataId": "excel-backend.yaml",
  "group": "DEFAULT_GROUP",
  "config": {
    "app-name": "excel-toolkit-nacos-demo",
    "version": "1.0.0",
    "feature-switch": true
  }
}
```

### 4. 验证动态刷新

1. 在 Nacos 控制台编辑 `excel-backend.yaml`，把 `version` 改为 `2.0.0`、`feature-switch` 改为 `false`，点击 **发布**。
2. 等待 1~2 秒（Nacos 客户端长轮询感知变更后自动刷新，无需重启应用）。
3. 再次执行 `curl http://localhost:8088/api/nacos-config`，返回中的 `version` 变为 `2.0.0`、`feature-switch` 变为 `false`。

原理：Nacos 客户端监听 `excel-backend.yaml` 变更并触发 Spring Cloud `RefreshEvent`，`@RefreshScope` 使 `DemoAppProperties` 重新创建并绑定最新配置，Controller 每次请求都从代理读取新值。

> 注意：若把配置内容清空到只剩注释（YAML 中没有任何有效键值），Spring Cloud 刷新时不会移除旧的属性源，接口会继续显示旧值；保留至少一个有效键或重启应用即可恢复默认值逻辑。

## 项目结构

```
src/main/java/com/toolkit/excel/
├── config/              # 配置绑定类（Nacos 动态配置示例）
├── controller/          # REST 控制器
├── entity/              # DTO 类
│   ├── flatten/         # 扁平化示例
│   └── nested/          # 嵌套对象示例
├── listener/            # 进度监听器
├── service/             # 业务服务
├── test/                # 独立测试类
└── ExcelToolKitApplication.java
```

## 依赖与版本

- Spring Boot 3.5.16（Java 17）
- Spring Cloud 2025.0.3 + Spring Cloud Alibaba 2025.0.0.0
- `com.alibaba.nacos:nacos-client:2.5.1` — 与现有 Nacos 2.2.0 服务端配套（SCA 2025.0.0.0 默认的 3.0.3 读取 2.x 服务端配置会为空，见 `pom.xml` 注释）
- `cn.allbs:allbs-excel:3.3.1-SB3` — allbs-excel 3.3.0 的 Jakarta / Spring Boot 3 适配版（仓库内 `libs/allbs-excel-sb3` 源码 + `libs/maven-repo` 构件）
- `cn.hutool:hutool-all:5.8.25` — 测试数据生成
