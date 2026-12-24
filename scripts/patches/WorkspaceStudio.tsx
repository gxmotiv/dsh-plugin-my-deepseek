import { useEffect, useMemo, useState } from 'react'
type Entry={path:string;directory:boolean}
type Api={listFiles():Promise<{files:Entry[]}>;readFile(o:{path:string}):Promise<{content:string}>;writeFile(o:{path:string;content:string}):Promise<{saved:boolean}>;deleteFile(o:{path:string}):Promise<void>;renameFile(o:{from:string;to:string}):Promise<{renamed:boolean}>}
const getApi=():Api|undefined=>{const c=(globalThis as any).Capacitor;return c?.isPluginAvailable?.('Workspace')?c.Plugins?.Workspace as Api:undefined}
const preview='https://appassets.androidplatform.net/workspace/index.html'
export const WorkspaceStudio=()=>{
 const api=useMemo(getApi,[]),[tab,setTab]=useState<'workspace'|'preview'>('workspace'),[files,setFiles]=useState<Entry[]>([]),[active,setActive]=useState(''),[content,setContent]=useState(''),[name,setName]=useState(''),[rename,setRename]=useState(''),[logs,setLogs]=useState<string[]>([]),[reload,setReload]=useState(0)
 const refresh=async()=>{if(api)setFiles((await api.listFiles()).files??[])}
 useEffect(()=>{void refresh().catch(e=>setLogs(v=>v.concat(String(e))))},[])
 useEffect(()=>{const h=(e:MessageEvent)=>{if(e.data?.__workspaceLog)setLogs(v=>v.concat('['+e.data.type+'] '+e.data.message).slice(-100))};window.addEventListener('message',h);return()=>window.removeEventListener('message',h)},[])
 const open=async(p:string)=>{if(!api)return;const r=await api.readFile({path:p});setActive(p);setRename(p);setContent(r.content)}
 const save=async()=>{if(api&&active){await api.writeFile({path:active,content});await refresh();setLogs(v=>v.concat('Saved '+active))}}
 const create=async()=>{if(api&&name.trim()){await api.writeFile({path:name.trim(),content:''});setActive(name.trim());setContent('');setRename(name.trim());setName('');await refresh()}}
 const remove=async()=>{if(api&&active){await api.deleteFile({path:active});setActive('');setContent('');await refresh()}}
 const move=async()=>{if(api&&active&&rename.trim()!==active){await api.renameFile({from:active,to:rename.trim()});setActive(rename.trim());await refresh()}}
 if(!api)return <div style={{padding:16}}>Workspace native plugin is unavailable.</div>
 return <section style={{height:'100%',minHeight:0,display:'flex',flexDirection:'column',gap:8,padding:10}}>
  <nav style={{display:'flex',gap:8}}><button onClick={()=>setTab('workspace')} aria-pressed={tab==='workspace'}>Workspace</button><button onClick={()=>setTab('preview')} aria-pressed={tab==='preview'}>Preview</button></nav>
  {tab==='workspace'?<div style={{display:'flex',flexDirection:'column',gap:8,minHeight:0,flex:1}}>
   <div style={{display:'flex',gap:6}}><input value={name} onChange={e=>setName(e.target.value)} placeholder="new-file.js" style={{minWidth:0,flex:1}}/><button onClick={()=>void create()}>Create</button></div>
   <div style={{overflow:'auto',maxHeight:'25%',border:'1px solid #8885',padding:6}}>{files.map(f=><button key={f.path} onClick={()=>void open(f.path)} style={{display:'block',width:'100%',textAlign:'left',padding:5}}>{f.directory?'📁':'📄'} {f.path}</button>)}</div>
   <input value={rename} onChange={e=>setRename(e.target.value)} placeholder="File path"/>
   <textarea value={content} onChange={e=>setContent(e.target.value)} spellCheck={false} style={{flex:1,minHeight:160,width:'100%',fontFamily:'monospace',fontSize:12}}/>
   <div style={{display:'flex',gap:6,flexWrap:'wrap'}}><button onClick={()=>void save()}>Save</button><button onClick={()=>void move()}>Rename</button><button onClick={()=>void remove()}>Delete</button><button onClick={()=>setTab('preview')}>Run / Preview</button></div>
  </div>:<div style={{display:'flex',flexDirection:'column',minHeight:0,flex:1,gap:6}}><button onClick={()=>setReload(v=>v+1)}>Run / Reload</button><iframe key={reload} title="Workspace preview" src={preview+'?run='+reload} style={{width:'100%',flex:1,minHeight:180,border:'1px solid #8885',background:'white'}}/><div style={{height:110,overflow:'auto',background:'#111',color:'#ddd',font:'11px monospace',padding:6}}>{logs.map((l,i)=><div key={i}>{l}</div>)}</div></div>}
 </section>
}