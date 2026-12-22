const $ = id => document.getElementById(id);
const pages = {quick:"快速互传",transfer:"传输中心",resource:"共享资源",sync:"我的订阅",history:"历史记录",settings:"设置"};
const states = {
 WAITING_APPROVAL:"等待确认",QUEUED:"排队中",RUNNING:"传输中",PAUSED:"已暂停",INTERRUPTED:"已中断",
 VERIFYING:"校验中",COMPLETED:"已完成",CANCELLED:"已取消",REJECTED:"已拒绝",FAILED:"失败",
 CONFLICT:"本地冲突",WAITING:"等待中",CHECKING:"检查中",UPDATE_AVAILABLE:"有更新",SYNCING:"同步中",
 UP_TO_DATE:"已是最新",OFFLINE:"离线",ERROR:"出错",ACCEPTED:"已接收",PENDING:"待确认"
};
const pending = new Map(), selected = new Set();
let serial=0, page="quick", mode="files", files=[], snapshot, offset=0, query="", timer;
let sending=false, refreshing=false, browseVersion=0, previewVersion=0, historyVersion=0;
const escapeText = value => String(value ?? "").replaceAll("&","&amp;").replaceAll("<","&lt;").replaceAll(">","&gt;").replaceAll('"',"&quot;");
const button = (action,label,id="") => '<button data-act="'+action+'" data-id="'+escapeText(id)+'">'+label+'</button>';
const empty = (title,hint="") => '<div class="empty"><h3>'+title+'</h3><p>'+hint+'</p></div>';
const row = (title,detail,actions,extra="") => '<div class="row"><div><b>'+escapeText(title)+'</b><small>'+escapeText(detail)+'</small>'+extra+'</div>'+actions+'</div>';
function bytes(n) {
    let i=0;
    while(n>=1024 && i<4){n/=1024;i++}
    return n.toFixed(i?1:0)+" "+["B","KB","MB","GB","TB"][i];
}
function toast(message) {
    clearTimeout(timer);
    $("toast").textContent=message;
    $("toast").hidden=false;
    timer=setTimeout(()=>$("toast").hidden=true,4500);
}
function call(action,args={}) {
    return new Promise((resolve,reject)=>{
        pending.set(++serial,{resolve,reject});
        window.prompt("peerspace",JSON.stringify({serial,action,args}));
    });
}
function receive(name,data) {
    if(name==="files") {
        files=data;
        $("sources").innerHTML=files.map(f=>row(f.name,"",button("remove","移除",f.id))).join("") ||
            '<div class="empty"><div class="folder"><i></i></div><h3>将文件拖到这里</h3><p>支持多选文件或整个文件夹</p></div>';
        summary();
        return;
    }
    const [ticket,result,error]=data;
    const task=pending.get(ticket);
    pending.delete(ticket);
    if(task) error ? task.reject(Error(error)) : task.resolve(result);
}
function summary(){
    const count=selected.size;
    $("summary").textContent=count ? "已选 "+count+" 台设备"+(mode==="files"?" · "+files.length+" 项":"") : "请先选择接收设备";
    $("send").disabled=sending || !count || (mode==="files"?!files.length:!$("message").value);
}
function setMode(next){
    mode=next;
    $("fileArea").hidden=next!=="files";
    $("message").hidden=next!=="text";
    $("fileMode").classList.toggle("active",next==="files");
    $("textMode").classList.toggle("active",next==="text");
    $("send").textContent=next==="files"?"发送文件":"发送文本";
    summary();
}
function openPage(next){
    previewVersion++;
    page=next;
    for(const key in pages) {
        $(key).hidden=key!==next;
        $("nav-"+key).classList.toggle("active",key===next);
    }
    $("title").textContent=pages[next];
    $("tools").hidden=next!=="quick";
    if(next==="history") loadHistory().catch(report);
    if(next==="settings" && snapshot) settings(snapshot.settings);
    window.scrollTo(0,0);
}
function settings(s) {
    $("name").value=s.deviceName;
    $("count").value=s.parallelism;
    $("auto").checked=s.autoSyncDefault;
    $("path").value=s.downloadDir;
}
function renderTasks(tasks,peers) {
    return tasks.map(t=>{
        const device=peers.find(p=>p.id===t.peerId)?.name || "离线设备";
        const percent=t.totalBytes?Math.min(100,100*t.doneBytes/t.totalBytes):t.state==="COMPLETED"?100:0;
        let actions="";
        if(["RUNNING","QUEUED"].includes(t.state)) actions+=button("PAUSE","暂停",t.id);
        if(["PAUSED","INTERRUPTED"].includes(t.state)) actions+=button("RESUME","继续",t.id);
        if(!["COMPLETED","REJECTED","FAILED","CANCELLED","CONFLICT"].includes(t.state)) actions+=button("CANCEL","取消",t.id);
        return row(t.name,(t.direction==="SEND"?"发送至 ":"来自 ")+device+" · "+states[t.state]+" · "+
            bytes(t.doneBytes)+" / "+bytes(t.totalBytes)+" · "+bytes(t.bytesPerSecond)+"/s · 网络 "+bytes(t.networkBytes)+
            (t.message?" · "+t.message:""),actions,'<progress max="100" value="'+percent+'"></progress>');
    }).join("") || empty("暂无传输任务","发送或下载文件后，可在这里查看进度。");
}
function render(s) {
    const changed=key=>!snapshot || JSON.stringify(snapshot[key])!==JSON.stringify(s[key]);
    if(!snapshot) settings(s.settings);
    $("self").textContent=s.settings.deviceName;
    if(changed("peers")){
        for(const id of selected) if(!s.peers.some(p=>p.id===id)) selected.delete(id);
        $("tools").textContent=s.peers.length+" 台设备在线";
        $("peers").innerHTML=s.peers.map(p=>'<label><span>'+escapeText(p.name)+'<small>'+escapeText(p.host)+':'+p.port+'</small></span><input type="checkbox" data-peer="'+p.id+'" '+(selected.has(p.id)?"checked":"")+'></label>').join("") ||
            '<div class="empty"><div class="radar"></div><h3>暂无在线设备</h3><p>在同一局域网的另一台电脑上打开 PeerSpace，或手动输入 IP 地址。</p></div>';
        const previous=$("owners").value;
        $("owners").innerHTML=s.peers.map(p=>'<option value="'+p.id+'">'+escapeText(p.name)+'</option>').join("")||'<option value="">暂无在线设备</option>';
        if(s.peers.some(p=>p.id===previous)) $("owners").value=previous;
        else resetBrowse();
        summary();
    }
    if(changed("tasks")||changed("peers")) $("tasks").innerHTML=renderTasks(s.tasks,s.peers);
    if(changed("mine")) $("publications").innerHTML=s.mine.map(r=>row(r.name,bytes(r.size),button("revoke","取消发布",r.id))).join("")||empty("暂无发布","选择文件或文件夹，访问时由你确认。");
    if(changed("subscriptions")) $("subscriptions").innerHTML=s.subscriptions.map(r=>row(r.name,
        states[r.state]+" · "+(r.autoUpdate?"自动":"手动")+" · "+r.localRoot+" · "+(r.lastSyncAt?new Date(r.lastSyncAt).toLocaleString():"尚未同步")+" "+(r.message||""),
        button("check","检查",r.id)+button("sync","同步",r.id)+button("auto",r.autoUpdate?"改为手动":"改为自动",r.id)+button("unsubscribe","取消订阅",r.id))).join("")||empty("暂无订阅","在共享资源中选择文件夹即可订阅。");
    snapshot=s;
}
async function refresh(){
    if(refreshing) return;
    refreshing=true;
    try {render(await call("state"))} catch(e){report(e)} finally{refreshing=false}
}
function report(e){toast(e.message || String(e))}
function dialog(title,html){
    $("dialogTitle").textContent=title;
    $("dialog").innerHTML=html;
    $("shade").hidden=false;
    $("dialog").querySelector("input,button,select")?.focus();
}
function closeDialog(){
    previewVersion++;
    $("shade").hidden=true;
    $("dialog").innerHTML="";
}
function resetBrowse(){
    browseVersion++;
    $("remoteList").innerHTML="";
}
async function loadHistory(){
    const version=++historyVersion;
    const items=await call("history",{query,offset});
    if(version!==historyVersion) return;
    $("number").textContent=1+offset/20;
    $("prev").disabled=offset===0;
    $("next").disabled=items.length<=20;
    $("records").innerHTML=items.slice(0,20).map(r=>row(r.title,
        [new Date(r.time).toLocaleString(),r.peerName,r.direction==="SEND"?"发送":"接收",states[r.state]||r.state,bytes(r.totalBytes),"网络 "+bytes(r.networkBytes),r.localPath,r.missing?"本地文件已缺失":""].filter(Boolean).join(" · "),
        r.text!=null?button("read","查看文本",r.key)+button("copy","复制",r.key):r.previewable&&!r.missing?button("past","预览",r.key):"",
        r.text!=null?'<pre hidden id="record-'+r.key+'">'+escapeText(r.text)+'</pre>':"")).join("")||empty("暂无匹配记录");
}
async function preview(action,id){
    const version=++previewVersion;
    const data=await call(action,{id});
    if(!data || version!==previewVersion) return;
    const {meta,content}=data;
    const origin=action==="remote"?"远程 · "+$("owners").selectedOptions[0].textContent:"本地";
    const html='<p>'+escapeText(origin)+" · "+escapeText(meta.type)+" · "+bytes(meta.size)+" · "+new Date(meta.modifiedAt).toLocaleString()+(meta.truncated?" · 已截断":"")+'</p>'+
        (meta.kind==="IMAGE_PNG"?'<img alt="图片预览" src="data:image/png;base64,'+content+'">':'<pre>'+escapeText(content)+'</pre>');
    if(action==="remote") $("preview").innerHTML=html;
    else dialog(meta.name,html);
}
async function send(){
    if(sending) return;
    const isText=mode==="text";
    const text=$("message").value;
    if(isText && new Blob([text]).size>65536) throw Error("文本超过 64 KiB，请分段发送");
    const jobs=[];
    for(const id of selected){
        if(isText) jobs.push(call("text",{id,text}));
        else for(const f of files) jobs.push(call("send",{id,file:f.id}));
    }
    sending=true;
    summary();
    toast(isText?"等待接收方确认…":"正在提交任务…");
    const results=await Promise.allSettled(jobs);
    sending=false;
    summary();
    const failed=results.filter(r=>r.status==="rejected");
    const refused=results.filter(r=>r.value===false).length;
    toast((isText?"已接收 ":"已提交 ")+(jobs.length-failed.length-refused)+" / "+jobs.length+
        (refused?"，拒绝或超时 "+refused:"")+(failed.length?"，失败 "+failed.length+" · "+failed[0].reason.message:"")+
        (isText?"":"，请在传输中心查看进度"));
}
async function act(action,id){
    switch(action){
        case "settingsPage": return openPage("settings");
        case "textMode": return setMode("text");
        case "filesMode": return setMode("files");
        case "send": return send();
        case "close": return closeDialog();
        case "connectDialog":
            return dialog("手动连接",'<label>IPv4 地址<input id="host" placeholder="192.168.1.10"></label><label>端口<input type="number" id="port" value="45455"></label><div class="controls end"><button class="primary" data-act="connect">连接</button></div>');
        case "connect":{
            const port=Number($("port").value);
            if(!Number.isInteger(port)||port<1||port>65535) throw Error("请输入有效端口");
            const device=await call("connect",{host:$("host").value.trim(),port});
            selected.add(device.id);
            closeDialog();
            snapshot=null;
            toast("已连接 "+device.name);
            break;
        }
        case "files": case "folder": case "remove": await call(action,{id});break;
        case "PAUSE": case "RESUME": case "CANCEL":
            await call("control",{id,control:action});break;
        case "directory":{
            const path=await call(action);
            if(path) $("path").value=path;
            break;
        }
        case "save":
            await call("settings",{name:$("name").value,path:$("path").value,count:+$("count").value,auto:$("auto").checked});
            toast("设置已保存");break;
        case "prev":offset=Math.max(0,offset-20);return loadHistory();
        case "next":offset+=20;return loadHistory();
        case "search":offset=0;query=$("query").value;return loadHistory();
        case "copy":return toast(await call("copy",{id})?"已复制":"复制失败");
        case "read":return dialog("文本内容","<pre>"+escapeText($("record-"+id).textContent)+"</pre>");
        case "past":case "local":case "remote":return preview(action,id);
        case "check":case "sync":await call(action,{id});break;
        case "auto":
            await call(action,{id,enabled:!snapshot.subscriptions.find(r=>r.id===id).autoUpdate});break;
        case "unsubscribe":case "revoke":
            return dialog(action==="revoke"?"取消发布？":"取消订阅？",
                "<p>"+(action==="revoke"?"其他设备将无法继续访问此资源。":"停止同步，已下载的文件会保留。")+
                '</p><div class="controls end">'+button("close","返回")+button("confirm"+action,"确认",id)+"</div>");
        case "confirmrevoke":case "confirmunsubscribe":
            await call(action.slice(7),{id});closeDialog();break;
        case "mineTab":case "browseTab":
            $("nearby").hidden=action==="mineTab";
            $("mine").hidden=!$("nearby").hidden;
            $("mineTab").classList.toggle("active",$("nearby").hidden);
            $("browseTab").classList.toggle("active",$("mine").hidden);
            return;
        case "publish":case "publishFolder":
            if(await call(action)) toast("已发布");break;
        case "browse":{
            if(!$("owners").value) throw Error("请先连接设备");
            resetBrowse();
            const version=browseVersion;
            const list=await call("browse",{id:$("owners").value});
            if(version!==browseVersion) return;
            $("remoteList").innerHTML=list.map(r=>row(r.name,bytes(r.size),
                button("download","下载",r.id)+button("inspect","预览",r.id)+(r.directory?button("subscribe","订阅",r.id):""))).join("")||empty("对方暂无共享资源");
            return;
        }
        case "download":case "subscribe":
            toast("等待对方授权…");
            if(await call(action,{id})) toast(action==="download"?"已提交下载，请查看传输中心":"已建立订阅");
            else $("toast").hidden=true;
            break;
        case "inspect":{
            const version=++previewVersion, browser=browseVersion;
            toast("正在申请预览权限…");
            const paths=await call(action,{id});
            if(version!==previewVersion || browser!==browseVersion || page!=="resource" || $("nearby").hidden) return;
            $("toast").hidden=true;
            if(!paths.length) return toast("文件夹为空");
            dialog("文件预览",'<select id="entries">'+paths.map((p,i)=>'<option value="'+i+'">'+escapeText(p)+'</option>').join("")+'</select><div id="preview"></div>');
            $("entries").onchange=e=>preview("remote",e.target.value).catch(report);
            return preview("remote","0");
        }
    }
    await refresh();
}
function boot(){
    $("nav").innerHTML=Object.keys(pages).map(id=>'<button id="nav-'+id+'" data-page="'+id+'">'+pages[id]+'</button>').join("");
    document.addEventListener("click",async event=>{
        const b=event.target.closest("button");
        if(!b || b.disabled) return;
        if(b.dataset.page) return openPage(b.dataset.page);
        b.disabled=true;
        try { await act(b.dataset.act,b.dataset.id) }
        catch(e){report(e)}
        finally { if(b.id==="send") summary(); else if(b.id!=="prev" && b.id!=="next") b.disabled=false; }
    });
    $("peers").onchange=e=>{
        const id=e.target.dataset.peer;
        if(e.target.checked) selected.add(id); else selected.delete(id);
        summary();
    };
    $("owners").onchange=resetBrowse;
    $("message").oninput=summary;
    document.onkeydown=e=>{
        if(e.key==="Escape") closeDialog();
        if(e.key==="Enter" && e.target.id==="query") act("search").catch(report);
    };
    receive("files",[]);
    openPage("quick");
    refresh();
    setInterval(refresh,900);
}
