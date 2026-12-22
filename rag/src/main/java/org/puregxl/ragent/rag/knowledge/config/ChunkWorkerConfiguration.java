package org.puregxl.ragent.rag.knowledge.config;

import org.puregxl.ragent.rag.knowledge.service.impl.ChunkPublisher;
import org.puregxl.ragent.rag.knowledge.service.impl.ChunkTaskDispatcher;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import java.time.Duration;
import java.time.Instant;

/** 一个线程负责超时恢复，另一个负责过期清理。 */
@Configuration
@Profile("pgsql")
public class ChunkWorkerConfiguration {
    private final ChunkPublisher publisher;
    private final ChunkTaskDispatcher dispatcher;
    private final boolean workerEnabled;

    public ChunkWorkerConfiguration(ChunkPublisher publisher, ChunkTaskDispatcher dispatcher,
                                    @Value("${knowledge.chunk.worker-enabled:true}") boolean workerEnabled) {
        this.workerEnabled = workerEnabled;
        this.dispatcher = dispatcher;
        this.publisher = publisher;
    }

    /** 仅关闭消费时，提交接口仍需投递普通消息。线程池满时由定时扫描接管。 */
    @Bean
    public static ThreadPoolTaskExecutor chunkMessageExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setThreadNamePrefix("chunk-send-");
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(128);
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(10);
        return executor;
    }

    @Bean
    public ThreadPoolTaskScheduler chunkScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setThreadNamePrefix("knowledge-chunk-");
        scheduler.setPoolSize(2);
        scheduler.setWaitForTasksToCompleteOnShutdown(true);
        scheduler.setAwaitTerminationSeconds(15);
        return scheduler;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        if (!workerEnabled) {
            return;
        }
        ThreadPoolTaskScheduler scheduler = chunkScheduler();
        scheduler.scheduleWithFixedDelay(dispatcher::dispatch, Duration.ofSeconds(30));
        scheduler.scheduleWithFixedDelay(publisher::cleanup, Instant.now().plusSeconds(30), Duration.ofMinutes(1));
    }
}
