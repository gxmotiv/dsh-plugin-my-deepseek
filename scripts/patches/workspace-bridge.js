(function () {
  if (window.__gxWorkspaceBridgeInstalled) return;
  const native = window.WorkspaceNative;
  if (!native) return;
  window.__gxWorkspaceBridgeInstalled = true;

  const host = document.createElement('div');
  host.id = '__gx_workspace_overlay';
  host.style.cssText = 'position:fixed!important;right:12px!important;bottom:16px!important;z-index:2147483647!important;display:block!important;visibility:visible!important;opacity:1!important;pointer-events:auto!important';
  const shadow = host.attachShadow({ mode: 'open' });
  const style = document.createElement('style');
  style.textContent = ':host{all:initial}button{font:600 13px system-ui;color:#fff;background:#245b9a;border:1px solid #ffffff55;border-radius:22px;padding:11px 15px;box-shadow:0 4px 18px #0009;cursor:pointer;pointer-events:auto}';
  shadow.append(style);
  const fab = document.createElement('button');
  fab.textContent = 'Workspace';
  fab.addEventListener('click', () => native.openDrawer());
  shadow.append(fab);

  function attachOverlay() {
    const parent = document.documentElement || document.body;
    if (parent && host.parentNode !== parent) parent.appendChild(host);
    host.style.setProperty('z-index', '2147483647', 'important');
    host.style.setProperty('visibility', 'visible', 'important');
    host.style.setProperty('display', 'block', 'important');
  }
  attachOverlay();

  function languageOf(node, source) {
    const hint = ((node?.className || '') + ' ' + (node?.getAttribute?.('data-language') || '') + ' ' +
      (node?.getAttribute?.('data-lang') || '') + ' ' + (source || '')).toLowerCase();
    const m = hint.match(/(html|css|javascript|typescript|tsx|jsx|react|js|ts|python|json)/);
    if (m) return m[1];
    if (/^\s*<!doctype html|^\s*<html[\s>]/i.test(source || '')) return 'html';
    if (/^\s*[\w.#-]+\s*\{[^}]*:[^}]*\}/.test(source || '')) return 'css';
    return 'javascript';
  }
  function targetPath(lang, source) {
    if (/^\s*<!doctype html|^\s*<html[\s>]/i.test(source) || lang === 'html') return 'index.html';
    if (lang === 'css') return 'styles.css';
    if (lang === 'json') return 'data.json';
    if (lang === 'python') return 'main.py';
    return 'app.js';
  }
  function readCode(card) {
    const candidates = [
      ...card.querySelectorAll('pre code, pre, code, [data-language], [data-lang], [data-testid*="code"], [class*="code-content"], [class*="CodeMirror"], .monaco-editor textarea, textarea')
    ];
    for (const el of candidates) {
      const value = (el.value || el.innerText || el.textContent || '').trim();
      if (value) return { value, node: el };
    }
    return { value: '', node: null };
  }
  function findArtifactCards() {
    const tabs = [...document.querySelectorAll('button,[role="tab"],[role="button"],[data-testid*="tab"]')];
    const codeTabs = tabs.filter(x => /^\s*code\s*$/i.test(x.innerText || x.getAttribute('aria-label') || ''));
    const result = [];
    for (const tab of codeTabs) {
      let p = tab;
      for (let i = 0; i < 7 && p; i++, p = p.parentElement) {
        const labels = [...p.querySelectorAll('button,[role="tab"],[role="button"],[data-testid*="tab"]')].map(x => (x.innerText || x.getAttribute('aria-label') || '').trim().toLowerCase());
        if (labels.includes('preview') && (p.querySelector('pre,code,[data-testid*="code"],textarea,.monaco-editor') || labels.length >= 2)) {
          result.push(p); break;
        }
      }
    }
    return [...new Set(result)];
  }
  function injectCardButton(card) {
    if (card.querySelector('[data-gx-workspace-save="1"]')) return;
    const header = card.querySelector('header') || card.querySelector('[class*="header"]') ||
      card.querySelector('[role="tablist"]')?.parentElement || card;
    const wrap = document.createElement('span');
    wrap.dataset.gxWorkspaceSave = '1';
    wrap.style.cssText = 'display:inline-flex!important;align-items:center!important;justify-content:flex-end!important;margin:6px 4px!important;position:relative!important;z-index:20!important';
    const sr = wrap.attachShadow({ mode: 'open' });
    const st = document.createElement('style');
    st.textContent = 'button{font:600 12px system-ui;padding:7px 10px;border-radius:9px;background:#245b9a;color:white;border:0;cursor:pointer}';
    const b = document.createElement('button');
    b.textContent = 'Save to App Workspace';
    b.addEventListener('click', async () => {
      let code = readCode(card);
      if (!code.value) {
        const codeTab = [...card.querySelectorAll('button,[role="tab"]')].find(x => /^\s*code\s*$/i.test(x.innerText || ''));
        if (codeTab) { codeTab.click(); await new Promise(r => setTimeout(r, 120)); code = readCode(card); }
      }
      if (!code.value && native.readClipboard) code.value = native.readClipboard() || '';
      if (!code.value) { native.showMessage('Open the Code tab, copy the code, then tap Save to App Workspace again.'); return; }
      const lang = languageOf(code.node || card, code.value);
      const path = targetPath(lang, code.value);
      if (native.writeFile(path, code.value)) {
        native.showMessage('Saved ' + path + ' to app-private workspace/');
        native.openDrawer();
      } else native.showMessage('Could not save code. Check the 2 MB file limit.');
    });
    sr.append(st, b);
    header.appendChild(wrap);
  }
  function injectLegacyCodeButtons() {
    document.querySelectorAll('pre > code, pre code').forEach(code => {
      if (code.dataset.gxWorkspaceSave) return;
      const source = (code.innerText || code.textContent || '').trim();
      if (!source) return;
      code.dataset.gxWorkspaceSave = '1';
      const lang = languageOf(code, source);
      const wrap = document.createElement('span');
      wrap.style.cssText = 'display:block!important;text-align:right!important;margin:6px 0!important';
      const sr = wrap.attachShadow({ mode: 'open' });
      const st = document.createElement('style');
      st.textContent = 'button{font:600 12px system-ui;padding:7px 10px;border-radius:8px;background:#245b9a;color:#fff;border:0}';
      const b = document.createElement('button');
      b.textContent = 'Run in Workspace';
      b.addEventListener('click', () => {
        const path = targetPath(lang, source);
        if (native.writeFile(path, source)) native.openDrawer();
        else native.showMessage('Could not save code to workspace/');
      });
      sr.append(st, b);
      (code.parentElement || code).appendChild(wrap);
    });
  }

  function addWorkspaceContext(input) {
    if (!input || input.dataset.gxContextInserted === '1' || !native.workspaceContextEnabled || !native.workspaceContextEnabled()) return;
    const context = native.getWorkspaceContext ? native.getWorkspaceContext() : '';
    if (!context) return;
    const prefix = '[Workspace Context]\n' + context + '\n[End Workspace Context]\n\n';
    const value = input.value !== undefined ? input.value : (input.innerText || input.textContent || '');
    if (value.startsWith(prefix)) return;
    const next = prefix + value;
    if (input.value !== undefined) {
      const proto = Object.getPrototypeOf(input), desc = Object.getOwnPropertyDescriptor(proto, 'value');
      if (desc && desc.set) desc.set.call(input, next); else input.value = next;
    } else input.textContent = next;
    input.dispatchEvent(new Event('input', { bubbles: true }));
    input.dataset.gxContextInserted = '1';
    setTimeout(() => { try { delete input.dataset.gxContextInserted; } catch (_) {} }, 1200);
  }
  function composer() {
    return document.querySelector('textarea:not([disabled])') ||
      document.querySelector('[contenteditable="true"][data-testid], [contenteditable="true"]');
  }
  document.addEventListener('click', event => {
    const b = event.target.closest?.('button,[role="button"]');
    if (b && /send|submit/i.test((b.innerText || '') + ' ' + (b.getAttribute('aria-label') || ''))) addWorkspaceContext(composer());
  }, true);
  document.addEventListener('keydown', event => {
    if (event.key === 'Enter' && !event.shiftKey) addWorkspaceContext(composer());
  }, true);

  const seenTools = new WeakSet();
  function parseToolMarker(text) {
    const raw = String(text || '').trim();
    if (!raw || /[\r\n]/.test(raw) || raw[0] !== '{' || raw[raw.length - 1] !== '}') return null;
    let obj;
    try { obj = JSON.parse(raw); } catch (_) { return null; }
    if (!obj || typeof obj !== 'object' || Array.isArray(obj)) return null;
    const keys = Object.keys(obj).sort();
    if (obj.tool === 'workspace_list') {
      if (keys.length !== 1 || keys[0] !== 'tool') return null;
    } else if (obj.tool === 'workspace_read') {
      if (keys.length !== 2 || keys[0] !== 'path' || keys[1] !== 'tool' ||
          typeof obj.path !== 'string' || !obj.path.trim()) return null;
    } else if (obj.tool === 'workspace_write') {
      if (keys.length !== 3 || keys[0] !== 'content' || keys[1] !== 'path' || keys[2] !== 'tool' ||
          typeof obj.path !== 'string' || !obj.path.trim() || typeof obj.content !== 'string') return null;
    } else return null;
    return { raw, obj };
  }
  function inspectToolMarkers() {
    const nodes = document.querySelectorAll('[data-message-author-role="assistant"],[data-testid*="message"],.markdown');
    nodes.forEach(node => {
      if (seenTools.has(node) || node.closest?.('[data-gx-workspace-tool-handled="1"]') ||
          node.querySelector?.('[data-gx-workspace-tool-handled="1"]')) return;
      const parsed = parseToolMarker((node.innerText || node.textContent || '').trim());
      if (!parsed) return;
      seenTools.add(node);
      node.dataset.gxWorkspaceToolHandled = '1';
      const card = document.createElement('div');
      card.style.cssText = 'margin:8px 0;padding:10px;border:1px solid #c18b35;border-radius:10px;background:#fff8e8;color:#222;font:13px system-ui';
      const label = document.createElement('div');
      label.textContent = 'Workspace tool request: ' + parsed.obj.tool + (parsed.obj.path ? ' · ' + parsed.obj.path : '');
      const approve = document.createElement('button');
      approve.textContent = 'Review and approve';
      approve.style.cssText = 'margin-top:8px;padding:7px 10px;border:0;border-radius:7px;background:#245b9a;color:white';
      approve.onclick = () => native.requestTool(parsed.raw);
      card.append(label, approve);
      node.appendChild(card);
    });
  }
  function scan() {
    attachOverlay();
    findArtifactCards().forEach(injectCardButton);
    injectLegacyCodeButtons();
    inspectToolMarkers();
  }
  const observer = new MutationObserver(scan);
  observer.observe(document.documentElement, { childList: true, subtree: true, attributes: true, attributeFilter: ['class', 'aria-selected', 'data-state'] });
  let lastUrl = location.href;
  setInterval(() => { if (location.href !== lastUrl) { lastUrl = location.href; scan(); } attachOverlay(); }, 700);
  scan();
})();