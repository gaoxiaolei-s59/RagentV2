package org.puregxl.ragent.rag.rag.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration(proxyBeanMethods = false)
public class RagChatConfiguration {

    // 路由线程会等待模型首包，必须与实际读取模型响应的 modelStreamExecutor 分开。
    @Bean
    public ThreadPoolTaskExecutor ragChatExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setThreadNamePrefix("rag-chat-");
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(16);
        executor.setQueueCapacity(32);
        return executor;
    }

    /** 摘要模型单独排队，队列满时放弃此次更新，下一轮从已保存的序号继续。 */
    @Bean
    public ThreadPoolTaskExecutor memorySummaryExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setThreadNamePrefix("memory-summary-");
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(64);
        return executor;
    }
}
