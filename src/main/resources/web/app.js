const $ = id => document.getElementById(id);

const pages = {
  quick: "快速互传",
  transfer: "传输中心",
  resource: "共享资源",
  sync: "我的订阅",
  history: "历史记录",
  settings: "设置"
};

const NAV_GROUPS = [
  { label: "核心传输", items: ["quick", "transfer"] },
  { label: "共享与同步", items: ["resource", "sync"] },
  { label: "记录与配置", items: ["history", "settings"] }
];

const STATES = {
  WAITING_APPROVAL: { label: "等待确认", tone: "warn" },
  QUEUED:           { label: "排队中",   tone: "neutral" },
  RUNNING:          { label: "传输中",   tone: "blue" },
  PAUSED:           { label: "已暂停",   tone: "warn" },
  INTERRUPTED:      { label: "已中断",   tone: "warn" },
  VERIFYING:        { label: "校验中",   tone: "blue" },
  COMPLETED:        { label: "已完成",   tone: "ok" },
  CANCELLED:        { label: "已取消",   tone: "neutral" },
  REJECTED:         { label: "已拒绝",   tone: "danger" },
  FAILED:           { label: "失败",     tone: "danger" },
  CONFLICT:         { label: "本地冲突", tone: "warn" },
  WAITING:          { label: "等待中",   tone: "neutral" },
  CHECKING:         { label: "检查中",   tone: "blue" },
  UPDATE_AVAILABLE: { label: "有更新",   tone: "warn" },
  SYNCING:          { label: "同步中",   tone: "blue" },
  UP_TO_DATE:       { label: "已是最新", tone: "ok" },
  OFFLINE:          { label: "离线",     tone: "neutral" },
  ERROR:            { label: "出错",     tone: "danger" },
  ACCEPTED:         { label: "已接收",   tone: "ok" },
  PENDING:          { label: "待确认",   tone: "warn" }
};

const TRANSFER_KINDS = {
  QUICK: "快速互传",
  RESOURCE: "共享下载",
  SUBSCRIPTION: "订阅同步"
};

const HISTORY_KINDS = {
  FILE: "文件",
  TEXT: "文本",
  SYNC: "同步"
};

const HISTORY_DIRS = {
  RECEIVE: "我收到",
  SEND: "我发出"
};

const ICONS = {
  quick: '<svg viewBox="0 0 18 18" width="16" height="16" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round"><path d="M15.5 2.5L8.2 9.8"/><path d="M15.5 2.5L10.8 15.5L8.2 9.8L2.5 7.2L15.5 2.5Z"/></svg>',
  transfer: '<svg viewBox="0 0 18 18" width="16" height="16" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round"><path d="M4.5 5.5H14M11 2.8L14 5.5L11 8.2"/><path d="M13.5 12.5H4M7 9.8L4 12.5L7 15.2"/></svg>',
  resource: '<svg viewBox="0 0 18 18" width="16" height="16" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round"><path d="M2.5 5.2A1.7 1.7 0 014.2 3.5H7.2L8.8 5.2H13.8A1.7 1.7 0 0115.5 6.9V13A1.7 1.7 0 0113.8 14.7H4.2A1.7 1.7 0 012.5 13V5.2Z"/></svg>',
  sync: '<svg viewBox="0 0 18 18" width="16" height="16" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round"><path d="M14.5 8A5.6 5.6 0 004.2 5.4L2.8 6.8"/><path d="M2.8 3.6V6.8H6"/><path d="M3.5 10A5.6 5.6 0 0013.8 12.6L15.2 11.2"/><path d="M15.2 14.4V11.2H12"/></svg>',
  history: '<svg viewBox="0 0 18 18" width="16" height="16" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round"><circle cx="9" cy="9" r="6.3"/><path d="M9 5.6V9.2L11.5 10.7"/></svg>',
  settings: '<svg viewBox="0 0 18 18" width="16" height="16" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round"><circle cx="9" cy="9" r="2.3"/><path d="M14.2 9a5.2 5.2 0 00-.1-1l1.5-1.2-1.4-2.4-1.8.6a5.1 5.1 0 00-1.7-1L10.3 2.2H7.7L7.3 4a5.1 5.1 0 00-1.7 1L3.8 4.4 2.4 6.8 3.9 8a5.2 5.2 0 000 2l-1.5 1.2 1.4 2.4 1.8-.6a5.1 5.1 0 001.7 1l.4 1.8h2.6l.4-1.8a5.1 5.1 0 001.7-1l1.8.6 1.4-2.4-1.5-1.2c.1-.3.1-.7.1-1z"/></svg>',
  device: '<svg viewBox="0 0 18 18" width="18" height="18" fill="none" stroke="currentColor" stroke-width="1.65" stroke-linecap="round" stroke-linejoin="round"><rect x="2.5" y="3.5" width="13" height="9" rx="1.6"/><path d="M1.5 14.5H16.5"/></svg>',
  folder: '<svg viewBox="0 0 18 18" width="17" height="17" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round"><path d="M2.2 5A1.5 1.5 0 013.7 3.5H7L8.5 5H14.3A1.5 1.5 0 0115.8 6.5V13A1.5 1.5 0 0114.3 14.5H3.7A1.5 1.5 0 012.2 13V5Z"/></svg>',
  file: '<svg viewBox="0 0 18 18" width="17" height="17" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round"><path d="M4.2 2.5H10.5L13.8 5.8V14.5A1.2 1.2 0 0112.6 15.7H4.2A1.2 1.2 0 013 14.5V3.7A1.2 1.2 0 014.2 2.5Z"/><path d="M10.2 2.5V6H13.8"/></svg>',
  code: '<svg viewBox="0 0 18 18" width="17" height="17" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round"><path d="M6.2 5.5L2.8 9L6.2 12.5M11.8 5.5L15.2 9L11.8 12.5M10 4.2L8 13.8"/></svg>',
  image: '<svg viewBox="0 0 18 18" width="17" height="17" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round"><rect x="2.5" y="3.2" width="13" height="11.6" rx="1.8"/><circle cx="6.5" cy="7" r="1.2"/><path d="M15.5 12.2L11.8 8.6L6.2 14.5"/></svg>',
  archive: '<svg viewBox="0 0 18 18" width="17" height="17" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round"><rect x="2.8" y="3" width="12.4" height="12" rx="1.6"/><path d="M9 3v12M7.6 5.8h2.8M7.6 8.5h2.8M7.6 11.2h2.8"/></svg>',
  doc: '<svg viewBox="0 0 18 18" width="17" height="17" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round"><path d="M4.2 2.5H10.5L13.8 5.8V14.5A1.2 1.2 0 0112.6 15.7H4.2A1.2 1.2 0 013 14.5V3.7A1.2 1.2 0 014.2 2.5Z"/><path d="M6 8.8H11.5M6 11.6H9.8"/></svg>',
  media: '<svg viewBox="0 0 18 18" width="17" height="17" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round"><circle cx="9" cy="9" r="6.3"/><path d="M7.5 6.4L12.1 9L7.5 11.6V6.4Z"/></svg>',
  text: '<svg viewBox="0 0 18 18" width="17" height="17" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round"><path d="M3.2 4.5H14.8M3.2 8.2H14.8M3.2 11.9H10.2"/></svg>',
  upload: '<svg viewBox="0 0 24 24" width="23" height="23" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M12 16V5m0 0l-4 4m4-4l4 4"/><path d="M4 16v2a2.5 2.5 0 002.5 2.5h11A2.5 2.5 0 0020 18v-2"/></svg>',
  arrowUp: '<svg viewBox="0 0 14 14" width="12" height="12" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round"><path d="M7 11V3M3.8 6.2L7 3L10.2 6.2"/></svg>',
  arrowDown: '<svg viewBox="0 0 14 14" width="12" height="12" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round"><path d="M7 3V11M3.8 7.8L7 11L10.2 7.8"/></svg>',
  radar: '<svg viewBox="0 0 22 22" width="20" height="20" fill="none" stroke="currentColor" stroke-width="1.75" stroke-linecap="round" stroke-linejoin="round"><circle cx="11" cy="11" r="2.1"/><path d="M7.8 7.8a4.5 4.5 0 000 6.4M14.2 7.8a4.5 4.5 0 010 6.4"/><path d="M5.2 5.2a8.2 8.2 0 000 11.6M16.8 5.2a8.2 8.2 0 010 11.6"/></svg>',
  plus: '<svg viewBox="0 0 16 16" width="14" height="14" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round"><path d="M8 3.2v9.6M3.2 8h9.6"/></svg>',
  refresh: '<svg viewBox="0 0 16 16" width="14" height="14" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round"><path d="M13 7A5 5 0 003.8 4.8L2.5 6M2.5 3.2V6H5.3"/><path d="M3 9A5 5 0 0012.2 11.2L13.5 10M13.5 12.8V10H10.7"/></svg>',
  warn: '<svg viewBox="0 0 16 16" width="15" height="15" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round"><path d="M8 2.4L14.2 13.2H1.8L8 2.4Z"/><path d="M8 6.4V9.4M8 11.4H8.01"/></svg>',
  check: '<svg viewBox="0 0 16 16" width="15" height="15" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M3.2 8.4L6.4 11.6L12.8 4.8"/></svg>',
  info: '<svg viewBox="0 0 16 16" width="15" height="15" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round"><circle cx="8" cy="8" r="6"/><path d="M8 7.2V11M8 5.2H8.01"/></svg>',
  eye: '<svg viewBox="0 0 16 16" width="14" height="14" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round"><path d="M1.8 8S4.2 3.8 8 3.8 14.2 8 14.2 8 11.8 12.2 8 12.2 1.8 8 1.8 8Z"/><circle cx="8" cy="8" r="1.8"/></svg>',
  copy: '<svg viewBox="0 0 16 16" width="13" height="13" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round"><rect x="5.2" y="5.2" width="8.3" height="8.3" rx="1.6"/><path d="M3.6 10.6H3a1.5 1.5 0 01-1.5-1.5V3A1.5 1.5 0 013 1.5h6.1A1.5 1.5 0 0110.6 3v.6"/></svg>'
};

/* File Type Fingerprint: real extension -> semantic category, icon & monospace ext badge */
const EXT_CODE = new Set(["java","py","js","ts","jsx","tsx","c","cpp","cc","h","hpp","cs","go","rs","kt","swift","rb","php","css","scss","html","htm","xml","json","yml","yaml","toml","sql","sh","bat","ps1","vue","gradle","properties","ini"]);
const EXT_IMAGE = new Set(["png","jpg","jpeg","gif","webp","svg","bmp","ico","tif","tiff","heic","avif"]);
const EXT_ARCHIVE = new Set(["zip","7z","rar","tar","gz","bz2","xz","jar","war","tgz"]);
const EXT_PDF = new Set(["pdf","ppt","pptx"]);
const EXT_DOC = new Set(["md","markdown","txt","doc","docx","xls","xlsx","csv","log","rtf","tex"]);
const EXT_MEDIA = new Set(["mp4","mkv","mov","avi","webm","mp3","wav","flac","aac","ogg","m4a"]);

function fileFingerprint(name, isDirectory = false) {
  if (isDirectory) {
    return { cls: "folder", icon: ICONS.folder, ext: "DIR" };
  }
  const clean = String(name || "").trim();
  const base = clean.split(/[\\/]/).pop() || clean;
  const dot = base.lastIndexOf(".");
  const rawExt = dot > 0 && dot < base.length - 1 ? base.slice(dot + 1).toLowerCase() : "";
  const label = rawExt ? rawExt.slice(0, 5).toUpperCase() : "FILE";

  if (EXT_CODE.has(rawExt))    return { cls: "code",    icon: ICONS.code,    ext: label };
  if (EXT_IMAGE.has(rawExt))   return { cls: "image",   icon: ICONS.image,   ext: label };
  if (EXT_ARCHIVE.has(rawExt)) return { cls: "archive", icon: ICONS.archive, ext: label };
  if (EXT_PDF.has(rawExt))     return { cls: "pdf",     icon: ICONS.doc,     ext: label };
  if (EXT_DOC.has(rawExt))     return { cls: "doc",     icon: ICONS.doc,     ext: label };
  if (EXT_MEDIA.has(rawExt))   return { cls: "media",   icon: ICONS.media,   ext: label };
  return { cls: "file", icon: ICONS.file, ext: label };
}

function fpTile(fp) {
  return `<div class="item-icon fp-${fp.cls}">${fp.icon}</div>`;
}

function fpBadge(fp) {
  return `<span class="ext-badge ext-${fp.cls}">${escapeText(fp.ext)}</span>`;
}

const pending = new Map();
const selected = new Set();
const prevTaskStates = new Map();
const prevSubStates = new Map();
let serial = 0;
let page = "quick";
let mode = "files";
let files = [];
let snapshot = null;
let offset = 0;
let query = "";
let toastTimer = null;
let searchDebounceTimer = null;
let sending = false;
let refreshing = false;
let historyLoading = false;
let browseVersion = 0;
let inspectVersion = 0;
let historyVersion = 0;
let taskFilter = "ALL";
let historyFilter = "ALL";
let historyDirFilter = "ALL";
let historyCache = [];
let historyCacheJson = "";
let resourceTab = "nearby";
let remoteCache = null;
let remoteCacheJson = "";
let remoteOwnerName = "";
let browsing = false;
let inspecting = false;
let settingsDirty = false;
let previewWrap = true;
let pickerData = null;
let pickerTree = null;
let pickerDirMap = new Map();
let pickerExpanded = new Set();
let pickerSelected = new Set();
let pickerQuery = "";
let pendingNavTarget = null;
let pendingSubscribeId = null;
let lastSeenTextId = null;
let latestReceivedTextObj = null;
let userDeselectedSinglePeer = false;
let lastSinglePeerId = null;
let recentHostsMemory = [];

const escapeText = value => String(value ?? "")
  .replaceAll("&", "&amp;")
  .replaceAll("<", "&lt;")
  .replaceAll(">", "&gt;")
  .replaceAll('"', "&quot;");

