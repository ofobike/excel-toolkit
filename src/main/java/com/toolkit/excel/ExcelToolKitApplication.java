package com.toolkit.excel;

import cn.allbs.excel.ExportExcelAutoConfiguration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Excel Toolkit 启动类
 */
@SpringBootApplication
@Import(ExportExcelAutoConfiguration.class)
@EnableAsync
@EnableScheduling
public class ExcelToolKitApplication {

    public static void main(String[] args) {
        SpringApplication.run(ExcelToolKitApplication.class, args);
        System.out.println("========================================");
        System.out.println("   Excel Toolkit 启动成功！");
        System.out.println("   访问地址: http://localhost:8080");
        System.out.println("========================================");
    }
}
