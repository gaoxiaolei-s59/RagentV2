package org.puregxl.ragent.rag.knowledge.ingestion.model;

import lombok.Builder;
import lombok.Getter;

/**
 * 上传时记录的原文件信息，供解析器选择和格式判断使用。
 * 文件流单独传入，解析器无需依赖 RustFS 或数据库实体。
 */
@Getter
@Builder
public class DocumentSource {

    /** 上传时的原始文件名，独立于用户可修改的文档展示名称。 */
    private final String originalFilename;

    /** 不带点的小写扩展名，例如 pdf、md、txt。 */
    private final String fileExtension;

    /** 上传时声明的 MIME 类型，可能为空，仅作为格式判断的参考。 */
    private final String contentType;
}
