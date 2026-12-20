package org.puregxl.ragent.rag.knowledge.service;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.io.InputStream;

/**
 * 一次原文件读取的结果，供 HTTP 层流式写出。调用方负责关闭输入流。
 * 本对象不参与 JSON 序列化，不携带存储桶、对象 key 或访问凭据。
 */
@Getter
@RequiredArgsConstructor
public class KnowledgeDocumentFile {

    /** 上传时的文件名，独立于当前展示名称。 */
    private final String originalFilename;

    /** 原始文件字节数。 */
    private final long fileSize;

    /** 服务端根据下载或预览方式选定的响应类型。 */
    private final String contentType;

    /** 单次读取的原文件流。 */
    private final InputStream inputStream;
}
