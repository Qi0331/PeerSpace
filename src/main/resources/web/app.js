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
  eye: '<svg viewBox="0 0 16 16" width="14" height="14" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round"><path d="M1.8 8S4.2 3.8 8 3.8 14.2 8 14.2 8 11.8 12.2 8 12.2 1.8 8 1.8 8Z"/><circle cx="8" cy="8" r="1.8"/></svg>'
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
let serial = 0;
let page = "quick";
let mode = "files";
let files = [];
let snapshot = null;
let offset = 0;
let query = "";
let toastTimer = null;
let sending = false;
let refreshing = false;
let browseVersion = 0;
let previewVersion = 0;
let historyVersion = 0;
let taskFilter = "ALL";
let historyFilter = "ALL";
let historyCache = [];
let resourceTab = "nearby";
let remoteCache = null;
let remoteOwnerName = "";
let browsing = false;
let settingsDirty = false;
let previewFileIndex = 0;
let previewWrap = false;
let previewActualSize = false;
let pendingNavTarget = null;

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

function toast(message, type = "info", action = null) {
  clearTimeout(toastTimer);
  const el = $("toast");
  el.className = "toast" + (type && type !== "info" ? " " + type : "");
  $("toastIcon").innerHTML = type === "ok" ? ICONS.check : type === "error" || type === "warn" ? ICONS.warn : ICONS.info;
  $("toastText").textContent = message;
  const actBtn = $("toastAction");
  if (action) {
    actBtn.textContent = action.label;
    actBtn.dataset.act = action.act || "";
    actBtn.dataset.page = action.page || "";
    actBtn.dataset.id = action.id || "";
    actBtn.hidden = false;
  } else {
    actBtn.hidden = true;
    actBtn.dataset.act = "";
    actBtn.dataset.page = "";
  }
  el.hidden = false;
  toastTimer = setTimeout(() => { el.hidden = true; }, action ? 6000 : 4200);
}

function hideToast() {
  clearTimeout(toastTimer);
  $("toast").hidden = true;
}

function report(e) {
  toast(e?.message || String(e), "error");
}

function call(action, args = {}) {
  return new Promise((resolve, reject) => {
    pending.set(++serial, { resolve, reject });
    window.prompt("peerspace", JSON.stringify({ serial, action, args }));
  });
}

function receive(name, data) {
  if (name === "drag") {
    $("dragOverlay").hidden = !data;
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
      <button class="btn btn-ghost btn-icon" data-act="remove" data-id="${escapeText(f.id)}" title="移除">×</button>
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
        : `已选 ${count} 台设备 · Ctrl + Enter 发送`;
  }

  const sendBtn = $("send");
  sendBtn.disabled = sending || !count || (mode === "files" ? !files.length : textEmpty);
  sendBtn.textContent = sending
    ? (mode === "files" ? "正在提交…" : "等待确认…")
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
      : tasks.length ? `共 ${tasks.length} 项记录` : "队列空闲";
  } else if (page === "resource") {
    sub.textContent = resourceTab === "nearby"
      ? (peers.length ? `${peers.length} 台在线设备可浏览` : "等待发现局域网设备")
      : `本机已发布 ${mine.length} 项`;
  } else if (page === "sync") {
    const conflicts = subs.filter(r => r.state === "CONFLICT").length;
    const updates = subs.filter(r => r.state === "UPDATE_AVAILABLE").length;
    if (!subs.length) sub.textContent = "单向增量同步";
    else if (conflicts) sub.textContent = `${subs.length} 个订阅 · ${conflicts} 项本地冲突`;
    else if (updates) sub.textContent = `${subs.length} 个订阅 · ${updates} 项有更新`;
    else sub.textContent = `${subs.length} 个订阅`;
  } else if (page === "history") {
    sub.textContent = query ? `搜索：“${query}”` : "本机 SQLite 持久化记录";
  } else if (page === "settings") {
    sub.textContent = settingsDirty ? "有未保存的修改" : (snapshot?.settings?.deviceName || "本机偏好");
  }
}

