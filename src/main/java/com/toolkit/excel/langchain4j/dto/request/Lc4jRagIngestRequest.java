package com.toolkit.excel.langchain4j.dto.request;


import jakarta.validation.constraints.NotBlank;

/**
 * 文档入库请求。
 * <ul>
 *     <li>title：可不传，缺省为“未命名文档”</li>
 *     <li>version：可不传，缺省为 default；传值时只允许字母、数字、点、下划线、短横线，长度 1-64</li>
 *     <li>content：必填</li>
 * </ul>
 */
public record Lc4jRagIngestRequest(
        String title,
        String version,
        @NotBlank(message = "content 不能为空") String content
) {
}
