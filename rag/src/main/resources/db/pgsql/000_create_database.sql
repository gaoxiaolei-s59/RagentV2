-- 由 PostgreSQL 管理员连接 postgres 数据库，用 psql 执行；仅供本地开发。
-- 不修改已有角色密码或同名数据库，不触碰旧 ragent 数据库。
\set ON_ERROR_STOP on
SELECT 'CREATE ROLE ragent_v2 LOGIN PASSWORD ''root'''
WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ragent_v2') \gexec
SELECT 'CREATE DATABASE ragent_v2 OWNER ragent_v2'
WHERE NOT EXISTS (SELECT 1 FROM pg_database WHERE datname = 'ragent_v2') \gexec
\connect ragent_v2
CREATE EXTENSION IF NOT EXISTS vector;
