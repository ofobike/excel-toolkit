package com.toolkit.excel.excel.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.cloud.context.config.annotation.RefreshScope;
import org.springframework.stereotype.Component;

/**
 * Nacos 动态配置示例（前缀 demo.app）
 * 对应 Nacos data-id: excel-backend.yaml，group: DEFAULT_GROUP
 * 在 Nacos 控制台修改配置后，@RefreshScope 会让该 Bean 重新绑定，无需重启应用
 */
@Data
@Component
@RefreshScope
@ConfigurationProperties(prefix = "demo.app")
public class DemoAppProperties {

    /**
     * 应用名称，默认 excel-toolkit
     */
    private String appName = "excel-toolkit";

    /**
     * 版本号，默认 1.0.0
     */
    private String version = "1.0.0";

    /**
     * 功能开关，默认关闭
     */
    private boolean featureSwitch = false;
}
