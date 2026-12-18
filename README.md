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

- JDK 11+
- Maven 3.6+

### 构建与运行

```bash
mvn clean package
mvn spring-boot:run
```

访问 http://localhost:8080 打开测试页面。

### 独立测试

运行 `src/main/java/com/toolkit/excel/test/` 下的 main 方法，输出文件到 `D:/excel-output/`。

## 项目结构

```
src/main/java/com/toolkit/excel/
├── controller/          # REST 控制器
├── entity/              # DTO 类
│   ├── flatten/         # 扁平化示例
│   └── nested/          # 嵌套对象示例
├── listener/            # 进度监听器
├── service/             # 业务服务
├── test/                # 独立测试类
└── ExcelTestApplication.java
```

## 依赖

- `cn.allbs:allbs-excel:3.3.0` — 核心库
- `cn.hutool:hutool-all:5.8.25` — 测试数据生成
- Spring Boot 2.7.18
