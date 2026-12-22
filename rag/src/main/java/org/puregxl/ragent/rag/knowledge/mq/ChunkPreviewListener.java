package org.puregxl.ragent.rag.knowledge.mq;

import lombok.RequiredArgsConstructor;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.puregxl.ragent.rag.knowledge.enums.ChunkStage;
import org.puregxl.ragent.rag.knowledge.service.impl.ChunkPublisher;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** 试切只读取原文件并生成预览。业务失败持久化，数据库异常交给 MQ 重投。 */
@Component
@Profile("pgsql")
@ConditionalOnProperty(name = "knowledge.chunk.worker-enabled", matchIfMissing = true)
@RocketMQMessageListener(topic = ChunkMessageSender.PREVIEW_TOPIC,
        consumerGroup = "${knowledge.chunk.preview-consumer-group:ragent-chunk-preview-consumer}",
        consumeThreadNumber = 2, consumeThreadMax = 2, maxReconsumeTimes = 3)
@RequiredArgsConstructor
public class ChunkPreviewListener implements RocketMQListener<ChunkTaskMessage> {
    private final ChunkPublisher publisher;

    @Override
    public void onMessage(ChunkTaskMessage message) {
        publisher.run(message, ChunkStage.PREVIEW);
    }
}
