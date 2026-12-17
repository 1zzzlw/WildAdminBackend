-- WildAgent 完整建表 SQL：业务表 + LangGraph 检查点表。
-- 在远程 MySQL 8.0.19+ 中先创建并选中目标数据库（例如 wild_agent），再手动导入。
-- 初始化脚本保留已有数据；已有旧版表请对照字段结构手工更新。
-- users.identity：1 普通用户，2 管理员；注册固定为 1，管理员不受使用次数限制。
-- 旧版数据库依次执行 migrations/20261116_admin_management.sql、migrations/20261116_daily_usage.sql。
-- 已有每日额度字段的数据库执行 migrations/20261123_ai_daily_limit.sql 更新 AI 默认额度。
-- 已有 audit_logs 的数据库可执行 migrations/20261123_admin_audit_index.sql 加入全站日志时间索引。
-- 已有会话表的数据库执行 migrations/20261201_building_categories.sql 新增建筑分类。
-- 已有会话表的数据库执行 migrations/20261210_session_pagination.sql 增加会话列表索引。

SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS generation_jobs (
	request_id VARCHAR(128) NOT NULL, 
	session_id VARCHAR(128) NOT NULL, 
	payload_json LONGTEXT NOT NULL, 
	status VARCHAR(24) NOT NULL, 
	last_event_seq INTEGER NOT NULL, 
	error TEXT, 
	created_at BIGINT NOT NULL, 
	updated_at BIGINT NOT NULL, 
	PRIMARY KEY (request_id)
)ENGINE=InnoDB CHARSET=utf8mb4 COLLATE utf8mb4_bin;

CREATE INDEX idx_generation_jobs_session_status ON generation_jobs (session_id, status, updated_at);

CREATE TABLE IF NOT EXISTS users (
	id VARCHAR(36) NOT NULL, 
	username VARCHAR(64) NOT NULL, 
	email VARCHAR(254) NOT NULL, 
	identity SMALLINT NOT NULL DEFAULT 1, 
	password_hash VARCHAR(256) NOT NULL, 
	status VARCHAR(16) NOT NULL, 
	created_at BIGINT NOT NULL, 
	operations_daily_limit INTEGER NOT NULL DEFAULT 20,
	ai_daily_limit INTEGER NOT NULL DEFAULT 5,
	operations_remaining INTEGER NOT NULL DEFAULT 20,
	ai_remaining INTEGER NOT NULL DEFAULT 5,
	operations_used INTEGER NOT NULL DEFAULT 0,
	ai_used INTEGER NOT NULL DEFAULT 0,
	usage_reset_at BIGINT NOT NULL DEFAULT 0,
	PRIMARY KEY (id), 
	CONSTRAINT ck_users_identity CHECK (identity IN (1, 2)), 
	UNIQUE (email)
)ENGINE=InnoDB CHARSET=utf8mb4 COLLATE utf8mb4_bin;

CREATE TABLE IF NOT EXISTS building_categories (
	id INTEGER NOT NULL AUTO_INCREMENT,
	name VARCHAR(48) NOT NULL,
	PRIMARY KEY (id),
	UNIQUE (name)
)ENGINE=InnoDB CHARSET=utf8mb4 COLLATE utf8mb4_bin;

INSERT IGNORE INTO building_categories (name) VALUES ('公共建筑'), ('居住建筑');

CREATE TABLE IF NOT EXISTS conversation_sessions (
	session_id VARCHAR(128) NOT NULL, 
	owner_id VARCHAR(36), 
	category_id INTEGER,
	metadata_json JSON NOT NULL, 
	created_at BIGINT NOT NULL, 
	updated_at BIGINT NOT NULL, 
	PRIMARY KEY (session_id), 
	FOREIGN KEY(owner_id) REFERENCES users (id),
	CONSTRAINT fk_sessions_category FOREIGN KEY(category_id) REFERENCES building_categories (id) ON DELETE RESTRICT
)ENGINE=InnoDB CHARSET=utf8mb4 COLLATE utf8mb4_bin;

