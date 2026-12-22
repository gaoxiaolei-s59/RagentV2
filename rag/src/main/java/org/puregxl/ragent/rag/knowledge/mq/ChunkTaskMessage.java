package org.puregxl.ragent.rag.knowledge.mq;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.puregxl.ragent.rag.knowledge.enums.ChunkStage;

/** 事务提交后的本地事件和普通消息共用这三个字段。切片参数与原文仅从存储读取。 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ChunkTaskMessage {
    /** 切片任务 ID，试切与确认入库共用。 */
    private Long taskId;
    /** 决定投递的 Topic，消费时还会校验监听器所属阶段。 */
    private ChunkStage stage;
    /** 投递时的消费代次，重复发送同一代次不会重复领取。 */
    private Integer attempt;
}
