package com.wskbuild.mydeepseek;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import org.json.JSONObject;
import org.json.JSONArray;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

public final class WorkspaceJavascriptBridge {
    private static volatile boolean contextEnabled;
    private final MainActivity activity;
    private final File root;
    public WorkspaceJavascriptBridge(MainActivity a) {
        activity=a; root=new File(a.getFilesDir(),"workspace"); if(!root.exists())root.mkdirs();
    }
    @JavascriptInterface public void openDrawer(){activity.runOnUiThread(()->WorkspaceDrawer.show(activity));}
    @JavascriptInterface public void showMessage(String message){activity.runOnUiThread(()->android.widget.Toast.makeText(activity,message,android.widget.Toast.LENGTH_LONG).show());}
    @JavascriptInterface public String readClipboard(){
        try { ClipboardManager cm=(ClipboardManager)activity.getSystemService(Context.CLIPBOARD_SERVICE); ClipData d=cm.getPrimaryClip(); return d==null||d.getItemCount()==0?"":String.valueOf(d.getItemAt(0).coerceToText(activity)); }
        catch(Exception e){return "";}
    }
    public static boolean isContextEnabled(){return contextEnabled;}
    public static void setContextEnabled(boolean enabled){contextEnabled=enabled;}
    @JavascriptInterface public boolean workspaceContextEnabled(){return contextEnabled;}\n    @JavascriptInterface public void setWorkspaceContextEnabled(boolean enabled){contextEnabled=enabled;}\n    @JavascriptInterface public String getWorkspaceContext(){
        try { JSONArray files=new JSONArray(); walk(root,"",files); StringBuilder out=new StringBuilder("Available app-private workspace files:\n"); for(int i=0;i<files.length();i++){JSONObject f=files.getJSONObject(i);out.append("- ").append(f.getString("path")).append(f.optBoolean("directory")?"/":"\n");} return out.toString(); }
        catch(Exception e){return "Workspace context unavailable.";}
    }
    @JavascriptInterface public String listFiles(){try{JSONArray a=new JSONArray();walk(root,"",a);return a.toString();}catch(Exception e){return "[]";}}
    private void walk(File d,String prefix,JSONArray out)throws Exception{File[] a=d.listFiles();if(a==null)return;java.util.Arrays.sort(a,(x,y)->x.getName().compareToIgnoreCase(y.getName()));for(File f:a){String p=prefix.isEmpty()?f.getName():prefix+"/"+f.getName();out.put(new JSONObject().put("path",p).put("directory",f.isDirectory()));if(f.isDirectory())walk(f,p,out);}}
    @JavascriptInterface public String readFile(String p){try{File f=resolve(p);if(!f.isFile()||f.length()>2097152)return "";return new String(Files.readAllBytes(f.toPath()),StandardCharsets.UTF_8);}catch(Exception e){return "";}}
    @JavascriptInterface public boolean writeFile(String p,String s){try{byte[] b=(s==null?"":s).getBytes(StandardCharsets.UTF_8);if(b.length>2097152)return false;File f=resolve(p),d=f.getParentFile();if(d!=null&&!d.exists()&&!d.mkdirs())return false;Files.write(f.toPath(),b);return true;}catch(Exception e){return false;}}
    @JavascriptInterface public boolean deleteFile(String p){try{File f=resolve(p);return f.exists()&&deleteTree(f);}catch(Exception e){return false;}}
    @JavascriptInterface public boolean renameFile(String a,String b){try{File f=resolve(a),t=resolve(b),d=t.getParentFile();if(d!=null&&!d.exists()&&!d.mkdirs())return false;return f.exists()&&!t.exists()&&f.renameTo(t);}catch(Exception e){return false;}}
    @JavascriptInterface public void requestTool(String raw){
        try {
            JSONObject req=new JSONObject(raw); String tool=req.optString("tool","");
            if(!tool.equals("workspace_write")&&!tool.equals("workspace_read")&&!tool.equals("workspace_list"))return;
            String path=req.optString("path",""); String content=req.optString("content","");
            activity.runOnUiThread(()->new AlertDialog.Builder(activity).setTitle("Approve Workspace tool")
                .setMessage(tool+(path.isEmpty()?"":"\n"+path)+(tool.equals("workspace_write")?"\n\nWrite "+content.length()+" characters?":""))
                .setNegativeButton("Reject",(d,w)->sendResult("Rejected by user."))
                .setPositiveButton("Approve",(d,w)->{try{
                    String result;
                    if(tool.equals("workspace_write")){if(!writeFile(path,content))throw new Exception("Write failed or file exceeds 2 MB");result="Saved "+path;}
                    else if(tool.equals("workspace_read")){result=readFile(path);if(result.isEmpty())result="File is empty or unavailable: "+path;}
                    else result=listFiles();
                    sendResult(result);
                }catch(Exception e){sendResult("Workspace tool error: "+e.getMessage());}}).show());
        } catch(Exception ignored) {}
    }
    private void sendResult(String result){
        String js="(function(){var t="+JSONObject.quote("Workspace tool result:\n"+result)+";var e=document.querySelector('textarea')||document.querySelector('[contenteditable=true]');if(!e)return;var p=Object.getPrototypeOf(e),d=Object.getOwnPropertyDescriptor(p,'value');if(d&&d.set)d.set.call(e,t);else e.textContent=t;e.dispatchEvent(new Event('input',{bubbles:true}));e.focus();})();";
        activity.runOnUiThread(()->{WebView v=activity.getDeepSeekWebView();if(v!=null)v.evaluateJavascript(js,null);});
    }
    private File resolve(String raw)throws Exception{if(raw==null||raw.trim().isEmpty())throw new IllegalArgumentException("Workspace path is empty");String p=raw.replace('\\','/');if(p.startsWith("/")||p.indexOf(0)>=0)throw new IllegalArgumentException("Invalid workspace path");File f=new File(root,p).getCanonicalFile();String b=root.getCanonicalPath()+File.separator;if(!f.getPath().equals(root.getCanonicalPath())&&!f.getPath().startsWith(b))throw new SecurityException("Workspace path escapes workspace/");return f;}
    private boolean deleteTree(File f){if(f.isDirectory()){File[] a=f.listFiles();if(a!=null)for(File c:a)if(!deleteTree(c))return false;}return f.delete();}
}