CREATE INDEX ix_sessions_owner_updated ON conversation_sessions (owner_id, updated_at);
CREATE INDEX ix_sessions_created_id ON conversation_sessions (created_at DESC, session_id);
CREATE INDEX ix_sessions_owner_created_id ON conversation_sessions (owner_id, created_at DESC, session_id);
CREATE INDEX ix_sessions_updated_id ON conversation_sessions (updated_at DESC, session_id DESC);

CREATE TABLE IF NOT EXISTS generation_events (
	request_id VARCHAR(128) NOT NULL, 
	seq INTEGER NOT NULL, 
	payload_json LONGTEXT NOT NULL, 
	created_at BIGINT NOT NULL, 
	PRIMARY KEY (request_id, seq), 
	FOREIGN KEY(request_id) REFERENCES generation_jobs (request_id) ON DELETE CASCADE
)ENGINE=InnoDB CHARSET=utf8mb4 COLLATE utf8mb4_bin;

CREATE TABLE IF NOT EXISTS agent_turns (
	session_id VARCHAR(128) NOT NULL, 
	request_id VARCHAR(128) NOT NULL, 
	position INTEGER NOT NULL, 
	payload_json JSON NOT NULL, 
	PRIMARY KEY (session_id, request_id), 
	FOREIGN KEY(session_id) REFERENCES conversation_sessions (session_id) ON DELETE CASCADE
)ENGINE=InnoDB CHARSET=utf8mb4 COLLATE utf8mb4_bin;

CREATE TABLE IF NOT EXISTS blueprints (
    category_id INTEGER NULL,
    CONSTRAINT fk_blueprints_category FOREIGN KEY (category_id) REFERENCES building_categories (id) ON DELETE RESTRICT,
	filename VARCHAR(255) NOT NULL, 
	session_id VARCHAR(128), 
	owner_id VARCHAR(36), 
	name VARCHAR(255) NOT NULL, 
	elements_count INTEGER NOT NULL, 
	components_count INTEGER NOT NULL, 
	blueprint_json JSON NOT NULL, 
	locked BOOLEAN NOT NULL DEFAULT FALSE,
	locked_at BIGINT,
	locked_by VARCHAR(36),
	created_at BIGINT NOT NULL, 
	updated_at BIGINT NOT NULL, 
	PRIMARY KEY (filename), 
	FOREIGN KEY(session_id) REFERENCES conversation_sessions (session_id) ON DELETE CASCADE, 
	FOREIGN KEY(owner_id) REFERENCES users (id)
)ENGINE=InnoDB CHARSET=utf8mb4 COLLATE utf8mb4_bin;

CREATE INDEX ix_blueprints_owner_updated ON blueprints (owner_id, updated_at);

CREATE INDEX ix_blueprints_session_updated ON blueprints (session_id, updated_at);

CREATE TABLE IF NOT EXISTS conversation_messages (
	session_id VARCHAR(128) NOT NULL, 
	message_id VARCHAR(128) NOT NULL, 
	position INTEGER NOT NULL, 
	payload_json JSON NOT NULL, 
	PRIMARY KEY (session_id, message_id), 
	FOREIGN KEY(session_id) REFERENCES conversation_sessions (session_id) ON DELETE CASCADE
)ENGINE=InnoDB CHARSET=utf8mb4 COLLATE utf8mb4_bin;

CREATE TABLE IF NOT EXISTS design_documents (
	session_id VARCHAR(128) NOT NULL, 
	revision INTEGER NOT NULL, 
	document_json JSON NOT NULL, 
	resolved_json JSON NOT NULL, 
	updated_at BIGINT NOT NULL, 
	PRIMARY KEY (session_id, revision), 
	FOREIGN KEY(session_id) REFERENCES conversation_sessions (session_id) ON DELETE CASCADE
)ENGINE=InnoDB CHARSET=utf8mb4 COLLATE utf8mb4_bin;

