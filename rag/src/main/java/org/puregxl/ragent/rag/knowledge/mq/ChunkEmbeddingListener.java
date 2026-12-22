package org.puregxl.ragent.rag.knowledge.mq;

import lombok.RequiredArgsConstructor;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.puregxl.ragent.rag.knowledge.enums.ChunkStage;
import org.puregxl.ragent.rag.knowledge.service.impl.ChunkPublisher;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** 向量化只处理已确认的快照。业务失败持久化，数据库异常交给 MQ 重投。 */
@Component
@Profile("pgsql")
@ConditionalOnProperty(name = "knowledge.chunk.worker-enabled", matchIfMissing = true)
@RocketMQMessageListener(topic = ChunkMessageSender.EMBEDDING_TOPIC,
        consumerGroup = "${knowledge.chunk.embedding-consumer-group:ragent-chunk-embedding-consumer}",
        consumeThreadNumber = 2, consumeThreadMax = 2, maxReconsumeTimes = 3)
@RequiredArgsConstructor
public class ChunkEmbeddingListener implements RocketMQListener<ChunkTaskMessage> {
    private final ChunkPublisher publisher;

    @Override
    public void onMessage(ChunkTaskMessage message) {
        publisher.run(message, ChunkStage.EMBEDDING);
    }
}
