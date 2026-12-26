package org.puregxl.ragent.rag.rag.core.retrieval;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.RejectedExecutionException;

/** 关键词查询与远程向量化并行。工作队列满时由发起线程执行，限制额外数据库连接。 */
@Configuration(proxyBeanMethods = false)
@Profile("pgsql")
@ComponentScan(basePackageClasses = DefaultRetrievalService.class)
public class RetrievalConfiguration {
    @Bean
    public ThreadPoolTaskExecutor keywordRetrievalExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setThreadNamePrefix("rag-keyword-");
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(32);
        executor.setRejectedExecutionHandler((task, pool) -> {
            // 关闭期间不能静默丢弃 FutureTask，否则发起线程会一直等待结果。
            if (pool.isShutdown()) {
                throw new RejectedExecutionException("关键词检索线程池已关闭");
            }
            task.run();
        });
        return executor;
    }
}
