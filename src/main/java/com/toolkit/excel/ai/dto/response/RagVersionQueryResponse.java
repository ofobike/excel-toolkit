package com.toolkit.excel.ai.dto.response;

import java.util.List;

/**
 * 版本化问答返回：原问题、命中的版本、回答、引用来源
 */
public record RagVersionQueryResponse(String question, String version, String answer, List<RagSource> sources) {
}
