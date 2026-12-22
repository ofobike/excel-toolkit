package com.toolkit.excel.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 应用启动后自检日志：
 * 在控制台/日志里清晰打印 PostgreSQL、Redis、Nacos 的连接状态
 */
@Component
public class StartupHealthCheckLogger implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(StartupHealthCheckLogger.class);

    private final JdbcTemplate jdbcTemplate;
    private final RedisConnectionFactory redisConnectionFactory;

    @Value("${spring.cloud.nacos.discovery.server-addr:127.0.0.1:8848}")
    private String nacosAddr;

    @Value("${spring.datasource.url:}")
    private String dbUrl;

    public StartupHealthCheckLogger(JdbcTemplate jdbcTemplate,
                                    RedisConnectionFactory redisConnectionFactory) {
        this.jdbcTemplate = jdbcTemplate;
        this.redisConnectionFactory = redisConnectionFactory;
    }

    @Override
    public void run(ApplicationArguments args) {
        // 1. 检查 PostgreSQL
        try {
            Integer ok = jdbcTemplate.queryForObject("SELECT 1", Integer.class);
            Integer migrations = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM flyway_schema_history WHERE success = true", Integer.class);
            log.info("[STARTUP_CHECK] PostgreSQL 连接成功! url={} select1={} flywaySuccessCount={}",
                    dbUrl, ok, migrations);
        } catch (Exception e) {
            log.error("[STARTUP_CHECK] PostgreSQL 连接失败! url={} error={}", dbUrl, e.getMessage());
        }

        // 2. 检查 Redis
        try (var conn = redisConnectionFactory.getConnection()) {
            String pong = conn.ping();
            log.info("[STARTUP_CHECK] Redis 连接成功! ping={}", pong);
        } catch (Exception e) {
            log.error("[STARTUP_CHECK] Redis 连接失败! error={}", e.getMessage());
        }

        // 3. 打印 Nacos 配置信息（Nacos 注册成功与否由 Spring Cloud 自动打印，此处汇总地址）
        log.info("[STARTUP_CHECK] Nacos 配置地址: serverAddr={}（若无报错即已正常连接）", nacosAddr);
    }
}
