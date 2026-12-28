package org.puregxl.ragent.rag.knowledge.service.impl;

import lombok.extern.slf4j.Slf4j;
import org.puregxl.ragent.rag.knowledge.entity.KnowledgeChunkTask;
import org.puregxl.ragent.rag.knowledge.enums.ChunkStage;
import org.puregxl.ragent.rag.knowledge.mapper.KnowledgeChunkTaskMapper;
import org.puregxl.ragent.rag.knowledge.mq.ChunkMessageSender;
import org.puregxl.ragent.rag.knowledge.mq.ChunkTaskMessage;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Profile;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** 任务表保存投递意图。立即发送和定时补偿通过同一条条件更新竞争发送资格。 */
@Slf4j
@Service
@Profile("pgsql")
public class ChunkTaskDispatcher {
    private static final int SEND_TIMEOUT_SECONDS = 30;
    private static final int CONSUME_TIMEOUT_SECONDS = 120;
    private static final List<Integer> RETRY_SECONDS = List.of(30, 60, 120, 300);

    private final KnowledgeChunkTaskMapper tasks;
    private final ChunkMessageSender sender;
    private final ChunkPublisher publisher;
    private final TransactionTemplate transaction;
    private final TaskExecutor executor;

    public ChunkTaskDispatcher(KnowledgeChunkTaskMapper tasks, ChunkMessageSender sender, ChunkPublisher publisher,
                               PlatformTransactionManager manager, @Qualifier("chunkMessageExecutor") TaskExecutor executor) {
        this.tasks = tasks;
        this.sender = sender;
        this.publisher = publisher;
        this.transaction = new TransactionTemplate(manager);
        this.executor = executor;
    }

    /** 只在本地事务真正提交后触发。进程退出或线程池已满时，任务仍为待投递。 */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void afterCommit(ChunkTaskMessage message) {
        try {
            executor.execute(() -> dispatch(message));
        } catch (TaskRejectedException rejected) {
            log.warn("切片投递线程池已满，等待定时补偿 taskId={}", message.getTaskId());
        }
    }

    /** 分阶段扫描，恢复未发送、未确认、长时间未消费或执行租约过期的任务。 */
    public void dispatch() {
        for (ChunkStage stage : ChunkStage.values()) {
            List<KnowledgeChunkTask> due = tasks.selectDue(stage, Instant.now(), 32);
            for (KnowledgeChunkTask task : due) {
                dispatch(new ChunkTaskMessage(task.getId(), stage, task.getAttempt()));
            }
        }
    }

    /** 领取和回写各自独立提交，等待 Broker 响应期间不占用数据库事务。 */
    private void dispatch(ChunkTaskMessage message) {
        String token = UUID.randomUUID().toString();
        Instant now = Instant.now();
        try {
            if (tasks.claimSending(message, token, now, now.plusSeconds(SEND_TIMEOUT_SECONDS)) != 1) {
                return;
            }
            try {
                sender.send(message);
            } catch (RuntimeException failure) {
                log.warn("切片消息投递失败 taskId={} stage={} attempt={}", message.getTaskId(),
                        message.getStage(), message.getAttempt(), failure);
                recordFailure(message, token);
                return;
            }
            // 消费者可能在此之前已经领取任务，此时不能重置它的执行租约。
            tasks.markSent(message, token, Instant.now().plusSeconds(CONSUME_TIMEOUT_SECONDS));
        } catch (RuntimeException failure) {
            // 数据库不可用时，保留 PENDING 或等 SENDING 超时。不能把回写异常误算为 MQ 失败。
            log.error("切片投递状态更新异常，等待补偿 taskId={}", message.getTaskId(), failure);
        }
    }

    private void recordFailure(ChunkTaskMessage message, String token) {
        transaction.executeWithoutResult(status -> {
            KnowledgeChunkTask task = tasks.selectById(message.getTaskId());
            if (task == null || !token.equals(task.getSendToken())) {
                return;
            }
            int failures = task.getSendFailures();
            Instant retryAt = failures < RETRY_SECONDS.size()
                    ? Instant.now().plusSeconds(RETRY_SECONDS.get(failures)) : null;
            if (tasks.markSendFailure(message, token, retryAt) == 1 && retryAt == null) {
                publisher.fail(task, "消息投递失败，请检查 RocketMQ 后重试");
            }
        });
    }



}
