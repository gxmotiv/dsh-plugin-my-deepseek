package com.wskbuild.mydeepseek;
import android.content.Context;
import android.net.Uri;
import android.webkit.WebResourceResponse;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
public final class WorkspacePreviewHandler {
 private WorkspacePreviewHandler(){}
 public static WebResourceResponse intercept(Context c,Uri u){
  if(u==null||!"appassets.androidplatform.net".equalsIgnoreCase(u.getHost()))return null;
  String p=u.getPath()==null?"":u.getPath();if(!p.startsWith("/workspace/"))return null;
  try{
   File root=new File(c.getFilesDir(),"workspace").getCanonicalFile();String rel=p.substring(11);if(rel.isEmpty())rel="index.html";
   File f=new File(root,rel).getCanonicalFile();String base=root.getCanonicalPath()+File.separator;
   if(!f.getPath().startsWith(base)||!f.isFile()||f.length()>2097152)return response(404,"text/plain","Not found");
   byte[] data=Files.readAllBytes(f.toPath());String n=f.getName().toLowerCase(Locale.ROOT);
   String mime=n.endsWith(".html")?"text/html":n.endsWith(".css")?"text/css":n.endsWith(".js")||n.endsWith(".mjs")?"application/javascript":n.endsWith(".json")?"application/json":n.endsWith(".svg")?"image/svg+xml":n.endsWith(".png")?"image/png":n.endsWith(".jpg")||n.endsWith(".jpeg")?"image/jpeg":"text/plain";
   if(n.endsWith(".html")){String html=new String(data,StandardCharsets.UTF_8);String monitor="<script>(function(){function s(t,a){try{parent.postMessage({__workspaceLog:true,type:t,message:Array.from(a).map(x=>typeof x==='string'?x:JSON.stringify(x)).join(' ')},'*')}catch(e){}}['log','warn','error','info'].forEach(k=>{let o=console[k];console[k]=function(){s(k,arguments);if(o)o.apply(console,arguments)}});addEventListener('error',e=>s('error',[e.message+' @ '+e.filename+':'+e.lineno]));addEventListener('unhandledrejection',e=>s('error',[e.reason]));})();</script>";int h=html.toLowerCase(Locale.ROOT).indexOf("<head>");html=h>=0?html.substring(0,h+6)+monitor+html.substring(h+6):monitor+html;data=html.getBytes(StandardCharsets.UTF_8);}
   return new WebResourceResponse(mime,"UTF-8",200,"OK",Collections.singletonMap("Access-Control-Allow-Origin","*"),new ByteArrayInputStream(data));
  }catch(Exception e){return response(500,"text/plain","Preview error: "+e.getMessage());}
 }
 private static WebResourceResponse response(int c,String m,String b){return new WebResourceResponse(m,"UTF-8",c,c==404?"Not Found":"Error",Collections.emptyMap(),new ByteArrayInputStream(b.getBytes(StandardCharsets.UTF_8)));}
}