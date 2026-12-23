import { useEffect, useState, type CSSProperties } from 'react'
import { LOCAL_GATEWAY_ORIGIN, nativeGateway } from '../shared/local-gateway.js'

type Provider = { id:string; name:string; baseUrl:string; apiKeyRef:string; model:string; dailyRequestCap:number; rpmCap:number; priority:number; enabled:boolean; maxTokens:number; hasKey?:boolean; freeNote?:string; freeTierEligible?:boolean }
type Usage = { providers?:Record<string,{requests?:number;prompt_tokens?:number;completion_tokens?:number;total_tokens?:number}>; resetAt?:string; rateHeaders?:Record<string,Record<string,string|number>> }
const field:CSSProperties={width:'100%',boxSizing:'border-box',padding:8,borderRadius:7,border:'1px solid var(--dsc-border, #7777)',background:'transparent',color:'inherit'}
const button:CSSProperties={padding:'7px 10px',borderRadius:7,border:'1px solid var(--dsc-border, #7777)',background:'transparent',color:'inherit'}
const fresh=():Provider=>({id:'',name:'',baseUrl:'',apiKeyRef:'',model:'',dailyRequestCap:0,rpmCap:0,priority:50,enabled:false,maxTokens:4096,freeTierEligible:true})

export const ProviderSettings=()=>{
 const [providers,setProviders]=useState<Provider[]>([]),[usage,setUsage]=useState<Usage>({}),[message,setMessage]=useState('')
 const [busy,setBusy]=useState(false),[custom,setCustom]=useState<Provider|null>(null)
 const [models,setModels]=useState<Record<string,string[]>>({}),[tests,setTests]=useState<Record<string,string>>({})
 const native=nativeGateway()
 const reload=async()=>{
  const [p,u]=await Promise.all([
   fetch(`${LOCAL_GATEWAY_ORIGIN}/providers`).then(r=>{if(!r.ok)throw Error(`Providers HTTP ${r.status}`);return r.json() as Promise<Provider[]>}),
   fetch(`${LOCAL_GATEWAY_ORIGIN}/usage`).then(r=>r.ok?r.json() as Promise<Usage>:Promise.resolve({}))
  ]);setProviders(p);setUsage(u)
 }
 useEffect(()=>{let alive=true;void reload().catch(e=>setMessage(String(e)));const timer=window.setInterval(()=>{if(alive)void fetch(`${LOCAL_GATEWAY_ORIGIN}/usage`).then(r=>r.ok?r.json():null).then(v=>{if(v&&alive)setUsage(v)}).catch(()=>{})},5000);return()=>{alive=false;window.clearInterval(timer)}},[])
 const update=(id:string,patch:Partial<Provider>)=>setProviders(old=>old.map(p=>p.id===id?{...p,...patch}:p))
 const save=async(p:Provider,isCustom=false)=>{
  setBusy(true);setMessage('')
  try{const r=await fetch(`${LOCAL_GATEWAY_ORIGIN}/providers`,{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(p)});if(!r.ok)throw Error(`Save failed: HTTP ${r.status}`);await reload();if(isCustom)setCustom(null);setMessage(`${p.name} saved.`)}
  catch(e){setMessage(e instanceof Error?e.message:String(e))}finally{setBusy(false)}
 }
 const addKey=async(p:Provider)=>{if(!native){setMessage('Native LocalGateway plugin unavailable.');return}try{await native.enterProviderKey({providerId:p.id});await reload();setMessage('Key encrypted in Android Keystore.')}catch(e){setMessage(String(e))}}
 const removeKey=async(p:Provider)=>{if(!native)return;try{await native.removeProviderKey({providerId:p.id});await reload();setMessage('Provider key removed.')}catch(e){setMessage(String(e))}}
 const test=async(p:Provider)=>{if(!native)return;setBusy(true);try{const r=await native.testProviderKey({providerId:p.id});setModels(old=>({...old,[p.id]:r.models??[]}));setTests(old=>({...old,[p.id]:`GET /models · HTTP ${r.status}${r.ok?' · OK':` · ${r.message??'failed'}`}`}))}catch(e){setTests(old=>({...old,[p.id]:String(e)}))}finally{setBusy(false)}}
 const rows=Object.values(usage.providers??{}),total=rows.reduce((a,p)=>({requests:a.requests+(p.requests??0),input:a.input+(p.prompt_tokens??0),output:a.output+(p.completion_tokens??0)}),{requests:0,input:0,output:0})
 const editor=(p:Provider,customMode=false)=>{
  const patch=(v:Partial<Provider>)=>customMode?setCustom({...p,...v}):update(p.id,v)
  const options=models[p.id]??[]
  const rate=usage.rateHeaders?.[p.id]??{}
  const used=usage.providers?.[p.id]?.requests??0
  return <section key={p.id||'new-custom'} style={{display:'grid',gap:7,padding:'12px 0',borderTop:'1px solid var(--dsc-border, #7774)'}}>
   <strong>{p.name||'Custom provider'}</strong>
   {customMode?<label>Provider ID<input style={field} value={p.id} placeholder="my-provider" onChange={e=>patch({id:e.target.value.toLowerCase().replace(/[^a-z0-9-]/g,'-')})}/></label>:null}
   <label>Name<input style={field} value={p.name} onChange={e=>patch({name:e.target.value})}/></label>
   <label>Base URL<input style={field} value={p.baseUrl} placeholder="https://api.example.com/v1" onChange={e=>patch({baseUrl:e.target.value})}/></label>
   <label>Model{options.length?<select style={field} value={p.model} onChange={e=>patch({model:e.target.value})}><option value="">Choose model</option>{options.map(m=><option key={m}>{m}</option>)}</select>:<input style={field} value={p.model} placeholder="model-id; test key to load picker" onChange={e=>patch({model:e.target.value})}/>}</label>
   <div style={{display:'grid',gridTemplateColumns:'repeat(3,minmax(0,1fr))',gap:6}}>
    <label style={{fontSize:11}}>Daily cap<input style={field} type="number" min="0" value={p.dailyRequestCap} onChange={e=>patch({dailyRequestCap:Math.max(0,Number(e.target.value))})}/></label>
    <label style={{fontSize:11}}>RPM cap<input style={field} type="number" min="0" value={p.rpmCap} onChange={e=>patch({rpmCap:Math.max(0,Number(e.target.value))})}/></label>
    <label style={{fontSize:11}}>Priority<input style={field} type="number" min="1" value={p.priority} onChange={e=>patch({priority:Math.max(1,Number(e.target.value))})}/></label>
   </div>
   <label><input type="checkbox" checked={p.enabled} onChange={e=>patch({enabled:e.target.checked})}/> Enabled</label>
   <div style={{display:'flex',flexWrap:'wrap',gap:6}}>
    <button style={button} type="button" disabled={!p.id} onClick={()=>void addKey(p)}>Paste / replace key</button>
    <button style={button} type="button" disabled={!p.hasKey||busy} onClick={()=>void test(p)}>Test key (GET /models)</button>
    <button style={button} type="button" disabled={!p.hasKey} onClick={()=>void removeKey(p)}>Remove key</button>
    <button style={button} type="button" disabled={busy||!p.id} onClick={()=>void save(p,customMode)}>{customMode?'Add provider':'Save settings'}</button>
   </div>
   <small>{p.hasKey?'Key saved in Keystore':'No key saved'} · {p.dailyRequestCap>0?Math.max(0,p.dailyRequestCap-used)+' local requests remaining':'Provider quota dynamic'} · Remaining requests: {rate['x-ratelimit-remaining-requests']??'—'} · Remaining tokens: {rate['x-ratelimit-remaining-tokens']??'—'}</small>
   <small style={{overflowWrap:'anywhere'}}>{tests[p.id]??p.freeNote}</small>
  </section>
 }
 return <div data-testid="ProviderSettings" style={{marginTop:12,padding:12,border:'1px solid var(--dsc-border, #7775)',borderRadius:10}}>
  <h3 style={{margin:'0 0 8px'}}>Provider presets and custom providers</h3>
  <p style={{fontSize:12,opacity:.75}}>Keys are entered in a native password dialog and encrypted by Android Keystore. They are never returned to the WebView.</p>
  <strong>Usage today (UTC)</strong>
  <div style={{fontSize:13,margin:'5px 0 10px'}}>Requests: {total.requests} · Input tokens: {total.input} · Output tokens: {total.output} · Reset: {usage.resetAt?new Date(usage.resetAt).toLocaleTimeString():'00:00 UTC'}</div>
  {providers.map(p=>editor(p))}
  {custom?editor(custom,true):<button type="button" style={button} onClick={()=>setCustom(fresh())}>Add custom provider</button>}
  <div role="status" style={{fontSize:12,marginTop:8,overflowWrap:'anywhere'}}>{message}</div>
 </div>
}