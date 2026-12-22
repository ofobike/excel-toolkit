package com.toolkit.excel.langchain4j.service.tool;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

@Component
public class Lc4jAssistantTools {

    @Tool("获取系统当前日期和时间")
    public String getCurrentTime() {
        return LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
    }

    @Tool("计算两个整数的和")
    public int add(@P("第一个整数") int a, @P("第二个整数") int b) {
        return a + b;
    }
}