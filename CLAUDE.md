# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project Overview

**Excel Toolkit** — 基于 allbs-excel 库 (v3.3.1-SB3，Jakarta / Spring Boot 3 适配版，见 `libs/README.md`) 的 Excel 导入导出工具集。使用 Spring Boot + allbs-excel 注解驱动模型，通过 REST API 和 Web UI 演示所有功能。

## Build & Run

```bash
mvn clean package          # Build
mvn spring-boot:run        # Run (http://localhost:8088)
./run.sh                   # Build and run script
```

Java 17+, Maven, Spring Boot 3.5.16（Spring Cloud 2025.0.3 / Spring Cloud Alibaba 2025.0.0.0 / nacos-client 2.5.1）。

## Architecture

**包名：** `com.toolkit.excel`

**注解驱动模型：** Controller 通过 `cn.allbs.excel.annotation` 注解（`@ExportExcel`、`@ImportExcel`、`@Sheet` 等）声明 Excel 行为，库通过 Spring 参数解析器、ResponseBodyAdvice 和 AOP 拦截处理。

**目录结构：**
- `controller/` — REST 控制器（基础导出、高级导出、图表、嵌套导出、导入、嵌套导入、字典、图片、异步导入、预览、进度）
- `entity/` — DTO 类（含 `flatten/` 和 `nested/` 子包）
- `listener/` — 进度监听器
- `service/` — 测试数据生成、预览、异步导入、进度管理
- `test/` — 独立测试类（main 方法），输出到 `D:/excel-output/`

**入口：** `ExcelToolKitApplication.java`

## Testing

1. **Web UI：** 启动后访问 `http://localhost:8088`
2. **独立测试：** 运行 `src/main/java/com/toolkit/excel/test/` 下的 main 方法

## Key Dependencies

- `cn.allbs:allbs-excel:3.3.1-SB3` — 核心库（注解处理，Jakarta / Boot 3 适配版，由 `libs/maven-repo` 提供）
- `cn.hutool:hutool-all:5.8.25` — 测试数据生成
- `spring-boot-starter-validation` — 导入校验 (Jakarta Validation)
