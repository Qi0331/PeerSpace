-- PeerSpace 本地状态库 schema v1（所有者：成员 C）
-- 约束来源：AGENTS.md 7.1。表结构属于跨模块契约，修改由 C 提出、A 审批。
-- 库为单机私有：不存放其他设备数据，不上传，不放入 Git（见 .gitignore 的 *.db）。

CREATE TABLE IF NOT EXISTS state_entries (
  namespace TEXT NOT NULL,
  entry_key TEXT NOT NULL,
  json TEXT NOT NULL,
  updated_at INTEGER NOT NULL,
  PRIMARY KEY(namespace, entry_key)
);

CREATE TABLE IF NOT EXISTS history (
  id TEXT NOT NULL,
  kind TEXT NOT NULL,
  direction TEXT NOT NULL,
  peer_id TEXT NOT NULL,
  peer_name TEXT NOT NULL,
  title TEXT NOT NULL,
  state TEXT NOT NULL,
  time INTEGER NOT NULL,
  total_bytes INTEGER NOT NULL,
  network_bytes INTEGER NOT NULL,
  text_content TEXT,
  local_path TEXT,
  PRIMARY KEY(id, kind, direction)
);

CREATE INDEX IF NOT EXISTS idx_history_time ON history(time DESC);
