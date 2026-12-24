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
    @JavascriptInterface public boolean workspaceContextEnabled(){return contextEnabled;}
    @JavascriptInterface public void setWorkspaceContextEnabled(boolean enabled){contextEnabled=enabled;}
    @JavascriptInterface public String getWorkspaceContext(){
        try { JSONArray files=new JSONArray(); walk(root,"",files); StringBuilder out=new StringBuilder("Available app-private workspace files:\n"); for(int i=0;i<files.length();i++){JSONObject f=files.getJSONObject(i);out.append("- ").append(f.getString("path")).append(f.optBoolean("directory")?"/":"\n");} return out.toString(); }
        catch(Exception e){return "Workspace context unavailable.";}
    }
    @JavascriptInterface public String listFiles(){try{JSONArray a=new JSONArray();walk(root,"",a);return a.toString();}catch(Exception e){return "[]";}}
    private void walk(File d,String prefix,JSONArray out)throws Exception{File[] a=d.listFiles();if(a==null)return;java.util.Arrays.sort(a,(x,y)->x.getName().compareToIgnoreCase(y.getName()));for(File f:a){String p=prefix.isEmpty()?f.getName():prefix+"/"+f.getName();out.put(new JSONObject().put("path",p).put("directory",f.isDirectory()));if(f.isDirectory())walk(f,p,out);}}
    @JavascriptInterface public String readFile(String p){try{File f=resolve(p);if(!f.isFile()||f.length()>2097152)return "";return new String(Files.readAllBytes(f.toPath()),StandardCharsets.UTF_8);}catch(Exception e){return "";}}
    @JavascriptInterface public boolean writeFile(String p,String s){try{byte[] b=(s==null?"":s).getBytes(StandardCharsets.UTF_8);if(b.length>2097152)return false;File f=resolve(p),d=f.getParentFile();if(d!=null&&!d.exists()&&!d.mkdirs())return false;Files.write(f.toPath(),b);return true;}catch(Exception e){return false;}}
    @JavascriptInterface public boolean deleteFile(String p){try{File f=resolve(p);return f.exists()&&deleteTree(f);}catch(Exception e){return false;}}
    @JavascriptInterface public boolean renameFile(String a,String b){try{File f=resolve(a),t=resolve(b),d=t.getParentFile();if(d!=null&&!d.exists()&&!d.mkdirs())return false;return f.exists()&&!t.exists()&&f.renameTo(t);}catch(Exception e){return false;}}
    @JavascriptInterface public void showMissingFilesWarning(String missing) {
        String prompt = "Please provide the missing " + (missing == null ? "styles.css and app.js" : missing.replace(",", " and ")) +
            " as separate fenced code blocks, matching the existing index.html references. Do not resend index.html.";
        activity.runOnUiThread(() -> new AlertDialog.Builder(activity)
            .setTitle("Workspace files missing")
            .setMessage("Referenced files missing — ask DeepSeek for styles.css and app.js")
            .setNegativeButton("Close", null)
            .setPositiveButton("Insert follow-up prompt", (dialog, which) -> {
                WebView view = activity.getDeepSeekWebView();
                if (view != null) view.evaluateJavascript("(function(){var e=document.querySelector('textarea:not([disabled])')||document.querySelector('[contenteditable=true]');if(!e)return;var v=" + JSONObject.quote(prompt) + ";if(e.value!==undefined){var p=Object.getPrototypeOf(e),d=Object.getOwnPropertyDescriptor(p,'value');if(d&&d.set)d.set.call(e,v);else e.value=v;}else e.textContent=v;e.dispatchEvent(new Event('input',{bubbles:true}));e.focus();})();", null);
            }).show());
    }
    @JavascriptInterface public String saveCodeBlocks(String payload, boolean preview) {
        try {
            if (payload == null || payload.length() > 9000000) return "error";
            JSONArray files = new JSONArray(payload);
            if (files.length() < 1 || files.length() > 20) return "error";
            java.util.HashSet<String> names = new java.util.HashSet<>();
            java.util.ArrayList<File> targets = new java.util.ArrayList<>();
            java.util.ArrayList<byte[]> contents = new java.util.ArrayList<>();
            for (int i=0;i<files.length();i++) {
                JSONObject item=files.getJSONObject(i);
                if (item.length()!=3) return "error";
                String path=item.getString("path"), content=item.getString("content"), lang=item.getString("lang");
                if (!("html".equals(lang)||"css".equals(lang)||"js".equals(lang)||"ts".equals(lang))) return "error";
                String base = "html".equals(lang) ? "index" : "css".equals(lang) ? "styles" : "app";
                String ext = "html".equals(lang) ? "html" : "css".equals(lang) ? "css" : "js".equals(lang) ? "js" : "ts";
                if (!path.matches(base + "(-[2-9]|-[1-9][0-9]+)?\\." + ext)) return "error";
                if (!names.add(path)) return "error";
                byte[] bytes=content.getBytes(StandardCharsets.UTF_8);
                if(bytes.length>2097152)return "error";
                File target=resolve(path);targets.add(target);contents.add(bytes);
            }
            for(int i=0;i<targets.size();i++){
                File parent=targets.get(i).getParentFile();
                if(parent!=null&&!parent.exists()&&!parent.mkdirs())return "error";
                File temp=new File(parent,targets.get(i).getName()+".gx-tmp");
                Files.write(temp.toPath(),contents.get(i));
                if(targets.get(i).exists()&&!targets.get(i).delete()){temp.delete();return "error";}
                if(!temp.renameTo(targets.get(i))){temp.delete();return "error";}
            }
            if(preview && new File(root,"index.html").isFile()) activity.runOnUiThread(()->WorkspaceDrawer.showPreview(activity));
            return "saved";
        } catch(Exception e) { return "error"; }
    }
    @JavascriptInterface public void requestTool(String raw){
        try {
            if(raw==null||raw.length()>2100000)return;
            JSONObject req=new JSONObject(raw);
            String tool=req.getString("tool");
            String path="";
            String content="";
            if("workspace_list".equals(tool)){
                if(req.length()!=1)return;
            }else if("workspace_read".equals(tool)){
                if(req.length()!=2||!req.has("path"))return;
                path=req.getString("path");
                if(path.trim().isEmpty())return;
            }else if("workspace_write".equals(tool)){
                if(req.length()!=3||!req.has("path")||!req.has("content"))return;
                path=req.getString("path");
                content=req.getString("content");
                if(path.trim().isEmpty()||content.getBytes(StandardCharsets.UTF_8).length>2097152)return;
            }else return;
            final String selectedPath=path;
            final String selectedContent=content;
            final String selectedTool=tool;
            activity.runOnUiThread(()->new AlertDialog.Builder(activity).setTitle("Approve Workspace tool")
                .setMessage(selectedTool+(selectedPath.isEmpty()?"":"\n"+selectedPath)+(selectedTool.equals("workspace_write")?"\n\nWrite "+selectedContent.length()+" characters?":""))
                .setNegativeButton("Reject",(d,w)->sendResult("Rejected by user."))
                .setPositiveButton("Approve",(d,w)->{try{
                    String result;
                    if(selectedTool.equals("workspace_write")){if(!writeFile(selectedPath,selectedContent))throw new Exception("Write failed or file exceeds 2 MB");result="Saved "+selectedPath;}
                    else if(selectedTool.equals("workspace_read")){result=readFile(selectedPath);if(result.isEmpty())result="File is empty or unavailable: "+selectedPath;}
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