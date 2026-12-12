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
}
