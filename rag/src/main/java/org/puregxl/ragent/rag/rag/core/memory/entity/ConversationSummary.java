package org.puregxl.ragent.rag.rag.core.memory.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.Instant;

/**
 * 每个会话一份滚动摘要，版本随实际纳入摘要的轮次推进。
 */
@Data
@TableName("rag_conversation_summary")
public class ConversationSummary {
    @TableId(type = IdType.INPUT)
    private String conversationId;
    private String ownerId;
    /**
     * 已覆盖的最大序号，也是更新时的乐观锁版本。
     */
    private Long lastSeq;
    /**
     * 关联真实任务，防止会话删除重建后接收旧任务结果。
     */
    private String lastTaskId;
    private String summary;
    private Instant updatedAt;
}