-- 对应 langgraph-checkpoint-mysql 3.0.0 的最终表结构，迁移版本 21。
-- checkpoint_ns_hash 由应用计算并绑定，保持 BINARY(16)，无需安装 MySQL MD5 兼容组件。
-- 来源：https://github.com/tjni/langgraph-checkpoint-mysql
-- 后端运行时只检查版本，不自动建表或执行 ALTER。


CREATE TABLE IF NOT EXISTS checkpoint_migrations (
    v INTEGER PRIMARY KEY
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS checkpoints (
    thread_id VARCHAR(150) NOT NULL,
    checkpoint_ns VARCHAR(2000) NOT NULL DEFAULT '',
    checkpoint_ns_hash BINARY(16) NOT NULL,
    checkpoint_id VARCHAR(150) NOT NULL,
    parent_checkpoint_id VARCHAR(150),
    type VARCHAR(150),
    checkpoint JSON NOT NULL,
    metadata JSON NOT NULL DEFAULT ('{}'),
    PRIMARY KEY (thread_id, checkpoint_ns_hash, checkpoint_id),
    KEY checkpoints_thread_id_idx (thread_id),
    KEY checkpoints_checkpoint_id_idx (checkpoint_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS checkpoint_blobs (
    thread_id VARCHAR(150) NOT NULL,
    checkpoint_ns VARCHAR(2000) NOT NULL DEFAULT '',
    checkpoint_ns_hash BINARY(16) NOT NULL,
    channel VARCHAR(150) NOT NULL,
    version VARCHAR(150) NOT NULL,
    type VARCHAR(150) NOT NULL,
    `blob` LONGBLOB,
    PRIMARY KEY (thread_id, checkpoint_ns_hash, channel, version),
    KEY checkpoint_blobs_thread_id_idx (thread_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS checkpoint_writes (
    thread_id VARCHAR(150) NOT NULL,
    checkpoint_ns VARCHAR(2000) NOT NULL DEFAULT '',
    checkpoint_ns_hash BINARY(16) NOT NULL,
    checkpoint_id VARCHAR(150) NOT NULL,
    task_id VARCHAR(150) NOT NULL,
    idx INTEGER NOT NULL,
    channel VARCHAR(150) NOT NULL,
    type VARCHAR(150),
    `blob` LONGBLOB NOT NULL,
    task_path VARCHAR(2000) NOT NULL DEFAULT '',
    PRIMARY KEY (thread_id, checkpoint_ns_hash, checkpoint_id, task_id, idx),
    KEY checkpoint_writes_thread_id_idx (thread_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

INSERT IGNORE INTO checkpoint_migrations (v) VALUES
    (0),(1),(2),(3),(4),(5),(6),(7),(8),(9),(10),
    (11),(12),(13),(14),(15),(16),(17),(18),(19),(20),(21);

CREATE TABLE IF NOT EXISTS operation_receipts (
    id VARCHAR(64) NOT NULL PRIMARY KEY,
    resource VARCHAR(255) NOT NULL DEFAULT '',
    session_id VARCHAR(128) NULL,
    fingerprint VARCHAR(64) NULL
) ENGINE=InnoDB CHARSET=utf8mb4 COLLATE utf8mb4_bin;

CREATE TABLE IF NOT EXISTS audit_logs (
    id VARCHAR(64) NOT NULL PRIMARY KEY,
    actor_id VARCHAR(36) NOT NULL,
    actor_name VARCHAR(64) NOT NULL,
    action VARCHAR(64) NOT NULL,
    resource VARCHAR(255) NOT NULL DEFAULT '',
    session_id VARCHAR(128) NULL,
    request_id VARCHAR(128) NULL,
    details JSON NOT NULL,
    created_at BIGINT NOT NULL,
    INDEX ix_audit_actor_created (actor_id, created_at),
    INDEX ix_audit_action_created (action, created_at),
    INDEX ix_audit_created_id (created_at DESC, id)
) ENGINE=InnoDB CHARSET=utf8mb4 COLLATE utf8mb4_bin;
