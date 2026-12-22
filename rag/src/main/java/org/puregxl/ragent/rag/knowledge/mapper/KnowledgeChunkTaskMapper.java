package org.puregxl.ragent.rag.knowledge.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.puregxl.ragent.rag.knowledge.entity.KnowledgeChunkTask;
import org.puregxl.ragent.rag.knowledge.enums.ChunkStage;
import org.puregxl.ragent.rag.knowledge.mq.ChunkTaskMessage;

import java.time.Instant;
import java.util.List;

public interface KnowledgeChunkTaskMapper extends BaseMapper<KnowledgeChunkTask> {
    /** 分阶段扫描待发、超时未领取或执行租约已过期的任务。 */
    List<KnowledgeChunkTask> selectDue(@Param("stage") ChunkStage stage, @Param("now") Instant now,
                                       @Param("limit") int limit);

    /** 提交后立即投递与定时补偿共用同一条条件更新，只有一个发送者能领取。 */
    int claimSending(@Param("msg") ChunkTaskMessage message, @Param("token") String token,
                     @Param("now") Instant now, @Param("until") Instant until);

    /** 只有当前发送令牌才能回写，消费端已领取时更新行数为零。 */
    int markSent(@Param("msg") ChunkTaskMessage message, @Param("token") String token,
                 @Param("until") Instant until);

    /** 记录连续失败次数，耗尽重试时由同一事务更新业务状态。 */
    int markSendFailure(@Param("msg") ChunkTaskMessage message, @Param("token") String token,
                        @Param("retryAt") Instant retryAt);
}
