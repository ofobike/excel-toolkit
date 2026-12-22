package com.toolkit.excel.ai.dto.response;

import java.time.LocalDateTime;

/**
 * 异步入库任务状态 DTO
 */
public record IngestionJobInfo(
        Long id,
        String tenantId,
        String kbId,
        Long documentId,
        Long versionId,
        String status,
        int retryCount,
        String idempotencyKey,
        String errorMessage,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) {
}
