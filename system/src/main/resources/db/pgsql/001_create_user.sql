BEGIN;
-- 连接 ragent_v2 后手动执行，无默认登录账号。
CREATE TABLE IF NOT EXISTS t_user (
    id VARCHAR(64) PRIMARY KEY,
    username VARCHAR(64) NOT NULL UNIQUE,
    password VARCHAR(255) NOT NULL,
    avatar VARCHAR(1024),
    role VARCHAR(32) NOT NULL DEFAULT 'user',
    create_time TIMESTAMPTZ(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMPTZ(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted SMALLINT NOT NULL DEFAULT 0 CHECK (deleted IN (0, 1))
);
COMMENT ON TABLE t_user IS '系统登录用户，兼容现有密码校验方式';
-- 先执行知识库脚本以创建公共更新时间函数。
DROP TRIGGER IF EXISTS trg_t_user_updated ON t_user;
CREATE TRIGGER trg_t_user_updated BEFORE UPDATE ON t_user
FOR EACH ROW EXECUTE FUNCTION ragent_touch_update_time();
COMMIT;
