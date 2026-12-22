package org.puregxl.ragent.rag.knowledge.mq;

import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.apache.rocketmq.spring.support.RocketMQHeaders;
import org.puregxl.ragent.rag.knowledge.enums.ChunkStage;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.messaging.Message;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.stereotype.Component;

/** 在数据库事务外同步发送普通消息，只有 SEND_OK 才视为已确认。 */
@Component
@Profile("pgsql")
public class ChunkMessageSender {
    public static final String PREVIEW_TOPIC = "${knowledge.chunk.preview-topic:RagentChunkPreviewNormal}";
    public static final String EMBEDDING_TOPIC = "${knowledge.chunk.embedding-topic:RagentChunkEmbeddingNormal}";

    private final RocketMQTemplate template;
    private final String previewTopic;
    private final String embeddingTopic;

    public ChunkMessageSender(RocketMQTemplate template, @Value(PREVIEW_TOPIC) String previewTopic,
                              @Value(EMBEDDING_TOPIC) String embeddingTopic) {
        if (previewTopic.equals(embeddingTopic)) {
            throw new IllegalArgumentException("切片和向量化必须使用不同的普通消息 Topic");
        }
        this.template = template;
        this.previewTopic = previewTopic;
        this.embeddingTopic = embeddingTopic;
    }

    public void send(ChunkTaskMessage task) {
        String topic = task.getStage() == ChunkStage.PREVIEW ? previewTopic : embeddingTopic;
        String key = task.getTaskId() + ":" + task.getStage() + ":" + task.getAttempt();
        Message<ChunkTaskMessage> message = MessageBuilder.withPayload(task)
                .setHeader(RocketMQHeaders.KEYS, key).build();
        SendResult result = template.syncSend(topic, message);
        if (result == null || result.getSendStatus() != SendStatus.SEND_OK) {
            throw new IllegalStateException("RocketMQ 未确认投递 " + key + "，状态 "
                    + (result == null ? "无响应" : result.getSendStatus()));
        }
    }
}
