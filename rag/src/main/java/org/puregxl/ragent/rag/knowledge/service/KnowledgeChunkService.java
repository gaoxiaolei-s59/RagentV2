package org.puregxl.ragent.rag.knowledge.service;

import org.puregxl.ragent.rag.knowledge.dto.request.*;
import org.puregxl.ragent.rag.knowledge.dto.response.*;

/**
 * 试切、确认、任务和正式切片均按所属知识库与文档限定。
 */
public interface KnowledgeChunkService {
    ChunkPageResponse preview(Long kbId, Long docId, ChunkPreviewRequest request);

    ChunkPageResponse previewPage(Long kbId, Long docId, Long previewId, ChunkPageRequest request);

    ChunkTaskResponse confirm(Long kbId, Long docId, Long previewId);

    ChunkTaskResponse task(Long kbId, Long docId, Long taskId);

    ChunkTaskResponse retry(Long kbId, Long docId, Long taskId);

    ChunkPageResponse page(Long kbId, Long docId, ChunkPageRequest request);

    ChunkResponse detail(Long kbId, Long docId, Long chunkId);
}
