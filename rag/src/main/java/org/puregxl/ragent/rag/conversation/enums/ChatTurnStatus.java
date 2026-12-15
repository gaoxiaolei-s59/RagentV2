package org.puregxl.ragent.rag.conversation.enums;

/**
 * 问答轮次状态，枚举名称同时用于数据库存储和历史接口返回。
 * 每轮从 GENERATING 进入一个终态后，不再接受迟到的回调更新。
 */
public enum ChatTurnStatus {

    /** 已接收问题，正在排队或生成回答。 */
    GENERATING,

    /** 模型已正常结束输出。 */
    COMPLETED,

    /** 用户停止生成或客户端断开连接。 */
    CANCELLED,

    /** 模型调用或问答处理失败。 */
    FAILED,

    /** 流式请求超时，生成任务被终止。 */
    TIMEOUT
}
