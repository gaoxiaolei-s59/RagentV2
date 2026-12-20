package org.puregxl.ragent.rag.knowledge.config;

import org.puregxl.ragent.rag.knowledge.service.impl.ChunkPublisher;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.*;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import java.time.Duration;
import java.time.Instant;

/** 两个独立轮询线程共用数据库任务队列，第三个线程负责过期清理。 */
@Configuration
@Profile("pgsql")
@ConditionalOnProperty(name = "knowledge.chunk.worker-enabled", matchIfMissing = true)
public class ChunkWorkerConfiguration {
    private final ChunkPublisher publisher;

    public ChunkWorkerConfiguration(ChunkPublisher publisher) {
        this.publisher = publisher;
    }

    @Bean
    public ThreadPoolTaskScheduler chunkScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setThreadNamePrefix("knowledge-chunk-");
        scheduler.setPoolSize(3);
        scheduler.setWaitForTasksToCompleteOnShutdown(true);
        scheduler.setAwaitTerminationSeconds(15);
        return scheduler;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        ThreadPoolTaskScheduler scheduler = chunkScheduler();
        for (int i = 0; i < 2; i++) {
            scheduler.scheduleWithFixedDelay(() -> publisher.pending().forEach(publisher::run),
                    Instant.now().plusSeconds(2 + i), Duration.ofSeconds(4));
        }
        scheduler.scheduleWithFixedDelay(publisher::cleanup, Instant.now().plusSeconds(30), Duration.ofMinutes(1));
    }
}
