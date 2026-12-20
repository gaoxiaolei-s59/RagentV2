package org.puregxl.ragent.framework.mq;

import org.apache.rocketmq.client.consumer.DefaultMQPushConsumer;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyStatus;
import org.apache.rocketmq.client.consumer.listener.MessageListenerConcurrently;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.common.consumer.ConsumeFromWhere;
import org.apache.rocketmq.common.message.Message;
import org.apache.rocketmq.common.message.MessageExt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * 普通消息通信 Demo：Producer → Broker → Consumer，不启动 Spring、不连接数据库。
 *
 * <p>前置条件：启动本地 NameServer、Broker，并创建 RagentDemoTopic（见同目录 README）。</p>
 * <p>在项目根目录使用 JDK 17 执行：</p>
 * <pre>
 * mvn -pl framework -am test -Dtest=RocketMqDemoTest \
 *     -Dsurefire.failIfNoSpecifiedTests=false -Drocketmq.demo.enabled=true
 * </pre>
 * <p>默认 NameServer 为 127.0.0.1:9876，可通过 -Drocketmq.namesrv.addr 覆盖。
 * Broker 对外发布的地址也必须能被运行此测试的电脑访问。</p>
 */
@EnabledIfSystemProperty(named = "rocketmq.demo.enabled", matches = "true")
class RocketMqDemoTest {
    private static final String TOPIC = "RagentDemoTopic";
    private static final String TAG = "DemoTag";

    @Test
    @Timeout(90)
    void sendsAndConsumesMessage() throws Exception {
        String namesrvAddr = System.getProperty("rocketmq.namesrv.addr", "127.0.0.1:9876");
        String messageKey = UUID.randomUUID().toString();
        String body = "你好，RocketMQ！";
        BlockingQueue<String> received = new LinkedBlockingQueue<>();

        // Group 是生产者/消费者的逻辑分组，两个名称不需要相同。
        DefaultMQProducer producer = new DefaultMQProducer("ragent_demo_producer");
        DefaultMQPushConsumer consumer = new DefaultMQPushConsumer("ragent_demo_consumer");
        producer.setNamesrvAddr(namesrvAddr);
        consumer.setNamesrvAddr(namesrvAddr);
        // 本 Demo 每次创建独立客户端实例，避免同一 JVM 内其他测试的客户端配置干扰。
        producer.setInstanceName("demo-producer-" + messageKey);
        consumer.setInstanceName("demo-consumer-" + messageKey);
        // 新分组从最早位置消费，避免首次分配队列晚于发送而错过消息；已有分组继续使用保存的进度。
        consumer.setConsumeFromWhere(ConsumeFromWhere.CONSUME_FROM_FIRST_OFFSET);
        consumer.setConsumeThreadMin(1);
        consumer.setConsumeThreadMax(1);

        try {
            // 1. 订阅 Topic 和 Tag，注册消费回调。
            consumer.subscribe(TOPIC, TAG);
            consumer.registerMessageListener((MessageListenerConcurrently) (messages, context) -> {
                for (MessageExt message : messages) {
                    // 同一个演示 Topic 可能留有历史消息，只记录本次发送的 Key。
                    if (messageKey.equals(message.getKeys())) {
                        String content = new String(message.getBody(), StandardCharsets.UTF_8);
                        System.out.println("消费者收到：" + content + "，key=" + message.getKeys());
                        received.offer(content);
                    }
                }
                // 业务处理成功才确认；处理失败时应返回 RECONSUME_LATER 触发稍后重试。
                return ConsumeConcurrentlyStatus.CONSUME_SUCCESS;
            });
            consumer.start();

            // 2. 同步发送普通消息。Topic 定义消息类别，Tag 用于过滤，Key 用于业务追踪。
            producer.start();
            Message message = new Message(TOPIC, TAG, messageKey, body.getBytes(StandardCharsets.UTF_8));
            SendResult result = producer.send(message);
            System.out.println("生产者发送结果：" + result);
            assertEquals(SendStatus.SEND_OK, result.getSendStatus(), "Broker 未确认发送成功");

            // 3. 发送成功只说明 Broker 已接收；还需要等待消费者实际处理。
            String actual = received.poll(45, TimeUnit.SECONDS);
            assertNotNull(actual, "45 秒内未收到消息，请检查 Broker 地址、Topic 和消费者分组");
            assertEquals(body, actual);
        } finally {
            // 不论成功还是失败都关闭客户端，避免后台线程影响后续测试。
            consumer.shutdown();
            producer.shutdown();
        }
    }
}