function renderTopActions() {
  const box = $("topActions");
  if (page === "quick") {
    box.innerHTML = `<button class="btn btn-soft btn-sm" data-act="connectDialog">${ICONS.plus}手动连接</button>`;
  } else if (page === "resource") {
    box.innerHTML = `<button class="btn btn-soft btn-sm" data-act="local" title="仅在本机检查文件预览，不会发布或上传">${ICONS.eye}本地预览</button>`;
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
  previewVersion++;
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
  if (next === "resource" && resourceTab === "nearby" && remoteCache === null && $("owners").value) {
    act("browse").catch(report);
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
    return emptyHtml(ICONS.transfer, "暂无传输任务", "发送文件、下载共享资源或触发文件夹同步后，进度会实时显示在这里。",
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
    if (!["COMPLETED", "REJECTED", "FAILED", "CANCELLED", "CONFLICT"].includes(t.state)) {
      actions += `<button class="btn btn-danger-ghost btn-xs" data-act="CANCEL" data-id="${escapeText(t.id)}">取消</button>`;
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

      ${t.message ? `<div class="inline-note ${noteTone}"><span>${ICONS.info}</span><span>${escapeText(t.message)}</span></div>` : ""}
    </div>`;
  }).join("");
}

function renderPeers(peers) {
  $("peerCount").textContent = peers.length;
  updateSelectAllButton();

  if (!peers.length) {
    $("peers").innerHTML = radarEmptyHtml(
      "正在寻找附近设备",
      "在同局域网的另一台电脑上打开 PeerSpace，或手动输入 IPv4 地址直连。",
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
          <button class="btn btn-soft btn-xs" data-act="inspect" data-id="${escapeText(r.id)}">预览</button>
          <button class="btn btn-accent-soft btn-xs" data-act="download" data-id="${escapeText(r.id)}">下载</button>
          ${isDir ? `<button class="btn btn-primary btn-xs" data-act="subscribe" data-id="${escapeText(r.id)}">订阅</button>` : ""}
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
      "选择本机文件或文件夹发布到局域网，他人访问内容时仍需你确认。",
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
    const noteText = r.message || (isConflict ? "检测到本地文件已修改，已跳过覆盖以保护本地数据。请手动移动或重命名冲突文件后重试。" : "");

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

      ${noteText ? `<div class="inline-note ${noteTone}"><span>${isConflict || isError ? ICONS.warn : ICONS.info}</span><span>${escapeText(noteText)}</span></div>` : ""}

      <div class="sub-card-foot">
        <div class="auto-toggle-wrap">
          <button class="toggle-btn ${r.autoUpdate ? "on" : ""}" data-act="auto" data-id="${escapeText(r.id)}" aria-label="切换自动更新"></button>
          <span>${r.autoUpdate ? "自动更新已开启" : "手动更新模式"}</span>
        </div>
        <div class="entity-actions">
          <button class="btn btn-ghost btn-xs" data-act="openSubDir" data-id="${escapeText(r.id)}">打开目录</button>
          <button class="btn btn-soft btn-xs" data-act="check" data-id="${escapeText(r.id)}" ${isSyncing ? "disabled" : ""}>检查更新</button>
          <button class="btn btn-primary btn-xs" data-act="sync" data-id="${escapeText(r.id)}" ${isSyncing ? "disabled" : ""}>立即同步</button>
          <button class="btn btn-danger-ghost btn-xs" data-act="unsubscribe" data-id="${escapeText(r.id)}">取消订阅</button>
        </div>
      </div>
    </div>`;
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

function render(s) {
  const changed = key => !snapshot || JSON.stringify(snapshot[key]) !== JSON.stringify(s[key]);

  if (!snapshot) fillSettings(s.settings);
  if (s.localId) {
    $("selfId").textContent = "ID " + s.localId.slice(0, 8);
    $("settingsLocalId").textContent = s.localId;
  }
  $("self").textContent = s.settings.deviceName || "本机";

  if (changed("peers")) {
    for (const id of [...selected]) {
      if (!s.peers.some(p => p.id === id)) selected.delete(id);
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
  previewVersion++;
  $("shade").hidden = true;
  $("dialog").innerHTML = "";
  $("dialogHeadActions").innerHTML = "";
}

function resetBrowse() {
  browseVersion++;
  browsing = false;
  remoteCache = null;
  renderRemoteList();
}

function renderHistoryItems() {
  const items = historyCache.slice(0, 20);
  const filtered = historyFilter === "ALL" ? items : items.filter(r => r.kind === historyFilter);

  for (const btn of $("historyFilters").querySelectorAll(".pill")) {
    btn.classList.toggle("active", btn.dataset.id === historyFilter);
  }

  if (!items.length) {
    $("records").innerHTML = emptyHtml(
      ICONS.history,
      query ? "没有找到匹配的记录" : "暂无历史记录",
      query ? `未找到包含「${query}」的记录。` : "完成文件传输、文本发送或文件夹同步后，记录会自动保存在这里。",
      query ? '<button class="btn btn-soft btn-sm" data-act="clearSearch">清空搜索</button>' : ""
    );
    return;
  }
  if (!filtered.length) {
    $("records").innerHTML = emptyHtml(
      ICONS.history,
      "当前页没有该类型记录",
      "可切换回「全部」或翻页查看更多记录。",
      '<button class="btn btn-soft btn-sm" data-act="historyFilter" data-id="ALL">显示全部类型</button>'
    );
    return;
  }

  $("records").innerHTML = filtered.map(r => {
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
        actions += `<button class="btn btn-soft btn-xs" data-act="past" data-id="${escapeText(r.key)}">预览</button>`;
      }
      if (r.localPath && !r.missing) {
        actions += `<button class="btn btn-ghost btn-xs" data-act="openHistoryDir" data-id="${escapeText(r.key)}">打开目录</button>`;
      }
    }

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

async function loadHistory() {
  const version = ++historyVersion;
  $("records").innerHTML = loadingHtml("正在查询历史记录…");
  try {
    const items = await call("history", { query, offset });
    if (version !== historyVersion) return;
    historyCache = items;
    $("number").textContent = String(1 + offset / 20);
    $("prev").disabled = offset === 0;
    $("next").disabled = items.length <= 20;
    $("clearSearch").hidden = !$("query").value;
    updateTopSubtitle();
    renderHistoryItems();
  } catch (e) {
    if (version !== historyVersion) return;
    $("records").innerHTML = emptyHtml(ICONS.warn, "历史记录加载失败", e?.message || String(e),
      `<button class="btn btn-soft btn-sm" data-act="refreshHistory">${ICONS.refresh}重试</button>`);
    throw e;
  }
}

/* QuickLook Code / Image / Metadata Builders */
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

function buildPreviewContent(meta, content, origin) {
  const fp = fileFingerprint(meta.name, false);
  let tools = "";
  if (meta.kind === "IMAGE_PNG") {
    tools = `<button class="btn btn-soft btn-xs" id="qlZoomBtn" data-act="togglePreviewZoom">${previewActualSize ? "适应窗口" : "原始尺寸 (1:1)"}</button>`;
  } else if (meta.kind === "TEXT_UTF8") {
    const lineCount = String(content ?? "").split(/\r?\n/).length;
    tools = `<span class="mono" style="color:var(--text-muted)">${lineCount} 行</span>
      <button class="btn btn-soft btn-xs" id="qlWrapBtn" data-act="togglePreviewWrap">${previewWrap ? "取消换行" : "自动换行"}</button>`;
  }

  const bar = `<div class="ql-bar">
    <div class="ql-meta">
      ${fpBadge(fp)}
      <span class="tag">${escapeText(origin)}</span>
      <span class="mono">${bytes(meta.size)}</span>
      <span>修改于 <span class="mono">${formatTime(meta.modifiedAt)}</span></span>
      ${meta.truncated ? '<span class="badge badge-warn">已截断（上限 64 KiB）</span>' : ""}
    </div>
    <div class="ql-tools">${tools}</div>
  </div>`;

  let body = "";
  if (meta.kind === "IMAGE_PNG") {
    body = `<div class="ql-img-stage${previewActualSize ? " actual" : ""}" id="qlImgStage">
      <img id="qlImg" alt="图片预览" data-act="togglePreviewZoom" src="data:image/png;base64,${content}" title="点击切换适应窗口 / 原始尺寸">
    </div>`;
  } else if (meta.kind === "TEXT_UTF8") {
    body = buildCodeViewer(content);
  } else {
    body = `<div class="meta-only-card">
      <div class="empty-icon" style="margin:0 auto">${fp.icon}</div>
      <h4>仅显示文件元数据</h4>
      <p>当前格式暂不支持内容预览（支持 PNG/JPG 图片与 UTF-8 文本/代码），可下载后使用系统程序打开。</p>
    </div>`;
  }
  return bar + body;
}

async function preview(action, id) {
  const version = ++previewVersion;
  previewActualSize = false;
  if (action === "remote") {
    const stage = $("preview");
    if (stage) stage.innerHTML = loadingHtml("正在加载远程预览…");
  }
  let data;
  try {
    data = await call(action, { id });
  } catch (e) {
    if (action === "remote" && version === previewVersion && $("preview")) {
      $("preview").innerHTML = emptyHtml(ICONS.warn, "无法加载预览", e?.message || String(e));
    }
    throw e;
  }
  if (!data || version !== previewVersion) return;
  const { meta, content } = data;
  const origin = action === "remote"
    ? "远程 · " + (remoteOwnerName || $("owners").selectedOptions[0]?.textContent || "对端设备")
    : "本地文件";
  const html = buildPreviewContent(meta, content, origin);
  if (action === "remote") {
    if ($("preview")) $("preview").innerHTML = html;
  } else {
    dialog(meta.name || "文件预览", html, { size: "wide", sub: origin });
  }
}

async function send() {
  if (sending) return;
  const isText = mode === "text";
  const text = $("message").value;
  if (isText && new Blob([text]).size > 65536) {
    throw Error("文本超过 64 KiB 上限，请分段发送");
  }
  const jobs = [];
  for (const id of selected) {
    if (isText) jobs.push(call("text", { id, text }));
    else for (const f of files) jobs.push(call("send", { id, file: f.id }));
  }
  sending = true;
  summary();
  toast(isText ? "已发送文本请求，等待对方确认…" : "正在提交传输任务…", "info");
  const results = await Promise.allSettled(jobs);
  sending = false;
  summary();

  const failed = results.filter(r => r.status === "rejected");
  const refused = results.filter(r => r.status === "fulfilled" && r.value === false).length;
  const okCount = jobs.length - failed.length - refused;

  const msg = (isText ? "已接收 " : "已提交 ") + okCount + " / " + jobs.length
    + (refused ? "，拒绝或超时 " + refused : "")
    + (failed.length ? "，失败 " + failed.length + "（" + failed[0].reason.message + "）" : "");

  const type = failed.length || refused === jobs.length ? "warn" : "ok";
  toast(msg, type, !isText && okCount > 0 ? { label: "查看传输中心", page: "transfer" } : null);
  if (isText && okCount > 0 && !failed.length && !refused) {
    $("message").value = "";
    summary();
  }
}

async function act(action, id) {
  switch (action) {
    case "settingsPage": return openPage("settings");
    case "textMode": return setMode("text");
    case "filesMode": return setMode("files");
    case "send": return send();
    case "close": return closeDialog();
    case "dismissToast": return hideToast();

    case "togglePreviewZoom": {
      previewActualSize = !previewActualSize;
      $("qlImgStage")?.classList.toggle("actual", previewActualSize);
      const btn = $("qlZoomBtn");
      if (btn) btn.textContent = previewActualSize ? "适应窗口" : "原始尺寸 (1:1)";
      return;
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
      if (allSelected) selected.clear();
      else peers.forEach(p => selected.add(p.id));
      renderPeers(peers);
      summary();
      return;
    }

    case "clearFiles":
      await call("clearFiles");
      return;

    case "connectDialog":
      return dialog("手动连接设备",
        `<div class="form-field">
          <label for="host">IPv4 地址</label>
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
        { size: "sm", sub: "通过 TCP HELLO 握手直连指定设备" }
      );

    case "connect": {
      const host = $("host").value.trim();
      const port = Number($("port").value);
      if (!host) throw Error("请输入目标 IPv4 地址");
      if (!Number.isInteger(port) || port < 1 || port > 65535) throw Error("请输入有效端口（1–65535）");
      const device = await call("connect", { host, port });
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
    case "CANCEL":
      await call("control", { id, control: action });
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
      await call(action, { id });
      return;

    case "prev":
      offset = Math.max(0, offset - 20);
      return loadHistory();

    case "next":
      offset += 20;
      return loadHistory();

    case "search":
      offset = 0;
      query = $("query").value;
      return loadHistory();

    case "clearSearch":
      $("query").value = "";
      $("clearSearch").hidden = true;
      offset = 0;
      query = "";
      return loadHistory();

    case "refreshHistory":
      return loadHistory();

    case "historyFilter":
      historyFilter = id || "ALL";
      renderHistoryItems();
      return;

    case "copy": {
      const ok = await call("copy", { id });
      return toast(ok ? "文本已复制到剪贴板" : "复制失败", ok ? "ok" : "error");
    }

    case "read": {
      const rec = $("record-" + id);
      const text = rec ? rec.textContent : "";
      const lineCount = text.split(/\r?\n/).length;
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
    case "local":
    case "remote":
      return preview(action, id);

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
      if (resourceTab === "nearby" && remoteCache === null && $("owners").value) {
        return act("browse");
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

    case "browse": {
      const ownerId = $("owners").value;
      if (!ownerId) throw Error("请先连接或等待发现局域网设备");
      const peerObj = snapshot?.peers.find(p => p.id === ownerId);
      remoteOwnerName = peerObj ? peerObj.name : "";
      renderOwnerChips(snapshot?.peers || [], ownerId);

      const version = ++browseVersion;
      browsing = true;
      renderRemoteList();
      try {
        const list = await call("browse", { id: ownerId });
        if (version !== browseVersion) return;
        browsing = false;
        remoteCache = list;
        renderRemoteList();
      } catch (e) {
        if (version !== browseVersion) return;
        browsing = false;
        remoteCache = null;
        renderRemoteList();
        throw e;
      }
      return;
    }

    case "download":
    case "subscribe":
      toast("已发送访问申请，等待对方确认授权…", "info");
      if (await call(action, { id })) {
        toast(
          action === "download" ? "已获得授权并提交下载任务" : "已获得授权并建立文件夹订阅",
          "ok",
          action === "download" ? { label: "查看传输中心", page: "transfer" } : { label: "查看我的订阅", page: "sync" }
        );
      } else {
        hideToast();
      }
      break;

    case "inspect": {
      const version = ++previewVersion;
      const browser = browseVersion;
      toast("正在申请远程预览授权…", "info");
      const paths = await call(action, { id });
      if (version !== previewVersion || browser !== browseVersion || page !== "resource" || resourceTab !== "nearby") return;
      hideToast();
      if (!paths.length) return toast("该共享文件夹为空，无可预览文件", "warn");

      previewFileIndex = 0;
      const title = paths.length === 1 ? paths[0] : "远程文件夹预览";
      const sub = (remoteOwnerName ? "来源：" + remoteOwnerName + " · " : "") + `共 ${paths.length} 个文件`;

      if (paths.length === 1) {
        dialog(title, '<div id="preview"></div>', { size: "wide", sub });
      } else {
        const listHtml = paths.map((p, i) => {
          const fp = fileFingerprint(p, false);
          return `<button class="preview-file-btn ${i === 0 ? "active" : ""}" data-act="pickPreviewFile" data-id="${i}" title="${escapeText(p)}">
            ${fpBadge(fp)}<span class="preview-file-name">${escapeText(p)}</span>
          </button>`;
        }).join("");
        dialog(title, `<div class="preview-split"><div class="preview-files" id="previewFiles">${listHtml}</div><div class="preview-stage" id="preview"></div></div>`, { size: "wide", sub });
      }
      return preview("remote", "0");
    }

    case "pickPreviewFile": {
      previewFileIndex = Number(id);
      for (const btn of $("previewFiles")?.querySelectorAll(".preview-file-btn") || []) {
        btn.classList.toggle("active", btn.dataset.id === String(id));
      }
      return preview("remote", String(id));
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
    if (event.target.id === "qlImg") {
      act("togglePreviewZoom").catch(report);
      return;
    }
    const b = event.target.closest("button");
    if (!b || b.disabled) return;
    if (b.dataset.page && !b.dataset.act) {
      if (b.id === "toastAction") hideToast();
      return openPage(b.dataset.page);
    }
    if (!b.dataset.act) return;

    const managed = new Set(["send", "prev", "next", "resetSettings", "browseBtn"]);
    const instant = new Set(["taskFilter", "historyFilter", "setCount", "pickPreviewFile", "dismissToast", "togglePreviewZoom", "togglePreviewWrap"]);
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
    if (e.target.checked) selected.add(id); else selected.delete(id);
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
    $("clearSearch").hidden = !$("query").value;
    if (!$("query").value && query !== "") {
      offset = 0;
      query = "";
      loadHistory().catch(report);
    }
  };

  for (const id of ["name", "path"]) {
    $(id).addEventListener("input", checkSettingsDirty);
  }
  $("auto").addEventListener("change", checkSettingsDirty);

  document.onkeydown = e => {
    if (e.isComposing || e.keyCode === 229) return;
    if (e.key === "Escape" && !$("shade").hidden) closeDialog();
    if (e.key === "Enter" && e.target.id === "query") {
      e.preventDefault();
      document.querySelector('[data-act="search"]')?.click();
    }
    if (e.key === "Enter" && (e.ctrlKey || e.metaKey) && e.target.id === "message" && !$("send").disabled) {
      e.preventDefault();
      $("send")?.click();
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
}
