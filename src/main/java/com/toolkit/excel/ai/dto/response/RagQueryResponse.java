package com.toolkit.excel.ai.dto.response;

import java.util.List;

/**
 * RAG 问答返回：问题、回答、引用来源
 */
public record RagQueryResponse(String question, String answer, List<RagSource> sources) {
}