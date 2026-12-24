package com.wskbuild.mydeepseek;
import android.content.Context;
import android.webkit.JavascriptInterface;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
public final class WorkspaceJavascriptBridge {
 private final File root;
 private final MainActivity activity;
 public WorkspaceJavascriptBridge(MainActivity a){activity=a;root=new File(a.getFilesDir(),"workspace");if(!root.exists())root.mkdirs();}
 @JavascriptInterface public void openDrawer(){activity.runOnUiThread(()->WorkspaceDrawer.show(activity));}
 private File resolve(String raw)throws Exception{if(raw==null||raw.trim().isEmpty())throw new IllegalArgumentException("Workspace path is empty");String p=raw.replace('\\','/');if(p.startsWith("/")||p.indexOf(0)>=0)throw new IllegalArgumentException("Invalid workspace path");File f=new File(root,p).getCanonicalFile();String b=root.getCanonicalPath()+File.separator;if(!f.getPath().equals(root.getCanonicalPath())&&!f.getPath().startsWith(b))throw new SecurityException("Workspace path escapes workspace/");return f;}
 @JavascriptInterface public String listFiles(){try{JSONArray a=new JSONArray();walk(root,"",a);return a.toString();}catch(Exception e){return "[]";}}
 private void walk(File d,String prefix,JSONArray out)throws Exception{File[] a=d.listFiles();if(a==null)return;java.util.Arrays.sort(a,(x,y)->x.getName().compareToIgnoreCase(y.getName()));for(File f:a){String p=prefix.isEmpty()?f.getName():prefix+"/"+f.getName();out.put(new JSONObject().put("path",p).put("directory",f.isDirectory()));if(f.isDirectory())walk(f,p,out);}}
 @JavascriptInterface public String readFile(String p){try{File f=resolve(p);if(!f.isFile()||f.length()>2097152)return "";return new String(Files.readAllBytes(f.toPath()),StandardCharsets.UTF_8);}catch(Exception e){return "";}}
 @JavascriptInterface public boolean writeFile(String p,String s){try{byte[] b=(s==null?"":s).getBytes(StandardCharsets.UTF_8);if(b.length>2097152)return false;File f=resolve(p),d=f.getParentFile();if(d!=null&&!d.exists()&&!d.mkdirs())return false;Files.write(f.toPath(),b);return true;}catch(Exception e){return false;}}
 @JavascriptInterface public boolean deleteFile(String p){try{File f=resolve(p);return f.exists()&&deleteTree(f);}catch(Exception e){return false;}}
 @JavascriptInterface public boolean renameFile(String a,String b){try{File f=resolve(a),t=resolve(b),d=t.getParentFile();if(d!=null&&!d.exists()&&!d.mkdirs())return false;return f.exists()&&!t.exists()&&f.renameTo(t);}catch(Exception e){return false;}}
 private boolean deleteTree(File f){if(f.isDirectory()){File[] a=f.listFiles();if(a!=null)for(File c:a)if(!deleteTree(c))return false;}return f.delete();}
}