-- 回滚会清除摘要和画像，保留原始会话、轮次和用户。先停用新功能并备份数据。
DROP TABLE IF EXISTS rag_conversation_summary;
DROP TABLE IF EXISTS rag_user_profile;
