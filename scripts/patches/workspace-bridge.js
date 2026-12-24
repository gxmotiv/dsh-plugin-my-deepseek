(function(){
 if(window.__gxWorkspaceBridgeInstalled)return;
 var n=window.WorkspaceNative;if(!n)return;window.__gxWorkspaceBridgeInstalled=true;
 var host=document.createElement('div');host.style.cssText='position:fixed;z-index:2147483647;right:14px;bottom:18px';document.documentElement.appendChild(host);
 var root=host.attachShadow({mode:'open'}),style=document.createElement('style');
 style.textContent='button{font:14px system-ui;color:#fff;background:#245b9a;border:0;border-radius:24px;padding:11px 15px;box-shadow:0 4px 18px #0008}';
 root.append(style);var fab=document.createElement('button');fab.textContent='Workspace';fab.onclick=function(){n.openDrawer()};root.append(fab);
 function language(code){var s=((code.className||'')+' '+(code.parentElement.className||'')).toLowerCase();var m=s.match(/(html|css|javascript|typescript|jsx|tsx|react|js|ts)/);return m?m[1]:''}
 function run(code,lang){var p=/^\\s*(<!doctype html|<html)/i.test(code)||lang==='html'?'index.html':lang==='css'?'styles.css':'app.js';if(n.writeFile(p,code))n.openDrawer()}
 function scan(){document.querySelectorAll('pre > code').forEach(c=>{if(c.dataset.gxWorkspaceAction)return;var l=language(c);if(!l)return;c.dataset.gxWorkspaceAction='1';var b=document.createElement('button');b.textContent='Run in Workspace';b.style.cssText='display:block;margin:6px 0 0 auto;padding:7px 10px;border-radius:8px;background:#245b9a;color:#fff;border:0';b.onclick=function(){run(c.innerText,l)};c.parentElement.appendChild(b)})}
 var observer=new MutationObserver(scan);observer.observe(document.documentElement,{childList:true,subtree:true});var href=location.href;setInterval(function(){if(location.href!==href){href=location.href;scan()}},800);scan();
})();
