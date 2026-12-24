package com.wskbuild.mydeepseek.gateway;

import com.wskbuild.mydeepseek.WorkspaceDrawer;
import android.content.*;import android.net.Uri;import android.webkit.*;import java.io.*;import java.net.*;import java.nio.charset.StandardCharsets;import org.json.*;
/** Explicit tool allow-list; no shell or arbitrary execution. */
public final class AgentTools {
 private AgentTools(){}
 public static boolean allowed(String n){return "workspace_read".equals(n)||"workspace_write".equals(n)||"workspace_list".equals(n)||"web_fetch".equals(n)||"open_url".equals(n)||"clipboard_read".equals(n)||"clipboard_write".equals(n)||"preview_refresh".equals(n);}
 public static boolean needsApproval(String mode,String n){return "master".equals(mode)||"workspace_write".equals(n)||"open_url".equals(n)||"clipboard_read".equals(n)||"clipboard_write".equals(n);}
 public static String execute(Context c,String n,JSONObject a)throws Exception{if(!allowed(n))throw new SecurityException("Tool is not allow-listed");switch(n){
 case "workspace_read":return read(c,a.optString("path",""));
 case "workspace_write":return write(c,a.optString("path",""),a.optString("content",""));
 case "workspace_list":return list(c,a.optString("path",""));
 case "web_fetch":return fetch(a.optString("url",""));
 case "open_url":{String u=publicUrl(a.optString("url",""));Intent i=new Intent(Intent.ACTION_VIEW,Uri.parse(u));i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);c.startActivity(i);return "Opened "+u;}
 case "clipboard_read":{ClipboardManager m=(ClipboardManager)c.getSystemService(Context.CLIPBOARD_SERVICE);ClipData d=m==null?null:m.getPrimaryClip();return d==null||d.getItemCount()==0?"":String.valueOf(d.getItemAt(0).coerceToText(c));}
 case "clipboard_write":{ClipboardManager m=(ClipboardManager)c.getSystemService(Context.CLIPBOARD_SERVICE);if(m==null)throw new IllegalStateException("Clipboard unavailable");m.setPrimaryClip(ClipData.newPlainText("Agent",a.optString("text","")));return "Clipboard updated";}
 case "preview_refresh":WorkspaceDrawer.refreshCurrentPreview();return "Preview refresh requested";
 default:throw new SecurityException("Unsupported tool");}}
 private static File root(Context c){File f=new File(c.getFilesDir(),"workspace");f.mkdirs();return f;}
 private static File safe(Context c,String p)throws Exception{if(p.trim().isEmpty())throw new IllegalArgumentException("Workspace path required");p=p.replace('\\','/');if(p.startsWith("/")||p.contains("..")||p.indexOf(':')>=0)throw new SecurityException("Relative workspace path required");File r=root(c).getCanonicalFile(),f=new File(r,p).getCanonicalFile();if(!f.getPath().startsWith(r.getPath()+File.separator))throw new SecurityException("Path outside workspace");return f;}
 private static String read(Context c,String p)throws Exception{File f=safe(c,p);if(!f.isFile()||f.length()>524288)throw new IllegalArgumentException("File missing or exceeds 512 KiB");try(FileInputStream in=new FileInputStream(f)){byte[] b=new byte[(int)f.length()];int n=in.read(b);return new String(b,0,Math.max(0,n),StandardCharsets.UTF_8);}}
 private static String write(Context c,String p,String v)throws Exception{if(v.length()>524288)throw new IllegalArgumentException("File exceeds 512 KiB");File f=safe(c,p);f.getParentFile().mkdirs();try(FileOutputStream o=new FileOutputStream(f)){o.write(v.getBytes(StandardCharsets.UTF_8));}return "Saved "+p;}
 private static String list(Context c,String p)throws Exception{File f=p.trim().isEmpty()?root(c):safe(c,p);if(!f.isDirectory())throw new IllegalArgumentException("Folder not found");JSONArray a=new JSONArray();String[] names=f.list();if(names!=null)for(String s:names)a.put(s);return a.toString();}
 private static String publicUrl(String v)throws Exception{Uri u=Uri.parse(v);String h=u.getHost(),s=u.getScheme();if(h==null||!("http".equalsIgnoreCase(s)||"https".equalsIgnoreCase(s)))throw new IllegalArgumentException("Only HTTP/HTTPS URLs allowed");if(h.equalsIgnoreCase("localhost")||h.equals("127.0.0.1")||h.startsWith("10.")||h.startsWith("192.168.")||h.startsWith("169.254."))throw new SecurityException("Private network URL blocked");return u.toString();}
 private static String fetch(String v)throws Exception{HttpURLConnection c=(HttpURLConnection)new URL(publicUrl(v)).openConnection();c.setConnectTimeout(10000);c.setReadTimeout(12000);c.setInstanceFollowRedirects(false);int code=c.getResponseCode();if(code>=300&&code<400)throw new SecurityException("Redirect refused");InputStream in=code>=400?c.getErrorStream():c.getInputStream();if(in==null)return "HTTP "+code;ByteArrayOutputStream o=new ByteArrayOutputStream();byte[] b=new byte[4096];int n;while((n=in.read(b))>0){if(o.size()+n>262144)break;o.write(b,0,n);}c.disconnect();return "HTTP "+code+"\n"+new String(o.toByteArray(),StandardCharsets.UTF_8);}
}