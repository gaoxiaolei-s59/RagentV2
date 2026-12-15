package org.puregxl.ragent.rag.conversation.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.Instant;

/** 会话归属、标题及已分配的最大轮次序号。 */
@Data
@TableName("rag_conversation")
public class Conversation {

    @TableId(type = IdType.INPUT)
    private String id;
    private String ownerId;
    private String title;
    private Long lastSeq;
    private Instant updatedAt;
}
