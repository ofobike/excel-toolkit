package com.toolkit.excel.ai.controller;

import com.toolkit.excel.excel.config.DemoAppProperties;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Nacos 配置读取示例控制器
 * 演示从 Nacos data-id: excel-backend.yaml（group: DEFAULT_GROUP）读取 demo.app 前缀配置，
 * 修改 Nacos 配置后可通过 GET /api/nacos-config 观察动态刷新效果
 */
@RestController
@RequestMapping("/api/nacos-config")
@CrossOrigin(origins = "*")
public class NacosConfigController {

    private final DemoAppProperties demoAppProperties;

    public NacosConfigController(DemoAppProperties demoAppProperties) {
        this.demoAppProperties = demoAppProperties;
    }

    /**
     * 返回当前生效的 demo.app 配置值（每次请求都从 @RefreshScope 代理读取最新值）
     */
    @GetMapping(value = "get")
    public ResponseEntity<?> getNacosConfig() {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("app-name", demoAppProperties.getAppName());
        config.put("version", demoAppProperties.getVersion());
        config.put("feature-switch", demoAppProperties.isFeatureSwitch());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("success", true);
        result.put("message", "当前生效的 Nacos 配置（前缀 demo.app，支持动态刷新）");
        result.put("dataId", "excel-backend.yaml");
        result.put("group", "DEFAULT_GROUP");
        result.put("config", config);
        return ResponseEntity.ok(result);
    }
}
