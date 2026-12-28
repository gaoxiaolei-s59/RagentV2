package org.puregxl.ragent.rag.conversation.model;

import lombok.Value;
import org.puregxl.ragent.framework.retrieval.model.KnowledgeHit;

import java.util.Map;

/** 本轮引用编号对应的来源快照。只保存定位信息，阅读正文时重新校验权限和发布版本。 */
@Value
public class ChatCitation {
    int ref;
    String knowledgeBaseId;
    String documentId;
    String documentName;
    String batchId;
    String chunkId;
    String heading;
    Integer startPage;
    Integer endPage;
    Map<String, Object> metadata;

    public static ChatCitation from(int ref, KnowledgeHit hit) {
        return new ChatCitation(ref, hit.getKnowledgeBaseId(), hit.getDocumentId(), hit.getDocumentName(),
                hit.getBatchId(), hit.getChunkId(), hit.getHeading(), hit.getStartPage(), hit.getEndPage(),
                hit.getMetadata());
    }
}
