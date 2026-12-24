(function () {
  if (window.__gxWorkspaceBridgeInstalled) return;
  const native = window.WorkspaceNative;
  if (!native) return;
  window.__gxWorkspaceBridgeInstalled = true;

  const host = document.createElement('div');
  host.id = '__gx_workspace_overlay';
  host.style.cssText = 'position:fixed!important;right:12px!important;bottom:16px!important;z-index:2147483647!important;pointer-events:auto!important';
  const shadow = host.attachShadow({mode:'open'});
  const style = document.createElement('style');
  style.textContent = ':host{all:initial}button{font:600 13px system-ui;color:#fff;background:#245b9a;border:0;border-radius:22px;padding:10px 14px;box-shadow:0 4px 18px #0009;cursor:pointer;margin:3px}';
  const fab = document.createElement('button');
  fab.textContent = 'Workspace';
  fab.onclick = () => native.openDrawer();
  shadow.append(style,fab);
  function attachOverlay(){const p=document.documentElement||document.body;if(p&&host.parentNode!==p)p.appendChild(host);}
  attachOverlay();

  function composer(){return document.querySelector('textarea:not([disabled])')||document.querySelector('[contenteditable="true"]');}
  function setComposer(value){
    const el=composer();if(!el)return false;
    if(el.value!==undefined){const proto=Object.getPrototypeOf(el),d=Object.getOwnPropertyDescriptor(proto,'value');if(d&&d.set)d.set.call(el,value);else el.value=value;}
    else el.textContent=value;
    el.dispatchEvent(new Event('input',{bubbles:true}));el.focus();return true;
  }
  function addWorkspaceContext(input){
    if(!input||input.dataset.gxContextInserted==='1'||!native.workspaceContextEnabled||!native.workspaceContextEnabled())return;
    const context=native.getWorkspaceContext?native.getWorkspaceContext():'';if(!context)return;
    const prefix='[Workspace Context]\n'+context+'\n[End Workspace Context]\n\n';
    const value=input.value!==undefined?input.value:(input.innerText||input.textContent||'');
    if(value.startsWith(prefix))return;
    if(input.value!==undefined){const p=Object.getPrototypeOf(input),d=Object.getOwnPropertyDescriptor(p,'value');if(d&&d.set)d.set.call(input,prefix+value);else input.value=prefix+value;}
    else input.textContent=prefix+value;
    input.dispatchEvent(new Event('input',{bubbles:true}));input.dataset.gxContextInserted='1';
    setTimeout(()=>{try{delete input.dataset.gxContextInserted;}catch(_){}},1200);
  }
  document.addEventListener('click',e=>{const b=e.target.closest?.('button,[role="button"]');if(b&&/send|submit/i.test((b.innerText||'')+' '+(b.getAttribute('aria-label')||'')))addWorkspaceContext(composer());},true);
  document.addEventListener('keydown',e=>{if(e.key==='Enter'&&!e.shiftKey)addWorkspaceContext(composer());},true);

  const seenTools=new WeakSet(), seenBlocks=new WeakMap();
  function parseToolMarker(text){
    const raw=String(text||'').trim();if(!raw||/[\r\n]/.test(raw)||raw[0]!=='{'||raw[raw.length-1]!=='}')return null;
    let obj;try{obj=JSON.parse(raw);}catch(_){return null;}if(!obj||typeof obj!=='object'||Array.isArray(obj))return null;
    const keys=Object.keys(obj).sort();
    if(obj.tool==='workspace_list'){if(keys.length!==1||keys[0]!=='tool')return null;}
    else if(obj.tool==='workspace_read'){if(keys.length!==2||keys[0]!=='path'||keys[1]!=='tool'||typeof obj.path!=='string'||!obj.path.trim())return null;}
    else if(obj.tool==='workspace_write'){if(keys.length!==3||keys[0]!=='content'||keys[1]!=='path'||keys[2]!=='tool'||typeof obj.path!=='string'||!obj.path.trim()||typeof obj.content!=='string')return null;}
    else return null;
    return {raw,obj};
  }
  function fencedBlocks(text){
    const out=[], re=/```[ \t]*(html|css|js|ts)[^\S\r\n]*\r?\n([\s\S]*?)\r?\n?```/gi;let m;
    while((m=re.exec(text))!==null){const lang=m[1].toLowerCase();out.push({lang,content:m[2].replace(/\n+$/,'')});}
    const counts={html:0,css:0,js:0,ts:0};
    return out.map((b,i)=>{const n=++counts[b.lang];const base={html:'index.html',css:'styles.css',js:'app.js',ts:'app.ts'}[b.lang];const dot=base.lastIndexOf('.');return {...b,path:n===1?base:base.slice(0,dot)+'-'+n+base.slice(dot),index:i};});
  }
  function referencedFiles(html){
    const refs={css:/<link\b[^>]*href\s*=\s*["'][^"']*styles\.css(?:[?#][^"']*)?["']/i.test(html),
      js:/<script\b[^>]*src\s*=\s*["'][^"']*app\.js(?:[?#][^"']*)?["']/i.test(html)};
    return refs;
  }
  function saveFiles(blocks,preview){
    if(!blocks.length)return false;
    try{
      if(typeof native.saveCodeBlocks==='function')return native.saveCodeBlocks(JSON.stringify(blocks),!!preview)==='saved';
      let ok=true;for(const b of blocks)ok=native.writeFile(b.path,b.content)&&ok;
      if(ok&&preview&&native.openPreview)native.openPreview();
      return ok;
    }catch(_){return false;}
  }
  function followupForMissing(html,available){
    const refs=referencedFiles(html),missing=[];
    if(refs.css&&!available.has('styles.css'))missing.push('styles.css');
    if(refs.js&&!available.has('app.js'))missing.push('app.js');
    return missing;
  }
  function renderBlockActions(node,blocks){
    const sig=blocks.map(b=>b.lang+':'+b.content).join('\u0000');
    if(seenBlocks.get(node)===sig)return;
    seenBlocks.set(node,sig);
    if(node.querySelector('[data-gx-code-actions="1"]'))node.querySelector('[data-gx-code-actions="1"]').remove();
    const wrap=document.createElement('div');wrap.dataset.gxCodeActions='1';
    wrap.style.cssText='display:flex;flex-wrap:wrap;gap:6px;margin:8px 0;padding:8px;border:1px solid #6b8db5;border-radius:10px;background:#172536;color:white;font:12px system-ui';
    const available=new Set(blocks.map(b=>b.path));
    const html=blocks.find(b=>b.lang==='html');
    const missing=html?followupForMissing(html.content,available):[];
    if(missing.length){
      const warn=document.createElement('div');warn.textContent='Referenced files missing — ask DeepSeek for '+missing.join(' and ');warn.style.cssText='flex-basis:100%;color:#ffd27a;font-weight:700';wrap.appendChild(warn);
      const prompt=document.createElement('button');prompt.textContent='Insert follow-up prompt';prompt.onclick=()=>setComposer('Please provide the missing '+missing.join(' and ')+' as separate fenced code blocks, matching the existing index.html references. Do not resend index.html.');wrap.appendChild(prompt);
    }
    const bulk=document.createElement('button');bulk.textContent='Save all to Workspace';
    bulk.onclick=()=>{if(saveFiles(blocks,blocks.length===1&&blocks[0].lang==='html'&&!missing.length)){native.showMessage('Saved '+blocks.length+' file(s) to app-private workspace/');if(!(blocks.length===1&&blocks[0].lang==='html'&&!missing.length))native.openDrawer();}else native.showMessage('Could not save code blocks. Check the 2 MB per-file limit.');};
    wrap.appendChild(bulk);
    blocks.forEach(b=>{const button=document.createElement('button');button.textContent='Save '+b.path;button.onclick=()=>{if(saveFiles([b],b.lang==='html'&&blocks.length===1&&!missing.length)){native.showMessage('Saved '+b.path);if(b.lang!=='html'||blocks.length!==1||missing.length)native.openDrawer();}else native.showMessage('Could not save '+b.path);};wrap.appendChild(button);});
    node.appendChild(wrap);
  }
  function inspectCodeBlocks(){
    const nodes=document.querySelectorAll('[data-message-author-role="assistant"],[data-testid*="message"],.markdown');
    nodes.forEach(node=>{
      if(node.closest?.('[data-gx-workspace-tool-handled="1"]'))return;
      const text=node.innerText||node.textContent||'';if(!text.includes('```'))return;
      const blocks=fencedBlocks(text);if(blocks.length)renderBlockActions(node,blocks);
    });
  }
  function inspectToolMarkers(){
    const nodes=document.querySelectorAll('[data-message-author-role="assistant"],[data-testid*="message"],.markdown');
    nodes.forEach(node=>{
      if(seenTools.has(node)||node.closest?.('[data-gx-workspace-tool-handled="1"]')||node.querySelector?.('[data-gx-workspace-tool-handled="1"]'))return;
      const parsed=parseToolMarker((node.innerText||node.textContent||'').trim());if(!parsed)return;
      seenTools.add(node);node.dataset.gxWorkspaceToolHandled='1';
      const card=document.createElement('div');card.style.cssText='margin:8px 0;padding:10px;border:1px solid #c18b35;border-radius:10px;background:#fff8e8;color:#222;font:13px system-ui';
      const label=document.createElement('div');label.textContent='Workspace tool request: '+parsed.obj.tool+(parsed.obj.path?' · '+parsed.obj.path:'');
      const approve=document.createElement('button');approve.textContent='Review and approve';approve.style.cssText='margin-top:8px;padding:7px 10px;border:0;border-radius:7px;background:#245b9a;color:white';approve.onclick=()=>native.requestTool(parsed.raw);
      card.append(label,approve);node.appendChild(card);
    });
  }
  function scan(){attachOverlay();inspectCodeBlocks();inspectToolMarkers();}
  const observer=new MutationObserver(()=>{if(window.__gxWorkspaceScanQueued)return;window.__gxWorkspaceScanQueued=true;requestAnimationFrame(()=>{window.__gxWorkspaceScanQueued=false;scan();});});
  observer.observe(document.documentElement,{childList:true,subtree:true,attributes:true,attributeFilter:['class','aria-selected','data-state']});
  let lastUrl=location.href;setInterval(()=>{if(location.href!==lastUrl){lastUrl=location.href;scan();}attachOverlay();},900);
  scan();
})();