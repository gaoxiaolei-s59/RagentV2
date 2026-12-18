-- 回滚会清除摘要，保留原始会话、轮次和用户。先停用新功能并备份数据。
DROP TABLE IF EXISTS rag_conversation_summary;
