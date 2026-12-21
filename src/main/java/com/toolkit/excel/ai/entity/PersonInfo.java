package com.toolkit.excel.ai.entity;

import java.util.List;

/**
 * 结构化输出示例：从自然语言中抽取的人物信息。
 * record 的字段名就是模型要输出的 JSON key。
 * 建议用包装类型（Integer/Boolean）而不是基本类型，方便处理“模型无法判断返回 null”的情况。
 */
public record PersonInfo(
        String name,
        Integer age,
        String city,
        List<String> hobbies
) {
}