function bytes(n) {
  let v = Number(n || 0);
  if (v < 0) v = 0;
  let i = 0;
  while (v >= 1024 && i < 4) { v /= 1024; i++; }
  return v.toFixed(i ? 1 : 0) + " " + ["B", "KB", "MB", "GB", "TB"][i];
}

function formatTime(ms) {
  if (!ms) return "—";
  const d = new Date(ms);
  const pad = v => String(v).padStart(2, "0");
  const now = new Date();
  const sameYear = d.getFullYear() === now.getFullYear();
  const datePart = sameYear
    ? `${pad(d.getMonth() + 1)}-${pad(d.getDate())}`
    : `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
  return `${datePart} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`;
}

function friendlyError(err) {
  const raw = String(err?.message ?? err ?? "操作失败，请重试").trim();
  if (!raw) return "操作失败，请重试";
  const lower = raw.toLowerCase();
  if (lower === "transfer complete") return "传输已完成";
  if (lower === "peer rejected offer") return "对方已拒绝或超时未确认";
  if (lower === "cancelled before approval") return "在对方确认前已取消";
  if (lower === "application closed") return "因软件关闭中断，可点击「继续」恢复传输";
  if (lower === "paused" || lower === "paused by user") return "任务已暂停";
  if (lower === "cancelled" || lower === "cancelled by user") return "任务已取消";
  if (lower === "waiting for peer approval") return "等待对方在弹窗中确认接收";
  if (lower.includes("connection refused")) return "无法连接到对方设备：请确认对方已打开 PeerSpace，且 IP 和端口（默认 45455）正确";
  if (lower.includes("timed out") || lower.includes("sockettimeout")) return "连接或等待响应超时，请检查双方是否在同一局域网或防火墙设置";
  if (lower.includes("noroutetohost") || lower.includes("network is unreachable")) return "目标主机不可达，请确认两台电脑连接在同一个局域网/Wi-Fi 下";
  if (lower.includes("unknownhost")) return "地址格式无法解析，请输入正确的 IPv4 地址（例如 192.168.1.10）";
  if (lower.includes("invalid ipv4")) return "请输入有效的 IPv4 地址和端口（1–65535）";
  if (lower.includes("unexpected hello identity")) return "握手校验失败：不能连接本机自身，或目标端口不是有效的 PeerSpace 实例";
  if (lower.includes("not authorized") || lower.includes("rejected")) return "对方未授权或已拒绝该访问请求";
  if (lower.includes("stale source") || lower.includes("source changed")) return "对方源文件在传输期间发生了变动，请重新发起操作";
  if (lower.includes("download directory is not writable")) return "所选下载目录不可写，请更换一个有写入权限的文件夹";
  if (lower.includes("connection reset") || lower.includes("broken pipe")) return "网络连接意外中断，请检查网络后点击「继续」恢复传输";
  if (lower.includes("network closed") || lower.includes("service closed")) return "网络服务已停止，请重新启动软件";
  if (lower.includes("busy") || lower.includes("too many pending")) return "对方当前待处理请求较多，请稍后再试";
  if (lower.includes("invalid text encoding or length")) return "纯文本内容不能为空，且不能超过 64 KiB 上限";
  return raw;
}

function loadRecentHosts() {
  try {
    const raw = window.localStorage?.getItem("peerspace.recentHosts");
    if (raw) {
      const parsed = JSON.parse(raw);
      if (Array.isArray(parsed)) return parsed.slice(0, 5);
    }
  } catch (_) {}
  return recentHostsMemory.slice(0, 5);
}

function saveRecentHost(host, port, name) {
  const entry = { host, port: Number(port), name: name || `${host}:${port}` };
  const prev = loadRecentHosts().filter(x => !(x.host === entry.host && Number(x.port) === entry.port));
  const next = [entry, ...prev].slice(0, 5);
  recentHostsMemory = next;
  try {
    window.localStorage?.setItem("peerspace.recentHosts", JSON.stringify(next));
  } catch (_) {}
}

function primaryLanAddress(s = snapshot) {
  if (!s) return "";
  const hosts = Array.isArray(s.localHosts) && s.localHosts.length ? s.localHosts : [];
  const port = s.localPort || 45455;
  return hosts.length ? `${hosts[0]}:${port}` : "";
}

function primaryAdapterLabel(s = snapshot) {
  if (!s || !Array.isArray(s.localAdapters) || !s.localAdapters.length) return "";
  return s.localAdapters[0].label || "";
}

function stateBadge(stateKey) {
  const info = STATES[stateKey] || { label: stateKey || "未知", tone: "neutral" };
  return `<span class="badge badge-${info.tone}"><span class="badge-dot"></span>${escapeText(info.label)}</span>`;
}

function radarEmptyHtml(title, hint, actionHtml = "") {
  return `<div class="empty-state">
    <div class="radar-stage" aria-hidden="true">
      <span class="radar-ring r1"></span>
      <span class="radar-ring r2"></span>
      <span class="radar-ring r3"></span>
      <div class="radar-core">${ICONS.radar}</div>
    </div>
    <h3>${escapeText(title)}</h3>
    ${hint ? `<p>${escapeText(hint)}</p>` : ""}
    ${actionHtml ? `<div class="empty-action">${actionHtml}</div>` : ""}
  </div>`;
}

function emptyHtml(icon, title, hint = "", actionHtml = "") {
  return `<div class="empty-state">
    <div class="empty-icon">${icon}</div>
    <h3>${escapeText(title)}</h3>
    ${hint ? `<p>${escapeText(hint)}</p>` : ""}
    ${actionHtml ? `<div class="empty-action">${actionHtml}</div>` : ""}
  </div>`;
}

function loadingHtml(text = "正在加载…") {
  return `<div class="empty-state"><div class="spinner"></div><p style="margin-top:12px">${escapeText(text)}</p></div>`;
}

function bindToastButton(btn, action) {
  if (!btn) return;
  if (action) {
    btn.textContent = action.label;
    btn.dataset.act = action.act || "";
    btn.dataset.page = action.page || "";
    btn.dataset.id = action.id || "";
    btn.hidden = false;
  } else {
    btn.hidden = true;
    btn.dataset.act = "";
    btn.dataset.page = "";
    btn.dataset.id = "";
  }
}

function toast(message, type = "info", action = null, action2 = null) {
  clearTimeout(toastTimer);
  const el = $("toast");
  el.className = "toast" + (type && type !== "info" ? " " + type : "");
  $("toastIcon").innerHTML = type === "ok" ? ICONS.check : type === "error" || type === "warn" ? ICONS.warn : ICONS.info;
  $("toastText").textContent = message;
  bindToastButton($("toastAction"), action);
  bindToastButton($("toastAction2"), action2);
  el.hidden = false;
  const hasAction = !!(action || action2);
  toastTimer = setTimeout(() => { el.hidden = true; }, hasAction ? 7500 : 4200);
}

function hideToast() {
  clearTimeout(toastTimer);
  $("toast").hidden = true;
}

function report(e) {
  toast(friendlyError(e), "error");
}

function call(action, args = {}) {
  return new Promise((resolve, reject) => {
    pending.set(++serial, { resolve, reject });
    window.prompt("peerspace", JSON.stringify({ serial, action, args }));
  });
}

function handleDroppedItems(items) {
  const list = Array.isArray(items) ? items : [];
  if (!list.length) return;

  if (page === "quick") {
    call("commitDrop", { mode: "quick" }).then(() => {
      setMode("files");
      toast(`已添加 ${list.length} 项到待发队列`, "ok");
    }).catch(report);
    return;
  }

  const rowsHtml = list.slice(0, 6).map(item =>
    `<div class="drop-preview-row"><span>${escapeText(item.name)}</span><small class="mono">${item.directory ? "文件夹" : bytes(item.size)}</small></div>`
  ).join("") + (list.length > 6 ? `<div class="drop-preview-row"><span>… 另有 ${list.length - 6} 项</span><small></small></div>` : "");

  if (page === "resource" && resourceTab === "mine") {
    dialog(
      "拖入了本地文件",
      `<p style="margin:0;color:var(--text-secondary);line-height:1.6">你当前位于「我的发布」页面，请选择对这 <strong>${list.length}</strong> 项的处理方式：</p>
       <div class="drop-preview-list">${rowsHtml}</div>
       <div class="modal-foot">
         <button class="btn btn-ghost" data-act="close">取消</button>
         <button class="btn btn-soft" data-act="dropToQuick">添加到快速互传</button>
         <button class="btn btn-primary" data-act="dropToPublish">直接发布为共享资源</button>
       </div>`,
      { size: "sm" }
    );
    return;
  }

  if (page === "settings" && settingsDirty) {
    dialog(
      "拖入了本地文件",
      `<p style="margin:0;color:var(--text-secondary);line-height:1.6">你正在编辑设置且尚未保存。要先添加到快速互传并留在设置页，还是保存设置并立即切去发送？</p>
       <div class="drop-preview-list">${rowsHtml}</div>
       <div class="modal-foot">
         <button class="btn btn-ghost" data-act="close">取消</button>
         <button class="btn btn-soft" data-act="dropToQuickStay">加入队列但留在设置</button>
         <button class="btn btn-primary" data-act="dropSaveAndQuick">保存设置并去发送</button>
       </div>`,
      { size: "sm" }
    );
    return;
  }

  call("commitDrop", { mode: "quick" }).then(() => {
    openPage("quick", true);
    setMode("files");
    toast(`已将 ${list.length} 项添加到快速互传`, "ok");
  }).catch(report);
}

function receive(name, data) {
  if (name === "drag") {
    $("dragOverlay").hidden = !data;
    return;
  }
  if (name === "dropped") {
    handleDroppedItems(data);
    return;
  }
  if (name === "files") {
    files = Array.isArray(data) ? data : [];
    renderStagedFiles();
    summary();
    return;
  }
  const [ticket, result, error] = data;
  const task = pending.get(ticket);
  pending.delete(ticket);
  if (task) error ? task.reject(Error(error)) : task.resolve(result);
}

function renderStagedFiles() {
  const wrap = $("sources");
  const hasFiles = files.length > 0;
  $("fileToolbar").hidden = !hasFiles;
  $("clearFilesBtn").hidden = mode !== "files" || !hasFiles;

  if (!hasFiles) {
    wrap.innerHTML = `<div class="dropzone">
      <div class="dropzone-halo"><div class="dropzone-icon">${ICONS.upload}</div></div>
      <h3>将文件或文件夹拖放到窗口中</h3>
      <p>支持多选文件与整个目录，完整保留层级结构</p>
      <div class="dropzone-actions">
        <button class="btn btn-primary btn-sm" data-act="files">选择文件</button>
        <button class="btn btn-soft btn-sm" data-act="folder">选择文件夹</button>
      </div>
    </div>`;
    return;
  }

  wrap.innerHTML = '<div class="staged-list">' + files.map(f => {
    const isDir = !!f.directory;
    const fp = fileFingerprint(f.name, isDir);
    const meta = isDir ? "目录" : bytes(f.size);
    return `<div class="staged-item">
      ${fpTile(fp)}
      <div class="staged-info">
        <div class="staged-title-line">
          <span class="staged-name" title="${escapeText(f.name)}">${escapeText(f.name)}</span>
          ${fpBadge(fp)}
        </div>
        <span class="staged-meta mono">${escapeText(meta)}</span>
      </div>
      <div class="staged-actions">
        ${!isDir ? `<button class="btn btn-ghost btn-xs" data-act="openStagedFile" data-id="${escapeText(f.id)}" title="用系统程序打开查看">打开</button>` : ""}
        <button class="btn btn-ghost btn-icon" data-act="remove" data-id="${escapeText(f.id)}" title="移除">×</button>
      </div>
    </div>`;
  }).join("") + "</div>";
}

function updateTextMeter() {
  const text = $("message").value;
  const size = new Blob([text]).size;
  const el = $("textMeter");
  el.textContent = `${bytes(size)} / 64 KB`;
  el.classList.toggle("warn", size > 52428 && size <= 65536);
  el.classList.toggle("over", size > 65536);
  return size;
}

function summary() {
  const count = selected.size;
  const textSize = mode === "text" ? updateTextMeter() : 0;
  const textEmpty = !$("message").value.length;
  const overLimit = mode === "text" && textSize > 65536;

  if (!count) {
    $("summary").textContent = "请先在左侧选择接收设备";
  } else if (mode === "files") {
    $("summary").textContent = files.length
      ? `已选 ${count} 台设备 · ${files.length} 项（${count * files.length} 个独立任务）`
      : `已选 ${count} 台设备 · 请拖入或选择文件`;
  } else {
    $("summary").textContent = overLimit
      ? "已超出 64 KiB 上限，请分段发送"
      : textEmpty
        ? `已选 ${count} 台设备 · 请输入纯文本`
        : `已选 ${count} 台设备 · 点击右侧「发送文本」`;
  }

  const sendBtn = $("send");
  sendBtn.disabled = sending || !count || (mode === "files" ? !files.length : textEmpty);
  sendBtn.textContent = sending
    ? (mode === "files" ? "正在提交…" : "等待对方确认…")
    : (mode === "files" ? "发送文件" : "发送文本");

  updateSelectAllButton();
  updateTopSubtitle();
}

function updateSelectAllButton() {
  const btn = $("selectAllBtn");
  const peers = snapshot?.peers || [];
  if (!peers.length) {
    btn.hidden = true;
    return;
  }
  btn.hidden = false;
  btn.textContent = peers.every(p => selected.has(p.id)) ? "取消全选" : "全选";
}

function setMode(next) {
  mode = next;
  $("fileArea").hidden = next !== "files";
  $("textAreaWrap").hidden = next !== "text";
  $("message").hidden = next !== "text";
  $("fileMode").classList.toggle("active", next === "files");
  $("textMode").classList.toggle("active", next === "text");
  $("textMeter").hidden = next !== "text";
  $("clearFilesBtn").hidden = next !== "files" || !files.length;
  summary();
  if (next === "text") $("message").focus();
}

function updateTopSubtitle() {
  const sub = $("subtitle");
  const peers = snapshot?.peers || [];
  const tasks = snapshot?.tasks || [];
  const subs = snapshot?.subscriptions || [];
  const mine = snapshot?.mine || [];

  if (page === "quick") {
    sub.textContent = peers.length
      ? `${peers.length} 台设备在线${selected.size ? ` · 已选 ${selected.size} 台` : ""}`
      : "正在局域网广播发现…";
  } else if (page === "transfer") {
    const active = tasks.filter(t => ["RUNNING", "VERIFYING"].includes(t.state));
    const speed = active.reduce((acc, t) => acc + Number(t.bytesPerSecond || 0), 0);
    sub.textContent = active.length
      ? `${active.length} 个传输中 · ${bytes(speed)}/s`
      : tasks.length ? `包含发送与接收任务 · 共 ${tasks.length} 项` : "发送与接收队列空闲";
  } else if (page === "resource") {
    sub.textContent = resourceTab === "nearby"
      ? (peers.length ? `${peers.length} 台在线设备可浏览 · 每 5 秒自动刷新` : "等待发现局域网设备")
      : `本机已发布 ${mine.length} 项`;
  } else if (page === "sync") {
    const conflicts = subs.filter(r => r.state === "CONFLICT").length;
    const updates = subs.filter(r => r.state === "UPDATE_AVAILABLE").length;
    if (!subs.length) sub.textContent = "单向增量同步";
    else if (conflicts) sub.textContent = `${subs.length} 个订阅 · ${conflicts} 项本地冲突`;
    else if (updates) sub.textContent = `${subs.length} 个订阅 · ${updates} 项有更新`;
    else sub.textContent = `${subs.length} 个订阅`;
  } else if (page === "history") {
    const parts = [query ? `搜索：“${query}”` : "每 5 秒自动同步本机记录"];
    if (historyDirFilter !== "ALL") parts.push(HISTORY_DIRS[historyDirFilter] || historyDirFilter);
    if (historyFilter !== "ALL") parts.push(HISTORY_KINDS[historyFilter] || historyFilter);
    sub.textContent = parts.join(" · ");
  } else if (page === "settings") {
    sub.textContent = settingsDirty ? "有未保存的修改" : (snapshot?.settings?.deviceName || "本机偏好");
  }
}

function renderTopActions() {
  const box = $("topActions");
  if (page === "quick") {
    box.innerHTML = `<button class="btn btn-soft btn-sm" data-act="connectDialog">${ICONS.plus}手动连接</button>`;
  } else if (page === "sync") {
    const subs = snapshot?.subscriptions || [];
    box.innerHTML = subs.length
      ? `<button class="btn btn-soft btn-sm" data-act="checkAll">${ICONS.refresh}全部检查</button>`
      : `<button class="btn btn-accent-soft btn-sm" data-page="resource">浏览共享资源</button>`;
  } else if (page === "history") {
    box.innerHTML = `<button class="btn btn-soft btn-sm" data-act="refreshHistory">${ICONS.refresh}刷新</button>`;
  } else {
    box.innerHTML = "";
  }
}

function openPage(next, force = false) {
  if (!pages[next]) return;
  if (!force && page === "settings" && next !== "settings" && settingsDirty) {
    pendingNavTarget = next;
    dialog(
      "设置尚未保存",
      `<p style="margin:0;color:var(--text-secondary);line-height:1.6">当前修改尚未保存，离开后修改将不会生效。是否立即保存？</p>
       <div class="modal-foot">
         <button class="btn btn-ghost" data-act="close">继续编辑</button>
         <button class="btn btn-soft" data-act="discardLeave">不保存离开</button>
         <button class="btn btn-primary" data-act="saveAndLeave">保存并离开</button>
       </div>`,
      { size: "sm" }
    );
    return;
  }
  inspectVersion++;
  page = next;
  for (const key in pages) {
    $(key).hidden = key !== next;
    $("nav-" + key)?.classList.toggle("active", key === next);
  }
  $("title").textContent = pages[next];
  updateTopSubtitle();
  renderTopActions();
  if (next === "history") loadHistory().catch(report);
  if (next === "settings" && snapshot && !settingsDirty) fillSettings(snapshot.settings);
  if (next === "resource" && resourceTab === "nearby" && $("owners").value) {
    browseRemote({ silent: remoteCache !== null }).catch(remoteCache === null ? report : () => {});
  }
  $("content").scrollTop = 0;
}

function fillSettings(s) {
  if (!s) return;
  $("name").value = s.deviceName || "";
  $("path").value = s.downloadDir || "";
  setParallelism(s.parallelism || 2, false);
  $("auto").checked = !!s.autoSyncDefault;
  setSettingsDirty(false);
}

function setParallelism(val, markDirty = true) {
  const v = String(Math.min(4, Math.max(1, Number(val) || 2)));
  $("count").value = v;
  for (const btn of $("countSeg").querySelectorAll(".seg-btn")) {
    btn.classList.toggle("active", btn.dataset.id === v);
  }
  if (markDirty) checkSettingsDirty();
}

function setSettingsDirty(dirty) {
  settingsDirty = dirty;
  $("dirtyHint").hidden = !dirty;
  $("resetSettings").disabled = !dirty;
  call("setDirty", { dirty }).catch(() => {});
  if (page === "settings") updateTopSubtitle();
}

function checkSettingsDirty() {
  if (!snapshot?.settings) return;
  const s = snapshot.settings;
  const dirty = $("name").value !== (s.deviceName || "")
    || $("path").value !== (s.downloadDir || "")
    || Number($("count").value) !== Number(s.parallelism)
    || $("auto").checked !== !!s.autoSyncDefault;
  setSettingsDirty(dirty);
}

function isDeletableTaskState(state) {
  return ["COMPLETED", "CANCELLED", "REJECTED", "FAILED", "CONFLICT"].includes(state);
}

function taskBucket(state) {
  if (["WAITING_APPROVAL", "QUEUED", "RUNNING", "PAUSED", "INTERRUPTED", "VERIFYING"].includes(state)) return "ACTIVE";
  if (state === "COMPLETED") return "DONE";
  return "ISSUE";
}

function renderTasks(tasks, peers) {
  const counts = { ALL: tasks.length, ACTIVE: 0, DONE: 0, ISSUE: 0 };
  let runningCount = 0;
  let totalSpeed = 0;

  for (const t of tasks) {
    counts[taskBucket(t.state)]++;
    if (t.state === "RUNNING" || t.state === "VERIFYING") {
      runningCount++;
      totalSpeed += Number(t.bytesPerSecond || 0);
    }
  }

  for (const k of ["ALL", "ACTIVE", "DONE", "ISSUE"]) $("tf-" + k).textContent = counts[k];
  for (const btn of $("taskFilters").querySelectorAll(".pill")) {
    btn.classList.toggle("active", btn.dataset.id === taskFilter);
  }

  $("transferKpi").innerHTML = runningCount
    ? `<span class="kpi-chip live">进行中 <strong class="mono">${runningCount}</strong></span>
       <span class="kpi-chip live">总速率 <strong class="mono">${bytes(totalSpeed)}/s</strong></span>`
    : `<span class="kpi-chip">共 <strong class="mono">${tasks.length}</strong> 项任务</span>`;

  const PRIORITY = { RUNNING: 0, VERIFYING: 1, QUEUED: 2, WAITING_APPROVAL: 3, PAUSED: 4, INTERRUPTED: 5, COMPLETED: 6, CONFLICT: 7, FAILED: 8, REJECTED: 9, CANCELLED: 10 };
  const sorted = tasks.map((t, idx) => ({ t, idx })).sort((a, b) => {
    const pa = PRIORITY[a.t.state] ?? 99;
    const pb = PRIORITY[b.t.state] ?? 99;
    return pa !== pb ? pa - pb : a.idx - b.idx;
  }).map(x => x.t);
  const visible = taskFilter === "ALL" ? sorted : sorted.filter(t => taskBucket(t.state) === taskFilter);

  if (!tasks.length) {
    return emptyHtml(ICONS.transfer, "暂无传输任务", "你发送给别人或从别人接收/下载的文件任务都会实时显示在这里。",
      '<button class="btn btn-primary btn-sm" data-page="quick">前往快速互传</button>');
  }
  if (!visible.length) {
    return emptyHtml(ICONS.transfer, "当前筛选下没有任务", "切换到「全部」查看其他状态的任务。",
      '<button class="btn btn-soft btn-sm" data-act="taskFilter" data-id="ALL">查看全部任务</button>');
  }

  return visible.map(t => {
    const device = peers.find(p => p.id === t.peerId)?.name || "离线设备";
    const pct = t.totalBytes ? Math.min(100, (100 * t.doneBytes) / t.totalBytes) : (t.state === "COMPLETED" ? 100 : 0);
    const pctText = pct.toFixed(pct === 100 || pct === 0 ? 0 : 1) + "%";
    const isSend = t.direction === "SEND";
    const kindLabel = TRANSFER_KINDS[t.kind] || t.kind || "传输";
    const info = STATES[t.state] || { tone: "neutral" };
    const isFlowing = t.state === "RUNNING" || t.state === "VERIFYING";
    const fillTone = isFlowing ? "flowing" : (info.tone === "blue" ? "" : info.tone);

    const isProbablyDir = t.kind === "SUBSCRIPTION" || !/\.[^./\\]{1,10}$/.test(t.name || "");
    const fp = fileFingerprint(t.name, isProbablyDir);

    let actions = "";
    if (["RUNNING", "QUEUED"].includes(t.state)) {
      actions += `<button class="btn btn-soft btn-xs" data-act="PAUSE" data-id="${escapeText(t.id)}">暂停</button>`;
    }
    if (["PAUSED", "INTERRUPTED"].includes(t.state)) {
      actions += `<button class="btn btn-accent-soft btn-xs" data-act="RESUME" data-id="${escapeText(t.id)}">继续</button>`;
    }
    if (!isDeletableTaskState(t.state)) {
      actions += `<button class="btn btn-danger-ghost btn-xs" data-act="CANCEL" data-id="${escapeText(t.id)}">取消</button>`;
    }
    if (t.state === "COMPLETED") {
      if (!isProbablyDir) {
        actions += `<button class="btn btn-soft btn-xs" data-act="openTaskFile" data-id="${escapeText(t.id)}">打开文件</button>`;
      }
      actions += `<button class="btn btn-accent-soft btn-xs" data-act="openTaskDir" data-id="${escapeText(t.id)}">打开目录</button>`;
    }
    if (isDeletableTaskState(t.state)) {
      actions += `<button class="btn btn-danger-ghost btn-xs" data-act="deleteTaskDialog" data-id="${escapeText(t.id)}">删除</button>`;
    }

    const savedPct = (t.state === "COMPLETED" && t.totalBytes > 0 && t.doneBytes > t.networkBytes)
      ? Math.round((1 - t.networkBytes / t.doneBytes) * 100)
      : 0;
    const savedBadge = savedPct > 0
      ? `<span class="badge badge-ok">块复用节省 ${savedPct}% 流量</span>`
      : "";
    const verifiedBadge = (!isSend && t.state === "COMPLETED")
      ? '<span class="badge badge-ok">SHA-256 校验通过</span>'
      : "";

    const isCancelled = t.state === "CANCELLED";
    const noteTone = t.state === "CONFLICT" ? "warn" : (t.state === "FAILED" || t.state === "REJECTED" ? "danger" : "");
    const speedPart = t.state === "RUNNING" ? `<span>速率 <b class="mono">${bytes(t.bytesPerSecond)}/s</b></span>` : "";
    const cardStateCls = isCancelled ? "state-cancelled" : (t.state === "CONFLICT" ? "state-conflict" : (t.state === "FAILED" ? "state-error" : ""));

    const rawMsg = String(t.message || "").trim();
    const suppressRedundantDoneMsg = t.state === "COMPLETED" && /^transfer complete$/i.test(rawMsg);
    const displayMsg = (!rawMsg || suppressRedundantDoneMsg) ? "" : friendlyError(rawMsg);

    const progressHtml = isCancelled
      ? `<div class="progress-block"><div class="progress-head"><span class="mono">已传 ${bytes(t.doneBytes)} / ${bytes(t.totalBytes)}</span><span class="mono">已取消</span></div></div>`
      : `<div class="progress-block">
          <div class="progress-head">
            <div class="progress-stats">
              <span class="mono">${bytes(t.doneBytes)} / ${bytes(t.totalBytes)}</span>
              ${speedPart}
            </div>
            <strong class="mono">${pctText}</strong>
          </div>
          <div class="progress-track">
            <div class="progress-fill ${fillTone}" style="width:${pct.toFixed(1)}%"></div>
          </div>
        </div>`;

    return `<div class="entity-card ${cardStateCls}">
      <div class="entity-top">
        <div class="entity-main">
          ${fpTile(fp)}
          <div class="entity-body">
            <div class="entity-title-row">
              <span class="entity-title">${escapeText(t.name)}</span>
              ${fpBadge(fp)}
              <span class="dir-chip ${isSend ? "send" : "recv"}">${isSend ? ICONS.arrowUp : ICONS.arrowDown}${isSend ? "发送" : "接收"}</span>
              <span class="tag">${escapeText(kindLabel)}</span>
              ${stateBadge(t.state)}
              ${verifiedBadge}
              ${savedBadge}
            </div>
            <div class="entity-meta">
              <span class="meta-item">${isSend ? "发送至" : "来自"} <strong>${escapeText(device)}</strong></span>
              <span class="meta-item mono">实际网络 ${bytes(t.networkBytes)}</span>
            </div>
          </div>
        </div>
        <div class="entity-actions">${actions}</div>
      </div>

      ${progressHtml}

      ${displayMsg ? `<div class="inline-note ${noteTone}"><span>${ICONS.info}</span><span>${escapeText(displayMsg)}</span></div>` : ""}
    </div>`;
  }).join("");
}

function renderPeers(peers) {
  $("peerCount").textContent = peers.length;
  updateSelectAllButton();

  if (!peers.length) {
    $("peers").innerHTML = radarEmptyHtml(
      "正在寻找附近设备",
      "在同局域网的另一台电脑上打开 PeerSpace，或点击下方「手动连接」输入对方地址。",
      `<button class="btn btn-primary btn-sm" data-act="connectDialog">${ICONS.plus}手动连接</button>`
    );
    return;
  }

  $("peers").innerHTML = peers.map(p => {
    const isSelected = selected.has(p.id);
    return `<label class="peer-card ${isSelected ? "selected" : ""}">
      <div class="peer-icon">${ICONS.device}</div>
      <div class="peer-meta">
        <span class="peer-name">${escapeText(p.name)}</span>
        <span class="peer-addr mono">${escapeText(p.host)}:${p.port}</span>
      </div>
      <input type="checkbox" data-peer="${escapeText(p.id)}" ${isSelected ? "checked" : ""}>
    </label>`;
  }).join("");
}

function renderOwnerControls(peers) {
  const select = $("owners");
  const prev = select.value;

  if (!peers.length) {
    select.innerHTML = '<option value="">暂无在线设备</option>';
    select.disabled = true;
    $("browseBtn").disabled = true;
    $("ownerChips").innerHTML = "";
    resetBrowse();
    return;
  }

  select.disabled = false;
  $("browseBtn").disabled = false;
  select.innerHTML = peers.map(p => `<option value="${escapeText(p.id)}">${escapeText(p.name)} (${escapeText(p.host)}:${p.port})</option>`).join("");

  if (peers.some(p => p.id === prev)) {
    select.value = prev;
  } else {
    select.value = peers[0].id;
    resetBrowse();
    if (page === "resource" && resourceTab === "nearby") {
      act("browse").catch(report);
    }
  }

  renderOwnerChips(peers, select.value);
}

function renderOwnerChips(peers, activeId) {
  const box = $("ownerChips");
  if (peers.length <= 1) {
    box.innerHTML = "";
    return;
  }
  box.innerHTML = peers.map(p =>
    `<button class="peer-chip ${p.id === activeId ? "active" : ""}" data-act="pickOwner" data-id="${escapeText(p.id)}">
      <span class="status-dot online" style="width:6px;height:6px"></span>${escapeText(p.name)}
    </button>`
  ).join("");
}

function renderRemoteList() {
  const list = remoteCache;
  const peers = snapshot?.peers || [];

  if (!peers.length) {
    $("remoteList").innerHTML = radarEmptyHtml(
      "暂无在线设备",
      "发现局域网设备或手动连接后，即可浏览对方发布的共享资源。",
      `<button class="btn btn-soft btn-sm" data-act="connectDialog">${ICONS.plus}手动连接</button>`
    );
    return;
  }
  if (browsing) {
    $("remoteList").innerHTML = loadingHtml("正在获取对方的共享资源列表…");
    return;
  }
  if (list === null) {
    $("remoteList").innerHTML = emptyHtml(
      ICONS.resource,
      "选择设备并浏览共享",
      "点击上方「浏览共享」或切换设备查看公开资源。",
      '<button class="btn btn-primary btn-sm" data-act="browse">立即浏览</button>'
    );
    return;
  }
  if (!list.length) {
    $("remoteList").innerHTML = emptyHtml(
      ICONS.resource,
      "对方暂未发布共享资源",
      `${remoteOwnerName || "该设备"} 当前没有公开可浏览的文件或文件夹。`,
      `<button class="btn btn-soft btn-sm" data-act="browse">${ICONS.refresh}重新刷新</button>`
    );
    return;
  }

  $("remoteList").innerHTML = list.map(r => {
    const isDir = !!r.directory;
    const fp = fileFingerprint(r.name, isDir);
    return `<div class="entity-card">
      <div class="entity-top">
        <div class="entity-main">
          ${fpTile(fp)}
          <div class="entity-body">
            <div class="entity-title-row">
              <span class="entity-title">${escapeText(r.name)}</span>
              ${fpBadge(fp)}
            </div>
            <div class="entity-meta">
              <span class="meta-item mono">${bytes(r.size)}</span>
              <span class="meta-item">修改于 <span class="mono">${formatTime(r.modifiedAt)}</span></span>
            </div>
          </div>
        </div>
        <div class="entity-actions">
          ${isDir
            ? `<button class="btn btn-soft btn-xs" data-act="inspect" data-id="${escapeText(r.id)}">下载指定</button>
               <button class="btn btn-accent-soft btn-xs" data-act="download" data-id="${escapeText(r.id)}">下载全部</button>
               <button class="btn btn-primary btn-xs" data-act="subscribeDialog" data-id="${escapeText(r.id)}">下载全部并订阅</button>`
            : `<button class="btn btn-primary btn-xs" data-act="download" data-id="${escapeText(r.id)}">下载</button>`}
        </div>
      </div>
    </div>`;
  }).join("");
}

function renderPublications(mine) {
  if (!mine.length) {
    $("publications").innerHTML = emptyHtml(
      ICONS.resource,
      "尚未发布共享资源",
      "选择或直接拖入本机文件/文件夹发布到局域网，他人访问内容时仍需你弹窗确认。",
      '<button class="btn btn-primary btn-sm" data-act="publish">发布文件</button> <button class="btn btn-soft btn-sm" data-act="publishFolder">发布文件夹</button>'
    );
    return;
  }

  $("publications").innerHTML = mine.map(r => {
    const isDir = !!r.directory;
    const fp = fileFingerprint(r.name, isDir);
    return `<div class="entity-card">
      <div class="entity-top">
        <div class="entity-main">
          ${fpTile(fp)}
          <div class="entity-body">
            <div class="entity-title-row">
              <span class="entity-title">${escapeText(r.name)}</span>
              ${fpBadge(fp)}
            </div>
            <div class="entity-meta">
              <span class="meta-item mono">${bytes(r.size)}</span>
              <span class="meta-item">更新于 <span class="mono">${formatTime(r.modifiedAt)}</span></span>
            </div>
          </div>
        </div>
        <div class="entity-actions">
          ${!isDir ? `<button class="btn btn-soft btn-xs" data-act="openMineFile" data-id="${escapeText(r.id)}">打开文件</button>` : ""}
          <button class="btn btn-ghost btn-xs" data-act="openMineDir" data-id="${escapeText(r.id)}">打开目录</button>
          <button class="btn btn-danger-ghost btn-xs" data-act="revoke" data-id="${escapeText(r.id)}">取消发布</button>
        </div>
      </div>
    </div>`;
  }).join("");
}

function renderSubscriptions(subs, peers) {
  if (!subs.length) {
    $("subscriptions").innerHTML = emptyHtml(
      ICONS.sync,
      "暂无文件夹订阅",
      "在「共享资源」中对共享文件夹点击「订阅」，即可开启单向增量同步。",
      '<button class="btn btn-primary btn-sm" data-page="resource">浏览共享资源</button>'
    );
    return;
  }

  $("subscriptions").innerHTML = subs.map(r => {
    const ownerPeer = peers.find(p => p.id === r.peerId);
    const isConflict = r.state === "CONFLICT";
    const isError = r.state === "ERROR";
    const isSyncing = r.state === "SYNCING" || r.state === "CHECKING";
    const noteTone = isConflict ? "warn" : isError ? "danger" : "";
    const noteText = r.message || (isConflict ? "检测到本地文件已修改，已跳过覆盖以保护本地数据。点击下方「如何解决冲突」查看步骤。" : "");

    return `<div class="entity-card ${isConflict ? "state-conflict" : isError ? "state-error" : ""}">
      <div class="entity-top">
        <div class="entity-main">
          <div class="item-icon fp-sync">${ICONS.sync}</div>
          <div class="entity-body">
            <div class="entity-title-row">
              <span class="entity-title">${escapeText(r.name)}</span>
              <span class="ext-badge ext-folder">DIR</span>
              ${stateBadge(r.state)}
              <span class="tag">${ownerPeer ? "来源：" + escapeText(ownerPeer.name) : "发布者离线"}</span>
            </div>
            <div class="entity-meta">
              <span class="meta-item">本地：<code class="mono">${escapeText(r.localRoot)}</code></span>
              <span class="meta-item">最近同步：<span class="mono">${r.lastSyncAt ? formatTime(r.lastSyncAt) : "尚未同步"}</span></span>
            </div>
          </div>
        </div>
      </div>

      ${noteText ? `<div class="inline-note ${noteTone}"><span>${isConflict || isError ? ICONS.warn : ICONS.info}</span><span>${escapeText(friendlyError(noteText))}</span></div>` : ""}

      <div class="sub-card-foot">
        <div class="auto-toggle-wrap">
          <button class="toggle-btn ${r.autoUpdate ? "on" : ""}" data-act="auto" data-id="${escapeText(r.id)}" aria-label="切换自动更新"></button>
          <span>${r.autoUpdate ? "自动更新已开启" : "手动更新模式"}</span>
        </div>
        <div class="entity-actions">
          ${isConflict ? `<button class="btn btn-warn-soft btn-xs" data-act="conflictGuide" data-id="${escapeText(r.id)}">如何解决冲突？</button>` : ""}
          <button class="btn btn-ghost btn-xs" data-act="openSubDir" data-id="${escapeText(r.id)}">打开目录</button>
          <button class="btn btn-soft btn-xs" data-act="check" data-id="${escapeText(r.id)}" ${isSyncing ? "disabled" : ""}>检查更新</button>
          <button class="btn btn-primary btn-xs" data-act="sync" data-id="${escapeText(r.id)}" ${isSyncing ? "disabled" : ""}>立即同步</button>
          <button class="btn btn-danger-ghost btn-xs" data-act="unsubscribe" data-id="${escapeText(r.id)}">取消订阅</button>
        </div>
      </div>
    </div>`;
  }).join("");
}

function renderSettingsLanAddrs(s) {
  const box = $("settingsLanAddrs");
  if (!box) return;
  const port = s.localPort || 45455;
  const adapters = Array.isArray(s.localAdapters) && s.localAdapters.length
    ? s.localAdapters
    : (Array.isArray(s.localHosts) && s.localHosts.length
        ? s.localHosts.map(h => ({ label: "局域网", host: h }))
        : [{ label: "本机", host: "127.0.0.1" }]);
  box.innerHTML = adapters.map(a => {
    const addr = `${a.host}:${port}`;
    return `<button type="button" class="addr-chip" data-act="copyAddr" data-id="${escapeText(addr)}" title="实时检测的本机地址，点击复制">
      ${a.label ? `<span class="addr-chip-net">${escapeText(a.label)}</span>` : ""}
      <span>${escapeText(addr)}</span>
      <span class="addr-chip-tag">${ICONS.copy}复制</span>
    </button>`;
  }).join("");
}

function updateNavBadges(s) {
  const peerBadge = $("badge-quick");
  if (s.peers.length > 0) {
    peerBadge.textContent = s.peers.length;
    peerBadge.className = "nav-badge green";
    peerBadge.hidden = false;
  } else {
    peerBadge.hidden = true;
  }

  const activeTasks = s.tasks.filter(t => ["WAITING_APPROVAL", "QUEUED", "RUNNING", "VERIFYING"].includes(t.state)).length;
  const taskBadge = $("badge-transfer");
  if (activeTasks > 0) {
    taskBadge.textContent = activeTasks;
    taskBadge.className = "nav-badge blue";
    taskBadge.hidden = false;
  } else {
    taskBadge.hidden = true;
  }

  const mineBadge = $("badge-resource");
  if (s.mine.length > 0) {
    mineBadge.textContent = s.mine.length;
    mineBadge.className = "nav-badge";
    mineBadge.hidden = false;
  } else {
    mineBadge.hidden = true;
  }

  const syncAlerts = s.subscriptions.filter(r => ["UPDATE_AVAILABLE", "CONFLICT", "ERROR"].includes(r.state));
  const syncBadge = $("badge-sync");
  if (syncAlerts.length > 0) {
    const hasErr = syncAlerts.some(r => r.state === "ERROR");
    syncBadge.textContent = syncAlerts.length;
    syncBadge.className = "nav-badge " + (hasErr ? "red" : "amber");
    syncBadge.hidden = false;
  } else if (s.subscriptions.some(r => r.state === "SYNCING")) {
    syncBadge.textContent = "同步";
    syncBadge.className = "nav-badge blue";
    syncBadge.hidden = false;
  } else {
    syncBadge.hidden = true;
  }
}

function checkLiveNotifications(s) {
  const isFirstLoad = !snapshot;

  if (s.latestText && s.latestText.id) {
    latestReceivedTextObj = s.latestText;
    if (isFirstLoad) {
      lastSeenTextId = s.latestText.id;
    } else if (s.latestText.id !== lastSeenTextId) {
      lastSeenTextId = s.latestText.id;
      toast(
        `已收到来自 ${s.latestText.peerName || "对方设备"} 的文本（已存入历史记录）`,
        "ok",
        { label: "一键复制", act: "copyLatestText" },
        { label: "查看全文", act: "readLatestText" }
      );
      if (page === "history") loadHistory({ silent: true }).catch(() => {});
    }
  }

  for (const t of s.tasks) {
    const prev = prevTaskStates.get(t.id);
    prevTaskStates.set(t.id, t.state);
    if (isFirstLoad || prev === t.state) continue;

    if (t.state === "COMPLETED") {
      if (t.direction === "RECEIVE") {
        toast(`已接收「${t.name}」（SHA-256 校验通过）`, "ok", { label: "打开目录", act: "openTaskDir", id: t.id });
      } else {
        toast(`已发送完成「${t.name}」`, "ok", page !== "transfer" ? { label: "查看传输", page: "transfer" } : null);
      }
      if (page === "history") loadHistory({ silent: true }).catch(() => {});
    } else if (t.state === "REJECTED") {
      toast(`对方已拒绝或超时未确认「${t.name}」`, "warn", page !== "transfer" ? { label: "查看详情", page: "transfer" } : null);
    } else if (t.state === "FAILED") {
      toast(`传输失败「${t.name}」`, "error", page !== "transfer" ? { label: "查看原因", page: "transfer" } : null);
    }
  }

  for (const r of s.subscriptions) {
    const prev = prevSubStates.get(r.id);
    prevSubStates.set(r.id, r.state);
    if (isFirstLoad || prev === r.state) continue;

    if (r.state === "UPDATE_AVAILABLE") {
      toast(`订阅「${r.name}」有新版本可同步`, "warn", page !== "sync" ? { label: "前往同步", page: "sync" } : null);
    } else if (r.state === "CONFLICT") {
      toast(`订阅「${r.name}」存在本地修改冲突，已保护本地文件`, "warn", { label: "如何处理", act: "conflictGuide", id: r.id });
    }
  }
}

function render(s) {
  const changed = key => !snapshot || JSON.stringify(snapshot[key]) !== JSON.stringify(s[key]);

  checkLiveNotifications(s);

  if (!snapshot) fillSettings(s.settings);
  else if (changed("settings") && !settingsDirty) fillSettings(s.settings);
  if (s.localId) {
    const lan = primaryLanAddress(s);
    const label = primaryAdapterLabel(s);
    $("selfId").textContent = lan || ("ID " + s.localId.slice(0, 8));
    $("selfCard").title = lan ? `当前${label || "局域网"}地址 ${lan}（实时获取）· 点击打开设置` : "打开本机设置";
    $("settingsLocalId").textContent = s.localId;
  }
  if (changed("localAdapters") || changed("localHosts") || changed("localPort")) {
    renderSettingsLanAddrs(s);
  }
  $("self").textContent = s.settings.deviceName || "本机";

  if (changed("peers")) {
    for (const id of [...selected]) {
      if (!s.peers.some(p => p.id === id)) selected.delete(id);
    }
    if (s.peers.length === 1) {
      const loneId = s.peers[0].id;
      if (lastSinglePeerId !== loneId) {
        lastSinglePeerId = loneId;
        userDeselectedSinglePeer = false;
      }
      if (selected.size === 0 && !userDeselectedSinglePeer) {
        selected.add(loneId);
      }
    } else {
      lastSinglePeerId = null;
      userDeselectedSinglePeer = false;
    }
    renderPeers(s.peers);
    renderOwnerControls(s.peers);
    summary();
  }

  if (changed("tasks") || changed("peers")) {
    $("tasks").innerHTML = renderTasks(s.tasks, s.peers);
  }

  if (changed("mine")) {
    renderPublications(s.mine);
  }

  if (changed("subscriptions") || changed("peers")) {
    renderSubscriptions(s.subscriptions, s.peers);
    if (page === "sync") renderTopActions();
  }

  updateNavBadges(s);
  snapshot = s;
  updateTopSubtitle();
  if (changed("peers") && page === "resource" && resourceTab === "nearby" && remoteCache === null) {
    renderRemoteList();
  }
}

async function refresh() {
  if (refreshing) return;
  refreshing = true;
  try {
    render(await call("state"));
  } catch (e) {
    report(e);
  } finally {
    refreshing = false;
  }
}

function dialog(title, html, opts = {}) {
  const box = $("modalBox");
  box.className = "modal" + (opts.size ? " modal-" + opts.size : "");
  $("dialogTitle").textContent = title;
  const sub = $("dialogSub");
  if (opts.sub) {
    sub.textContent = opts.sub;
    sub.hidden = false;
  } else {
    sub.hidden = true;
    sub.textContent = "";
  }
  $("dialogHeadActions").innerHTML = opts.headActions || "";
  $("dialog").innerHTML = html;
  $("shade").hidden = false;
  $("dialog").querySelector("input,button,select")?.focus();
}

function closeDialog() {
  inspectVersion++;
  pendingSubscribeId = null;
  pickerData = null;
  pickerTree = null;
  pickerDirMap.clear();
  pickerExpanded.clear();
  pickerSelected.clear();
  pickerQuery = "";
  $("shade").hidden = true;
  $("dialog").innerHTML = "";
  $("dialogHeadActions").innerHTML = "";
}

function resetBrowse() {
  browseVersion++;
  browsing = false;
  remoteCache = null;
  remoteCacheJson = "";
  renderRemoteList();
}

async function browseRemote(opts = {}) {
  const silent = !!opts.silent;
  const ownerId = $("owners").value;
  if (!ownerId) {
    if (!silent) throw Error("请先连接或等待发现局域网设备");
    return;
  }
  if (silent && (browsing || inspecting || !$("shade").hidden || page !== "resource" || resourceTab !== "nearby")) {
    return;
  }
  const peerObj = snapshot?.peers.find(p => p.id === ownerId);
  remoteOwnerName = peerObj ? peerObj.name : "";
  if (!silent) {
    renderOwnerChips(snapshot?.peers || [], ownerId);
  }

  const version = ++browseVersion;
  if (!silent) {
    browsing = true;
    renderRemoteList();
  }
  try {
    const list = await call("browse", { id: ownerId, silent });
    if (version !== browseVersion) return;
    const serialized = JSON.stringify(list);
    const changed = remoteCache === null || serialized !== remoteCacheJson;
    if (!silent) browsing = false;
    remoteCache = list;
    remoteCacheJson = serialized;
    if (!silent || changed) {
      renderRemoteList();
    }
  } catch (e) {
    if (version !== browseVersion) return;
    if (!silent) {
      browsing = false;
      remoteCache = null;
      remoteCacheJson = "";
      renderRemoteList();
      throw e;
    }
  }
}

function renderHistoryItems() {
  const items = historyCache.slice(0, 20);

  for (const btn of $("historyFilters").querySelectorAll(".pill")) {
    btn.classList.toggle("active", btn.dataset.id === historyFilter);
  }
  for (const btn of $("historyDirFilters")?.querySelectorAll(".pill") || []) {
    btn.classList.toggle("active", btn.dataset.id === historyDirFilter);
  }

  if (!items.length) {
    const hasFilter = query || historyFilter !== "ALL" || historyDirFilter !== "ALL";
    $("records").innerHTML = emptyHtml(
      ICONS.history,
      hasFilter ? "没有找到匹配的记录" : "暂无历史记录",
      hasFilter
        ? "当前筛选或搜索条件下没有找到记录，点击下方可查看全部记录。"
        : "完成文件传输、文本发送或文件夹同步后，记录会自动保存在这里。",
      hasFilter ? '<button class="btn btn-soft btn-sm" data-act="resetHistoryFilters">查看全部记录</button>' : ""
    );
    return;
  }

  $("records").innerHTML = items.map(r => {
    const kind = r.kind || "FILE";
    const isSend = r.direction === "SEND";
    const kindLabel = HISTORY_KINDS[kind] || kind;

    let iconHtml = "";
    let extHtml = "";
    if (kind === "TEXT") {
      iconHtml = `<div class="item-icon fp-text">${ICONS.text}</div>`;
    } else if (kind === "SYNC") {
      iconHtml = `<div class="item-icon fp-sync">${ICONS.sync}</div>`;
      extHtml = '<span class="ext-badge ext-folder">DIR</span>';
    } else {
      const isDir = !r.previewable && !/\.[^./\\]{1,10}$/.test(r.title || "");
      const fp = fileFingerprint(r.title, isDir);
      iconHtml = fpTile(fp);
      extHtml = fpBadge(fp);
    }

    let actions = "";
    if (r.text != null) {
      actions += `<button class="btn btn-soft btn-xs" data-act="read" data-id="${escapeText(r.key)}">查看全文</button>`;
      actions += `<button class="btn btn-accent-soft btn-xs" data-act="copy" data-id="${escapeText(r.key)}">复制</button>`;
    } else {
      if (r.previewable && !r.missing) {
        actions += `<button class="btn btn-soft btn-xs" data-act="past" data-id="${escapeText(r.key)}">打开文件</button>`;
      }
      if (r.localPath && !r.missing) {
        actions += `<button class="btn btn-ghost btn-xs" data-act="openHistoryDir" data-id="${escapeText(r.key)}">打开目录</button>`;
      }
    }
    actions += `<button class="btn btn-danger-ghost btn-xs" data-act="deleteHistoryDialog" data-id="${escapeText(r.key)}">删除</button>`;

    const sizeMeta = kind !== "TEXT"
      ? `<span class="meta-item mono">${bytes(r.totalBytes)} · 网络 ${bytes(r.networkBytes)}</span>`
      : "";

    const bodyExtra = r.text != null
      ? `<div class="text-snippet">${escapeText(r.text.length > 180 ? r.text.slice(0, 180) + "…" : r.text)}</div>
         <pre hidden id="record-${escapeText(r.key)}">${escapeText(r.text)}</pre>`
      : r.localPath
        ? `<div class="path-line">
             <span class="mono">${escapeText(r.localPath)}</span>
             ${r.missing ? '<span class="badge badge-warn">本地文件已缺失</span>' : ""}
           </div>`
        : "";

    return `<div class="entity-card row">
      <div class="entity-top">
        <div class="entity-main">
          ${iconHtml}
          <div class="entity-body">
            <div class="entity-title-row">
              <span class="entity-title">${escapeText(r.title)}</span>
              ${extHtml}
              <span class="dir-chip ${isSend ? "send" : "recv"}">${isSend ? ICONS.arrowUp : ICONS.arrowDown}${isSend ? "发送" : "接收"}</span>
              <span class="tag">${escapeText(kindLabel)}</span>
              ${stateBadge(r.state)}
            </div>
            <div class="entity-meta">
              <span class="meta-item mono">${formatTime(r.time)}</span>
              <span class="meta-item">对端：<strong>${escapeText(r.peerName)}</strong></span>
              ${sizeMeta}
            </div>
            ${bodyExtra}
          </div>
        </div>
        <div class="entity-actions">${actions}</div>
      </div>
    </div>`;
  }).join("");
}

async function loadHistory(opts = {}) {
  const silent = !!opts.silent;
  if (silent && historyLoading) return;
  const version = ++historyVersion;
  historyLoading = true;
  if (!silent) {
    $("records").innerHTML = loadingHtml("正在查询历史记录…");
  }
  try {
    const items = await call("history", { query, offset, kind: historyFilter, direction: historyDirFilter });
    if (version !== historyVersion) return;
    const serialized = JSON.stringify(items);
    const changed = serialized !== historyCacheJson;
    historyCache = items;
    historyCacheJson = serialized;
    $("number").textContent = String(1 + offset / 20);
    $("prev").disabled = offset === 0;
    $("next").disabled = items.length <= 20;
    $("clearSearch").hidden = !$("query").value;
    updateTopSubtitle();
    if (!silent || changed) {
      renderHistoryItems();
    }
  } catch (e) {
    if (version !== historyVersion) return;
    if (!silent) {
      $("records").innerHTML = emptyHtml(ICONS.warn, "历史记录加载失败", friendlyError(e),
        `<button class="btn btn-soft btn-sm" data-act="refreshHistory">${ICONS.refresh}重试</button>`);
      throw e;
    }
  } finally {
    if (version === historyVersion) historyLoading = false;
  }
}

/* Text Viewer & Remote Folder File Picker Builders */
function buildCodeViewer(text) {
  const normalized = String(text ?? "").replaceAll("\r\n", "\n");
  const lines = normalized.split("\n");
  if (lines.length > 4000) {
    return `<div class="ql-code-wrap${previewWrap ? " wrapped" : ""}" id="qlCodeWrap"><pre class="ql-plain">${escapeText(normalized)}</pre></div>`;
  }
  const rows = lines.map((line, i) =>
    `<div class="ql-line"><span class="ql-ln">${i + 1}</span><span class="ql-txt">${line === "" ? "\n" : escapeText(line)}</span></div>`
  ).join("");
  return `<div class="ql-code-wrap${previewWrap ? " wrapped" : ""}" id="qlCodeWrap"><div class="ql-lines">${rows}</div></div>`;
}

const NATURAL_COLLATOR = new Intl.Collator("zh-CN", { numeric: true, sensitivity: "base" });

function buildPickerTree(files, rootName) {
  const dirMap = new Map();
  const makeDir = (path, name) => ({ path, name, dirsMap: new Map(), dirs: [], files: [], allPaths: [], totalSize: 0 });
  const root = makeDir("", rootName || "文件夹");

  for (const f of files) {
    const parts = String(f.path || "").split("/").filter(Boolean);
    if (!parts.length) continue;
    const leaf = parts[parts.length - 1];
    let cur = root;
    let prefix = "";
    for (let i = 0; i < parts.length - 1; i++) {
      prefix = prefix ? `${prefix}/${parts[i]}` : parts[i];
      let next = cur.dirsMap.get(parts[i]);
      if (!next) {
        next = makeDir(prefix, parts[i]);
        cur.dirsMap.set(parts[i], next);
        dirMap.set(prefix, next);
      }
      cur = next;
    }
    cur.files.push({ ...f, name: leaf });
  }

  const finalize = node => {
    node.dirs = [...node.dirsMap.values()].sort((a, b) => NATURAL_COLLATOR.compare(a.name, b.name));
    node.files.sort((a, b) => NATURAL_COLLATOR.compare(a.name, b.name));
    const paths = [];
    let size = 0;
    for (const d of node.dirs) {
      finalize(d);
      for (const p of d.allPaths) paths.push(p);
      size += d.totalSize;
    }
    for (const f of node.files) {
      paths.push(f.path);
      size += Number(f.size || 0);
    }
    node.allPaths = paths;
    node.totalSize = size;
  };
  finalize(root);
  return { root, dirMap };
}

function filterPickerTree(node, q) {
  if (!q) return node;
  const selfMatch = node.path && node.name.toLowerCase().includes(q);
  if (selfMatch) return node;
  const matchedDirs = [];
  for (const d of node.dirs) {
    const sub = filterPickerTree(d, q);
    if (sub) matchedDirs.push(sub);
  }
  const matchedFiles = node.files.filter(f => f.name.toLowerCase().includes(q) || f.path.toLowerCase().includes(q));
  if (!matchedDirs.length && !matchedFiles.length) return null;
  const allPaths = [];
  let totalSize = 0;
  for (const d of matchedDirs) {
    for (const p of d.allPaths) allPaths.push(p);
    totalSize += d.totalSize;
  }
  for (const f of matchedFiles) {
    allPaths.push(f.path);
    totalSize += Number(f.size || 0);
  }
  return { ...node, dirs: matchedDirs, files: matchedFiles, allPaths, totalSize };
}

function activePickerTree() {
  if (!pickerTree) return null;
  const q = pickerQuery.trim().toLowerCase();
  return q ? filterPickerTree(pickerTree, q) : pickerTree;
}

function visibleDirTargetPaths(dirPath) {
  const active = activePickerTree();
  if (!active) return [];
  const findDir = node => {
    if (node.path === dirPath) return node.allPaths;
    for (const d of node.dirs) {
      const found = findDir(d);
      if (found) return found;
    }
    return null;
  };
  return findDir(active) || (pickerDirMap.get(dirPath)?.allPaths || []);
}

function updatePickerChrome() {
  if (!pickerData) return;
  const active = activePickerTree();
  const visiblePaths = active ? active.allPaths : [];
  let selectedBytes = 0;
  for (const f of pickerData.files) {
    if (pickerSelected.has(f.path)) selectedBytes += Number(f.size || 0);
  }

  const statsEl = $("pickerStats");
  if (statsEl) {
    statsEl.textContent = `已选 ${pickerSelected.size} / ${pickerData.totalFiles} 项 · ${bytes(selectedBytes)}`;
  }

  const toggleBtn = $("pickerToggleAll");
  if (toggleBtn) {
    const allVisibleSelected = visiblePaths.length > 0 && visiblePaths.every(p => pickerSelected.has(p));
    toggleBtn.textContent = allVisibleSelected ? "取消全选" : (pickerQuery.trim() ? "全选筛选结果" : "全选");
    toggleBtn.disabled = visiblePaths.length === 0;
  }

  const expandBtn = $("pickerToggleExpand");
  if (expandBtn) {
    const hasDirs = pickerDirMap.size > 0;
    expandBtn.hidden = !hasDirs || !!pickerQuery.trim();
    if (hasDirs) {
      const allOpen = pickerExpanded.size >= pickerDirMap.size;
      expandBtn.textContent = allOpen ? "全部折叠" : "全部展开";
    }
  }

  const dlSelBtn = $("pickerDownloadBtn");
  if (dlSelBtn) {
    dlSelBtn.disabled = pickerSelected.size === 0;
    dlSelBtn.textContent = pickerSelected.size > 0 ? `下载选中 (${pickerSelected.size})` : "下载选中";
  }
}

function syncPickerCheckboxes() {
  const listEl = $("pickerList");
  if (!listEl) return;
  for (const cb of listEl.querySelectorAll('input[data-pick-path]')) {
    const isChecked = pickerSelected.has(cb.dataset.pickPath);
    cb.checked = isChecked;
    cb.closest(".picker-row")?.classList.toggle("checked", isChecked);
  }
  for (const cb of listEl.querySelectorAll('input[data-pick-dir]')) {
    const paths = visibleDirTargetPaths(cb.dataset.pickDir);
    let hit = 0;
    for (const p of paths) if (pickerSelected.has(p)) hit++;
    const all = paths.length > 0 && hit === paths.length;
    const partial = hit > 0 && hit < paths.length;
    cb.checked = all;
    cb.indeterminate = partial;
    const row = cb.closest(".picker-dir-row");
    if (row) {
      row.classList.toggle("checked", all);
      row.classList.toggle("partial", partial);
    }
  }
}

function renderPickerBody() {
  const listEl = $("pickerList");
  if (!listEl || !pickerData) return;
  const prevScroll = listEl.scrollTop;
  const active = activePickerTree();
  const isSearching = !!pickerQuery.trim();
  updatePickerChrome();

  if (!active || !active.allPaths.length) {
    listEl.innerHTML = `<div class="empty-state" style="min-height:180px">
      <h3>没有匹配的文件或文件夹</h3>
      <p>换一个关键词试试，或清空搜索框查看全部 ${pickerData.totalFiles} 个文件。</p>
    </div>`;
    return;
  }

  const chevronSvg = '<svg viewBox="0 0 14 14" width="12" height="12" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M5 3.2L9.2 7L5 10.8"/></svg>';
  const rows = [];

  const renderNode = (node, depth) => {
    for (const d of node.dirs) {
      const open = isSearching || pickerExpanded.has(d.path);
      const padLeft = 10 + depth * 20;
      rows.push(`<div class="picker-dir-row" style="padding-left:${padLeft}px">
        <button type="button" class="picker-chevron ${open ? "open" : ""}" data-act="togglePickerDir" data-id="${escapeText(d.path)}" aria-label="${open ? "折叠文件夹" : "展开文件夹"}">${chevronSvg}</button>
        <input type="checkbox" data-pick-dir="${escapeText(d.path)}" title="勾选或取消整个子文件夹">
        <button type="button" class="picker-dir-toggle" data-act="togglePickerDir" data-id="${escapeText(d.path)}" title="${escapeText(d.path)}">
          <span class="picker-dir-icon">${ICONS.folder}</span>
          <span class="picker-dir-name">${escapeText(d.name)}</span>
        </button>
        <span class="picker-meta mono">
          <span>${d.allPaths.length} 项</span>
          <span>${bytes(d.totalSize)}</span>
        </span>
      </div>`);
      if (open) renderNode(d, depth + 1);
    }

    for (const f of node.files) {
      const fp = fileFingerprint(f.name, false);
      const checked = pickerSelected.has(f.path);
      const padLeft = 10 + depth * 20;
      rows.push(`<label class="picker-row ${checked ? "checked" : ""}" style="padding-left:${padLeft}px">
        <span class="picker-leaf-spacer" aria-hidden="true"></span>
        <input type="checkbox" data-pick-path="${escapeText(f.path)}" ${checked ? "checked" : ""}>
        ${fpBadge(fp)}
        <span class="picker-path" title="${escapeText(f.path)}">${escapeText(f.name)}</span>
        <span class="picker-meta mono">
          <span>${bytes(f.size)}</span>
          <span>${formatTime(f.modifiedAt)}</span>
        </span>
      </label>`);
    }
  };

  renderNode(active, 0);
  listEl.innerHTML = rows.join("");
  syncPickerCheckboxes();
  listEl.scrollTop = prevScroll;
}

function openFilePickerDialog(data) {
  pickerData = data;
  const built = buildPickerTree(data.files || [], data.rootName);
  pickerTree = built.root;
  pickerDirMap = built.dirMap;
  pickerExpanded = new Set();
  if (pickerDirMap.size <= 8) {
    for (const p of pickerDirMap.keys()) pickerExpanded.add(p);
  }
  pickerSelected = new Set();
  pickerQuery = "";
  const dirCountText = pickerDirMap.size > 0 ? `${pickerDirMap.size} 个子文件夹 · ` : "";
  const sub = `${remoteOwnerName ? "来源：" + remoteOwnerName + " · " : ""}${dirCountText}共 ${data.totalFiles} 个文件 · 总大小 ${bytes(data.totalBytes)}`;
  dialog(
    `浏览共享文件夹 · ${data.rootName || "文件夹"}`,
    `<div class="picker-bar">
      <div class="picker-search">
        <span class="search-icon" aria-hidden="true">
          <svg viewBox="0 0 16 16" width="14" height="14" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round"><circle cx="7" cy="7" r="4.8"/><path d="M10.6 10.6L14 14"/></svg>
        </span>
        <input id="pickerQuery" type="search" placeholder="搜索文件名或子文件夹名…">
      </div>
      <div class="picker-bar-right">
        <span class="picker-stats mono" id="pickerStats">已选 0 / ${data.totalFiles} 项 · 0 B</span>
        <button type="button" class="btn btn-ghost btn-xs" id="pickerToggleExpand" data-act="pickerToggleExpand" hidden>全部展开</button>
        <button type="button" class="btn btn-soft btn-xs" id="pickerToggleAll" data-act="pickerToggleAll">全选</button>
      </div>
    </div>
    <div class="picker-list" id="pickerList"></div>
    <div class="picker-foot">
      <span class="picker-foot-hint">支持按文件夹层级展开与整目录联动勾选；单选文件直存默认下载目录，多选保留原有子目录结构。</span>
      <div class="picker-foot-actions">
        <button class="btn btn-ghost" data-act="close">取消</button>
        <button class="btn btn-soft" data-act="downloadAllFromPicker">下载全部 (${data.totalFiles})</button>
        <button class="btn btn-primary" id="pickerDownloadBtn" data-act="downloadPicked" disabled>下载选中</button>
      </div>
    </div>`,
    { size: "wide", sub }
  );
  renderPickerBody();
  const qInput = $("pickerQuery");
  if (qInput) {
    qInput.addEventListener("input", () => {
      pickerQuery = qInput.value;
      renderPickerBody();
    });
  }
  const listEl = $("pickerList");
  if (listEl) {
    listEl.addEventListener("change", e => {
      const target = e.target;
      if (target?.dataset?.pickPath) {
        if (target.checked) pickerSelected.add(target.dataset.pickPath);
        else pickerSelected.delete(target.dataset.pickPath);
        syncPickerCheckboxes();
        updatePickerChrome();
      } else if (target?.dataset?.pickDir) {
        const paths = visibleDirTargetPaths(target.dataset.pickDir);
        if (target.checked) paths.forEach(p => pickerSelected.add(p));
        else paths.forEach(p => pickerSelected.delete(p));
        syncPickerCheckboxes();
        updatePickerChrome();
      }
    });
  }
}

async function send() {
  if (sending) return;
  const isText = mode === "text";
  const text = $("message").value;
  if (isText && new Blob([text]).size > 65536) {
    throw Error("文本超过 64 KiB 上限，请分段发送");
  }
  const jobMeta = [];
  const jobs = [];
  const fileSnapshot = [...files];
  for (const id of selected) {
    if (isText) {
      jobs.push(call("text", { id, text }));
      jobMeta.push({ peerId: id, fileId: null });
    } else {
      for (const f of fileSnapshot) {
        jobs.push(call("send", { id, file: f.id }));
        jobMeta.push({ peerId: id, fileId: f.id });
      }
    }
  }
  sending = true;
  summary();
  toast(isText ? "已发送文本请求，等待对方在弹窗中确认…" : "正在提交传输任务…", "info");
  const results = await Promise.allSettled(jobs);
  sending = false;
  summary();

  const failed = results.filter(r => r.status === "rejected");
  const refused = results.filter(r => r.status === "fulfilled" && r.value === false).length;
  const okCount = jobs.length - failed.length - refused;

  if (!isText && okCount > 0) {
    const failedFileIds = new Set();
    results.forEach((res, idx) => {
      if (res.status === "rejected" && jobMeta[idx].fileId) failedFileIds.add(jobMeta[idx].fileId);
    });
    for (const f of fileSnapshot) {
      if (!failedFileIds.has(f.id)) {
        await call("remove", { id: f.id }).catch(() => {});
      }
    }
  }

  const msg = (isText ? "已接收 " : "已提交 ") + okCount + " / " + jobs.length
    + (refused ? "，拒绝或超时 " + refused : "")
    + (failed.length ? "，失败 " + failed.length + "（" + friendlyError(failed[0].reason) + "）" : "");

  const type = failed.length || refused === jobs.length ? "warn" : "ok";
  toast(msg, type, !isText && okCount > 0 ? { label: "查看传输中心", page: "transfer" } : null);
  if (isText && okCount > 0 && !failed.length && !refused) {
    $("message").value = "";
    summary();
  }
}

function openConnectDialog() {
  const lan = primaryLanAddress();
  const label = primaryAdapterLabel();
  const recent = loadRecentHosts();
  const selfBanner = lan
    ? `<div class="self-addr-banner">
         <div class="self-addr-meta">
           <small>本机当前${label ? ` ${escapeText(label)} ` : "局域网"}地址（实时检测，可发给对方反向直连）</small>
           <strong class="mono">${escapeText(lan)}</strong>
         </div>
         <button type="button" class="btn btn-soft btn-xs" data-act="copyAddr" data-id="${escapeText(lan)}">${ICONS.copy}复制</button>
       </div>`
    : "";
  const recentHtml = recent.length
    ? `<div class="recent-block">
         <span class="recent-label">最近连接过</span>
         <div class="recent-chips">
           ${recent.map(r => `<button type="button" class="recent-chip" data-act="fillRecentHost" data-id="${escapeText(r.host + "|" + r.port)}">
             <span>${escapeText(r.name)}</span><span class="mono" style="opacity:.75">${escapeText(r.host)}:${r.port}</span>
           </button>`).join("")}
         </div>
       </div>`
    : "";

  dialog("手动连接设备",
    `${selfBanner}${recentHtml}
    <div class="form-field">
      <label for="host">对方 IPv4 地址</label>
      <input id="host" class="mono" placeholder="例如 192.168.1.10 或 127.0.0.1">
    </div>
    <div class="form-field">
      <label for="port">TCP 端口</label>
      <input type="number" id="port" class="mono" value="45455" min="1" max="65535">
    </div>
    <div class="modal-foot">
      <button class="btn btn-ghost" data-act="close">取消</button>
      <button class="btn btn-primary" data-act="connect">发起连接</button>
    </div>`,
    { size: "sm", sub: "若局域网屏蔽 UDP 广播，可直接输入对方 IPv4 地址握手直连" }
  );
}

function openSubscribeDialog(resourceId) {
  const res = (remoteCache || []).find(r => r.id === resourceId);
  if (!res) return report("未找到该共享文件夹，请先刷新列表");
  pendingSubscribeId = resourceId;
  const defaultAuto = !!(snapshot?.settings?.autoSyncDefault);
  const fp = fileFingerprint(res.name, true);
  dialog(
    "订阅共享文件夹",
    `<div class="sub-form-card">
      ${fpTile(fp)}
      <div style="min-width:0;flex:1">
        <strong style="overflow:hidden;text-overflow:ellipsis;white-space:nowrap">${escapeText(res.name)}</strong>
        <small>来源：${escapeText(remoteOwnerName || "对端设备")} · 大小 ${bytes(res.size)}</small>
      </div>
    </div>
    <div class="form-field">
      <label for="subDirInput">同步到本地哪个文件夹？</label>
      <div class="path-pick-row">
        <input id="subDirInput" class="mono" placeholder="请点击右侧选择本地保存目录…">
        <button type="button" class="btn btn-soft btn-sm" data-act="pickSubDir">选择目录…</button>
      </div>
    </div>
    <div class="switch-inline-row">
      <div>
        <strong>检测到更新时自动同步</strong>
        <small>关闭则只提醒「有更新」，由你手动点同步</small>
      </div>
      <label class="switch-toggle">
        <input type="checkbox" id="subAutoCheck" ${defaultAuto ? "checked" : ""}>
        <span class="switch-track"></span>
      </label>
    </div>
    <p class="modal-note">单向增量同步仅从对方拉取变化的数据块；如果你修改了本地文件，系统会标为「本地冲突」而绝不覆盖你的改动。</p>
    <div class="modal-foot">
      <button class="btn btn-ghost" data-act="close">取消</button>
      <button class="btn btn-primary" data-act="confirmSubscribe">发起订阅申请</button>
    </div>`,
    { size: "sm", sub: "发起后需等待对方弹窗点击「允许」" }
  );
}

function openConflictGuide(subId) {
  const sub = (snapshot?.subscriptions || []).find(r => r.id === subId);
  if (!sub) return;
  dialog(
    "如何解决本地修改冲突？",
    `<p style="margin:0;color:var(--text-secondary);line-height:1.6">
      PeerSpace 发现本地文件夹 <strong>${escapeText(sub.name)}</strong> 里有你修改过的内容。为防止覆盖你的个人修改，已自动暂停本次同步。
    </p>
    ${sub.message ? `<p class="modal-note warn">${escapeText(sub.message)}</p>` : ""}
    <div class="conflict-steps">
      <div class="conflict-step">
        <span class="step-num">1</span>
        <div>
          <strong>打开本地文件夹检查冲突文件</strong>
          <p>点击下方「打开本地目录」，找到提示里的冲突文件，把它重命名或移动到别处做好备份（若不需要本地改动也可直接删除）。</p>
        </div>
      </div>
      <div class="conflict-step">
        <span class="step-num">2</span>
        <div>
          <strong>重新同步恢复最新状态</strong>
          <p>处理完毕后，点击下方「重新同步」，软件会以增量分块方式安全拉取远端最新版本。</p>
        </div>
      </div>
    </div>
    <div class="modal-foot">
      <button class="btn btn-ghost" data-act="close">稍后处理</button>
      <button class="btn btn-soft" data-act="openSubDir" data-id="${escapeText(sub.id)}">打开本地目录</button>
      <button class="btn btn-primary" data-act="syncAfterConflict" data-id="${escapeText(sub.id)}">已处理，重新同步</button>
    </div>`,
    { size: "sm" }
  );
}

function openHelpDialog() {
  const lan = primaryLanAddress();
  const label = primaryAdapterLabel();
  dialog(
    "PeerSpace 使用指南",
    `<div class="help-grid">
      <div class="help-card">
        <h4>1. 找不到附近设备怎么办？</h4>
        <p>请确认两台电脑连在同一个 Wi-Fi / 校园网或手机热点下。若网络屏蔽了 UDP 广播，点击右上角「手动连接」，输入对方本机地址${lan ? `（你当前${label ? ` ${escapeText(label)} ` : ""}实时地址为 <code class="mono">${escapeText(lan)}</code>）` : ""}即可直连。</p>
      </div>
      <div class="help-card">
        <h4>2. 收到文件和纯文本去哪找？</h4>
        <p>收到的文件存在「设置 → 默认下载目录」，收到的纯文本保存在本机数据库中；在「历史记录」里切换「我收到」和「文件 / 文本」即可随时查看全文、打开文件/目录、一键复制或删除记录。</p>
      </div>
      <div class="help-card">
        <h4>3. 下载指定、下载全部与订阅的区别</h4>
        <p>「下载指定」可浏览共享文件夹目录并自由勾选想下的文件（一次性）；「下载全部」一次性下完整个文件夹；「下载全部并订阅」则会持续追踪对方变化，增量同步最新内容且保护你本地的修改。</p>
      </div>
      <div class="help-card">
        <h4>4. 拖拽发送与安全确认</h4>
        <p>直接将文件或文件夹拖入窗口即可快速发送或发布；接收文件/文本、下载共享资源和订阅均需对方在弹窗中点击「允许」（60 秒超时自动拒绝）。</p>
      </div>
    </div>
    <div class="modal-foot">
      ${lan ? `<button class="btn btn-soft" data-act="copyAddr" data-id="${escapeText(lan)}">${ICONS.copy}复制本机实时地址</button>` : ""}
      <button class="btn btn-primary" data-act="close">知道了</button>
    </div>`,
    { size: "wide", sub: "局域网零服务器点对点文件共享与文件夹增量同步" }
  );
}

async function act(action, id) {
  switch (action) {
    case "settingsPage": return openPage("settings");
    case "textMode": return setMode("text");
    case "filesMode": return setMode("files");
    case "send": return send();
    case "close": return closeDialog();
    case "dismissToast": return hideToast();
    case "helpDialog": return openHelpDialog();
    case "connectDialog": return openConnectDialog();
    case "subscribeDialog": return openSubscribeDialog(id);
    case "conflictGuide": return openConflictGuide(id);

    case "copyAddr": {
      const ok = await call("copyPlain", { text: id });
      return toast(ok ? `已复制地址：${id}` : "复制失败", ok ? "ok" : "error");
    }

    case "togglePickerDir": {
      if (pickerExpanded.has(id)) pickerExpanded.delete(id);
      else pickerExpanded.add(id);
      renderPickerBody();
      return;
    }

    case "pickerToggleExpand": {
      const allOpen = pickerExpanded.size >= pickerDirMap.size;
      pickerExpanded.clear();
      if (!allOpen) {
        for (const p of pickerDirMap.keys()) pickerExpanded.add(p);
      }
      renderPickerBody();
      return;
    }

    case "pickerToggleAll": {
      const active = activePickerTree();
      const visiblePaths = active ? active.allPaths : [];
      const allSelected = visiblePaths.length > 0 && visiblePaths.every(p => pickerSelected.has(p));
      if (allSelected) visiblePaths.forEach(p => pickerSelected.delete(p));
      else visiblePaths.forEach(p => pickerSelected.add(p));
      syncPickerCheckboxes();
      updatePickerChrome();
      return;
    }

    case "downloadPicked": {
      const paths = [...pickerSelected];
      if (!paths.length) throw Error("请至少勾选一个要下载的文件");
      await call("downloadSelected", { paths, all: false });
      closeDialog();
      toast(`已提交下载选中的 ${paths.length} 个文件`, "ok", { label: "查看传输中心", page: "transfer" });
      break;
    }

    case "downloadAllFromPicker": {
      const total = pickerData?.totalFiles || 0;
      await call("downloadSelected", { all: true });
      closeDialog();
      toast(`已提交下载全部 ${total} 个文件`, "ok", { label: "查看传输中心", page: "transfer" });
      break;
    }

    case "copyLatestText": {
      if (!latestReceivedTextObj?.text) return;
      const ok = await call("copyPlain", { text: latestReceivedTextObj.text });
      hideToast();
      return toast(ok ? "已将刚收到的文本复制到剪贴板" : "复制失败", ok ? "ok" : "error");
    }

    case "readLatestText": {
      if (!latestReceivedTextObj?.text) return;
      hideToast();
      const text = latestReceivedTextObj.text;
      const lineCount = text.split(/\r?\n/).length;
      previewWrap = true;
      return dialog("刚收到的纯文本",
        `<div class="ql-bar">
          <div class="ql-meta"><span class="tag">来自 ${escapeText(latestReceivedTextObj.peerName || "对方设备")}</span><span class="mono">${bytes(new Blob([text]).size)}</span><span class="mono">${lineCount} 行</span></div>
          <div class="ql-tools"><button class="btn btn-soft btn-xs" id="qlWrapBtn" data-act="togglePreviewWrap">${previewWrap ? "取消换行" : "自动换行"}</button></div>
        </div>
        ${buildCodeViewer(text)}
        <div class="modal-foot">
          <button class="btn btn-ghost" data-act="close">关闭</button>
          <button class="btn btn-primary" data-act="copyLatestText">复制全部文本</button>
        </div>`,
        { size: "wide" }
      );
    }

    case "fillRecentHost": {
      const [h, p] = String(id || "").split("|");
      if ($("host")) $("host").value = h || "";
      if ($("port")) $("port").value = p || "45455";
      $("host")?.focus();
      return;
    }

    case "pickSubDir": {
      const path = await call("subDirectory");
      if (path && $("subDirInput")) $("subDirInput").value = path;
      return;
    }

    case "confirmSubscribe": {
      const targetId = pendingSubscribeId;
      const dir = ($("subDirInput")?.value || "").trim();
      const auto = !!($("subAutoCheck")?.checked);
      if (!targetId) return closeDialog();
      if (!dir) throw Error("请先选择本地保存目录");
      closeDialog();
      toast("已发送订阅授权申请，等待对方在弹窗中确认…", "info");
      if (await call("subscribe", { id: targetId, dir, auto })) {
        toast("已获得授权并建立文件夹订阅", "ok", { label: "查看我的订阅", page: "sync" });
      } else {
        hideToast();
      }
      break;
    }

    case "syncAfterConflict": {
      closeDialog();
      toast("正在重新检查并同步…", "info");
      await call("sync", { id });
      break;
    }

    case "dropToQuick": {
      const count = await call("commitDrop", { mode: "quick" });
      closeDialog();
      openPage("quick", true);
      setMode("files");
      toast(`已添加 ${count} 项到快速互传`, "ok");
      return;
    }

    case "dropToQuickStay": {
      const count = await call("commitDrop", { mode: "quick" });
      closeDialog();
      toast(`已将 ${count} 项加入快速互传队列，你可以继续完成设置`, "ok");
      return;
    }

    case "dropSaveAndQuick": {
      const name = $("name").value.trim();
      const path = $("path").value.trim();
      if (!name) throw Error("设备名称不能为空");
      if (!path) throw Error("默认下载目录不能为空");
      await call("settings", { name, path, count: +$("count").value, auto: $("auto").checked });
      setSettingsDirty(false);
      const count = await call("commitDrop", { mode: "quick" });
      closeDialog();
      openPage("quick", true);
      setMode("files");
      toast(`设置已保存，并已添加 ${count} 项到快速互传`, "ok");
      break;
    }

    case "dropToPublish": {
      closeDialog();
      toast("正在扫描并发布共享资源…", "info");
      const count = await call("commitDrop", { mode: "publish" });
      toast(`已成功发布 ${count} 项共享资源`, "ok");
      break;
    }

    case "togglePreviewWrap": {
      previewWrap = !previewWrap;
      $("qlCodeWrap")?.classList.toggle("wrapped", previewWrap);
      const btn = $("qlWrapBtn");
      if (btn) btn.textContent = previewWrap ? "取消换行" : "自动换行";
      return;
    }

    case "toggleSelectAll": {
      const peers = snapshot?.peers || [];
      const allSelected = peers.every(p => selected.has(p.id));
      if (allSelected) {
        selected.clear();
        if (peers.length === 1) userDeselectedSinglePeer = true;
      } else {
        peers.forEach(p => selected.add(p.id));
        userDeselectedSinglePeer = false;
      }
      renderPeers(peers);
      summary();
      return;
    }

    case "clearFiles": {
      if (files.length >= 2) {
        return dialog(
          "确认清空待发队列？",
          `<p style="margin:0;color:var(--text-secondary);line-height:1.6">当前队列中共有 <strong>${files.length}</strong> 项文件/文件夹，清空后需重新拖入或选择（不会删除你硬盘上的原文件）。</p>
           <div class="modal-foot">
             <button class="btn btn-ghost" data-act="close">取消</button>
             <button class="btn btn-danger" data-act="confirmClearFiles">确认清空</button>
           </div>`,
          { size: "sm" }
        );
      }
      await call("clearFiles");
      return;
    }

    case "confirmClearFiles":
      await call("clearFiles");
      closeDialog();
      toast("已清空待发队列", "ok");
      return;

    case "connect": {
      const host = $("host").value.trim();
      const port = Number($("port").value);
      if (!host) throw Error("请输入对方 IPv4 地址");
      if (!Number.isInteger(port) || port < 1 || port > 65535) throw Error("请输入有效端口（1–65535）");
      const device = await call("connect", { host, port });
      saveRecentHost(host, port, device.name);
      selected.add(device.id);
      closeDialog();
      snapshot = null;
      toast("已连接设备：" + device.name, "ok");
      break;
    }

    case "files":
    case "folder":
    case "remove":
      await call(action, { id });
      return;

    case "taskFilter":
      taskFilter = id || "ALL";
      if (snapshot) $("tasks").innerHTML = renderTasks(snapshot.tasks, snapshot.peers);
      return;

    case "PAUSE":
    case "RESUME":
      await call("control", { id, control: action });
      break;

    case "CANCEL": {
      const task = (snapshot?.tasks || []).find(t => t.id === id);
      const pct = task && task.totalBytes ? Math.round((100 * task.doneBytes) / task.totalBytes) : 0;
      return dialog(
        "确认取消传输任务？",
        `<p style="margin:0;color:var(--text-secondary);line-height:1.6">取消 <strong>${escapeText(task?.name || "该任务")}</strong>${pct > 0 ? `（当前进度 ${pct}%）` : ""} 将立刻停止传输并清理未完成的临时文件，且无法继续恢复。</p>
         <div class="modal-foot">
           <button class="btn btn-ghost" data-act="close">继续传输</button>
           <button class="btn btn-danger" data-act="confirmCancelTask" data-id="${escapeText(id)}">确认取消</button>
         </div>`,
        { size: "sm" }
      );
    }

    case "confirmCancelTask":
      await call("control", { id, control: "CANCEL" });
      closeDialog();
      toast("已取消传输任务", "ok");
      break;

    case "deleteTaskDialog": {
      const task = (snapshot?.tasks || []).find(t => t.id === id);
      return dialog(
        "确认永久删除该传输记录？",
        `<p style="margin:0;color:var(--text-secondary);line-height:1.6">确定将 <strong>${escapeText(task?.name || "该任务")}</strong> 从「传输中心」永久删除吗？</p>
         <p class="modal-note warn">此操作不可撤销；仅删除传输中心里的任务记录，不会删除你硬盘上的文件，也不会删除「历史记录」里的总账本。</p>
         <div class="modal-foot">
           <button class="btn btn-ghost" data-act="close">取消</button>
           <button class="btn btn-danger" data-act="confirmDeleteTask" data-id="${escapeText(id)}">永久删除</button>
         </div>`,
        { size: "sm" }
      );
    }

    case "confirmDeleteTask":
      await call("deleteTask", { id });
      closeDialog();
      toast("已永久删除该传输记录", "ok");
      break;

    case "directory": {
      const path = await call(action);
      if (path) {
        $("path").value = path;
        checkSettingsDirty();
      }
      return;
    }

    case "setCount":
      setParallelism(id, true);
      return;

    case "resetSettings":
      if (snapshot) fillSettings(snapshot.settings);
      return;

    case "save": {
      const name = $("name").value.trim();
      const path = $("path").value.trim();
      if (!name) throw Error("设备名称不能为空");
      if (!path) throw Error("默认下载目录不能为空");
      await call("settings", { name, path, count: +$("count").value, auto: $("auto").checked });
      setSettingsDirty(false);
      toast("设置已保存并立即生效", "ok");
      break;
    }

    case "saveAndLeave": {
      const target = pendingNavTarget;
      const name = $("name").value.trim();
      const path = $("path").value.trim();
      if (!name) throw Error("设备名称不能为空");
      if (!path) throw Error("默认下载目录不能为空");
      await call("settings", { name, path, count: +$("count").value, auto: $("auto").checked });
      setSettingsDirty(false);
      pendingNavTarget = null;
      closeDialog();
      toast("设置已保存", "ok");
      await refresh();
      if (target) openPage(target, true);
      return;
    }

    case "discardLeave": {
      const target = pendingNavTarget;
      pendingNavTarget = null;
      if (snapshot) fillSettings(snapshot.settings);
      closeDialog();
      if (target) openPage(target, true);
      return;
    }

    case "openSubDir":
    case "openHistoryDir":
    case "openTaskDir":
    case "openMineDir":
      await call(action, { id });
      return;

    case "prev":
      offset = Math.max(0, offset - 20);
      return loadHistory();

    case "next":
      offset += 20;
      return loadHistory();

    case "search":
      clearTimeout(searchDebounceTimer);
      offset = 0;
      query = $("query").value;
      return loadHistory();

    case "clearSearch":
      clearTimeout(searchDebounceTimer);
      $("query").value = "";
      $("clearSearch").hidden = true;
      offset = 0;
      query = "";
      return loadHistory();

    case "resetHistoryFilters":
      clearTimeout(searchDebounceTimer);
      $("query").value = "";
      $("clearSearch").hidden = true;
      offset = 0;
      query = "";
      historyFilter = "ALL";
      historyDirFilter = "ALL";
      return loadHistory();

    case "refreshHistory":
      return loadHistory();

    case "historyFilter":
      historyFilter = id || "ALL";
      offset = 0;
      return loadHistory();

    case "historyDir":
      historyDirFilter = id || "ALL";
      offset = 0;
      return loadHistory();

    case "deleteHistoryDialog": {
      const rec = historyCache.find(h => h.key === id);
      const isText = rec?.text != null;
      return dialog(
        "确认永久删除该历史记录？",
        `<p style="margin:0;color:var(--text-secondary);line-height:1.6">确定将 <strong>${escapeText(rec?.title || "该记录")}</strong> 从「历史记录」中永久删除吗？</p>
         <p class="modal-note warn">${isText
           ? "此操作不可撤销；删除后该条纯文本内容将无法在历史记录中找回。"
           : "此操作不可撤销；仅删除软件里的历史记录，不会删除你硬盘上的文件。"}</p>
         <div class="modal-foot">
           <button class="btn btn-ghost" data-act="close">取消</button>
           <button class="btn btn-danger" data-act="confirmDeleteHistory" data-id="${escapeText(id)}">永久删除</button>
         </div>`,
        { size: "sm" }
      );
    }

    case "confirmDeleteHistory": {
      const visibleCount = historyCache.slice(0, 20).length;
      await call("deleteHistory", { id });
      closeDialog();
      if (offset > 0 && visibleCount <= 1) {
        offset = Math.max(0, offset - 20);
      }
      historyCacheJson = "";
      toast("已永久删除该历史记录", "ok");
      await loadHistory({ silent: true });
      break;
    }

    case "copy": {
      const ok = await call("copy", { id });
      return toast(ok ? "文本已复制到剪贴板" : "复制失败", ok ? "ok" : "error");
    }

    case "read": {
      const rec = $("record-" + id);
      const text = rec ? rec.textContent : "";
      const lineCount = text.split(/\r?\n/).length;
      previewWrap = true;
      return dialog("历史文本内容",
        `<div class="ql-bar">
          <div class="ql-meta"><span class="tag">纯文本</span><span class="mono">${bytes(new Blob([text]).size)}</span><span class="mono">${lineCount} 行</span></div>
          <div class="ql-tools"><button class="btn btn-soft btn-xs" id="qlWrapBtn" data-act="togglePreviewWrap">${previewWrap ? "取消换行" : "自动换行"}</button></div>
        </div>
        ${buildCodeViewer(text)}
        <div class="modal-foot">
          <button class="btn btn-ghost" data-act="close">关闭</button>
          <button class="btn btn-primary" data-act="copy" data-id="${escapeText(id)}">复制全部文本</button>
        </div>`,
        { size: "wide" }
      );
    }

    case "past":
    case "openStagedFile":
    case "openTaskFile":
    case "openMineFile":
      await call(action, { id });
      return;

    case "check":
      toast("正在检查远端更新…", "info");
      await call("check", { id });
      break;

    case "checkAll": {
      const subs = (snapshot?.subscriptions || []).filter(r => r.state !== "SYNCING" && r.state !== "CHECKING");
      if (!subs.length) return;
      toast(`正在检查 ${subs.length} 个订阅的远端变化…`, "info");
      await Promise.allSettled(subs.map(r => call("check", { id: r.id })));
      break;
    }

    case "sync":
      toast("已发起同步…", "info");
      await call("sync", { id });
      break;

    case "auto": {
      const sub = snapshot?.subscriptions.find(r => r.id === id);
      if (!sub) return;
      await call("auto", { id, enabled: !sub.autoUpdate });
      toast(sub.autoUpdate ? "已切换为手动更新" : "已开启自动更新", "ok");
      break;
    }

    case "unsubscribe":
    case "revoke": {
      const isRevoke = action === "revoke";
      return dialog(
        isRevoke ? "确认取消发布？" : "确认取消订阅？",
        `<p style="margin:0;color:var(--text-secondary);line-height:1.6">${isRevoke
          ? "取消发布后，其他设备将无法继续下载、预览或同步此资源，已发放的访问凭据会立即撤销。"
          : "取消订阅将停止后续同步并取消进行中的同步任务，本机已下载的文件会被完整保留。"}</p>
         <div class="modal-foot">
           <button class="btn btn-ghost" data-act="close">取消</button>
           <button class="btn btn-danger" data-act="confirm${action}" data-id="${escapeText(id)}">${isRevoke ? "确认取消发布" : "确认取消订阅"}</button>
         </div>`,
        { size: "sm" }
      );
    }

    case "confirmrevoke":
    case "confirmunsubscribe":
      await call(action.slice(7), { id });
      closeDialog();
      toast(action === "confirmrevoke" ? "已取消发布" : "已取消订阅", "ok");
      break;

    case "mineTab":
    case "browseTab":
      resourceTab = action === "mineTab" ? "mine" : "nearby";
      $("nearby").hidden = resourceTab !== "nearby";
      $("mine").hidden = resourceTab !== "mine";
      $("browseTab").classList.toggle("active", resourceTab === "nearby");
      $("mineTab").classList.toggle("active", resourceTab === "mine");
      updateTopSubtitle();
      if (resourceTab === "nearby" && $("owners").value) {
        return browseRemote({ silent: remoteCache !== null });
      }
      return;

    case "publish":
    case "publishFolder":
      if (await call(action)) toast("资源已发布到局域网", "ok");
      break;

    case "pickOwner":
      if ($("owners").value !== id) {
        $("owners").value = id;
        renderOwnerChips(snapshot?.peers || [], id);
      }
      return act("browse");

    case "browse":
      return browseRemote({ silent: false });

    case "download":
      toast("已发送下载申请，等待对方在弹窗中确认…", "info");
      if (await call("download", { id })) {
        toast("已获得授权并提交下载任务", "ok", { label: "查看传输中心", page: "transfer" });
      } else {
        hideToast();
      }
      break;

    case "inspect": {
      const version = ++inspectVersion;
      const browser = browseVersion;
      inspecting = true;
      toast("已发送目录浏览授权申请，等待对方在弹窗中确认…", "info");
      let data;
      try {
        data = await call("inspect", { id });
      } finally {
        inspecting = false;
      }
      if (version !== inspectVersion || browser !== browseVersion || page !== "resource" || resourceTab !== "nearby") return;
      hideToast();
      if (!data?.files?.length) return toast("该共享文件夹为空，没有可下载的文件", "warn");
      openFilePickerDialog(data);
      return;
    }
  }
  await refresh();
}

function buildNav() {
  $("nav").innerHTML = NAV_GROUPS.map(g =>
    `<div class="nav-group">
      <div class="nav-group-label">${g.label}</div>
      ${g.items.map(key =>
        `<button class="nav-item" id="nav-${key}" data-page="${key}">
          <span class="nav-icon">${ICONS[key]}</span>
          <span class="nav-label">${pages[key]}</span>
          <span class="nav-badge" id="badge-${key}" hidden></span>
        </button>`
      ).join("")}
    </div>`
  ).join("");
}

function boot() {
  buildNav();

  document.addEventListener("click", async event => {
    if (event.target === $("shade")) {
      closeDialog();
      return;
    }
    const b = event.target.closest("button");
    if (!b || b.disabled) return;
    if (b.dataset.page && !b.dataset.act) {
      if (b.id === "toastAction" || b.id === "toastAction2") hideToast();
      return openPage(b.dataset.page);
    }
    if (!b.dataset.act) return;

    const managed = new Set(["send", "prev", "next", "resetSettings", "browseBtn"]);
    const instant = new Set([
      "taskFilter", "historyFilter", "historyDir", "setCount", "dismissToast",
      "togglePreviewWrap", "fillRecentHost", "helpDialog", "pickerToggleAll",
      "pickerToggleExpand", "togglePickerDir",
      "connectDialog", "subscribeDialog", "conflictGuide", "deleteTaskDialog", "deleteHistoryDialog"
    ]);
    const shouldLock = !managed.has(b.id) && !instant.has(b.dataset.act);
    if (shouldLock) b.disabled = true;
    try {
      await act(b.dataset.act, b.dataset.id);
    } catch (e) {
      report(e);
    } finally {
      if (b.id === "send") summary();
      else if (shouldLock) b.disabled = false;
    }
  });

  $("peers").onchange = e => {
    const id = e.target.dataset.peer;
    if (!id) return;
    if (e.target.checked) {
      selected.add(id);
      userDeselectedSinglePeer = false;
    } else {
      selected.delete(id);
      if ((snapshot?.peers || []).length === 1) userDeselectedSinglePeer = true;
    }
    const card = e.target.closest(".peer-card");
    if (card) card.classList.toggle("selected", e.target.checked);
    summary();
  };

  $("owners").onchange = () => {
    renderOwnerChips(snapshot?.peers || [], $("owners").value);
    if ($("owners").value) act("browse").catch(report);
    else resetBrowse();
  };

  $("message").oninput = summary;

  $("query").oninput = () => {
    const val = $("query").value;
    $("clearSearch").hidden = !val;
    clearTimeout(searchDebounceTimer);
    searchDebounceTimer = setTimeout(() => {
      if (val !== query) {
        offset = 0;
        query = val;
        loadHistory().catch(report);
      }
    }, 300);
  };

  for (const id of ["name", "path"]) {
    $(id).addEventListener("input", checkSettingsDirty);
  }
  $("auto").addEventListener("change", checkSettingsDirty);

  document.onkeydown = e => {
    if (e.isComposing || e.keyCode === 229) return;
    if (e.key === "Enter" && e.target.id === "query") {
      e.preventDefault();
      document.querySelector('[data-act="search"]')?.click();
    }
    if (e.key === "Enter" && (e.target.id === "host" || e.target.id === "port")) {
      e.preventDefault();
      $("dialog")?.querySelector('[data-act="connect"]')?.click();
    }
  };

  receive("files", []);
  renderRemoteList();
  openPage("quick");
  refresh();
  setInterval(refresh, 900);
  setInterval(() => {
    if (!$("shade").hidden) return;
    if (page === "history") {
      loadHistory({ silent: true }).catch(() => {});
    } else if (page === "resource" && resourceTab === "nearby") {
      browseRemote({ silent: true }).catch(() => {});
    }
    refresh();
  }, 5000);
}
