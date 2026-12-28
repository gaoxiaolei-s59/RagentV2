package org.puregxl.ragent.rag.conversation.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import org.puregxl.ragent.rag.conversation.config.ChatCitationHandler;
import org.puregxl.ragent.rag.conversation.enums.ChatTurnStatus;
import org.puregxl.ragent.rag.conversation.model.ChatCitation;

import java.time.Instant;
import java.util.List;

/** 每条记录保存一轮问答，正文与状态在生成结束时回写。 */
@Data
@TableName(value = "rag_chat_turn", autoResultMap = true)
public class ChatTurn {

    /** 数据库主键为 (conversation_id, seq)，MyBatis-Plus 使用全局唯一的 task_id 定位单行。 */
    @TableId(type = IdType.INPUT)
    private String taskId;

    /** 所属会话 ID，与 seq 组成数据库主键。 */
    private String conversationId;

    /** 会话内递增的轮次序号，对应历史接口的 sequence。 */
    private Long seq;

    /** 用于查询本轮生成日志的链路追踪 ID。 */
    private String traceId;

    /** 本轮用户提交的问题。 */
    private String question;

    /** 任务结束时一次性回写的正文，不存储思考过程。 */
    private String answer;

    /** 本轮选择的知识库。普通问答为空。 */
    private Long knowledgeBaseId;

    /** PostgreSQL JSONB，快照与回答在同一次条件更新中保存。 */
    @TableField(typeHandler = ChatCitationHandler.class)
    private List<ChatCitation> citations;

    /** 插入时由数据库默认设为 GENERATING，仅允许回写一次终态。 */
    private ChatTurnStatus status;

    /** 本轮记录的创建时间，由数据库在插入时生成。 */
    private Instant createdAt;
}
