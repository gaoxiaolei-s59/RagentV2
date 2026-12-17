package org.puregxl.ragent.rag.rag.core.memory.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.Instant;

/** 同一账号的每个画像字段只保留一个当前值。 */
@Data
@TableName("rag_user_profile")
public class UserProfileEntry {
    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private String userId;
    private String memoryKey;
    /** 删除字段时清空原文，不再参与加载。 */
    private String memoryValue;
    /** 用户提出变更的时间，不能以生成结束时间覆盖更新的意愿。 */
    private Instant sourceTime;
}
