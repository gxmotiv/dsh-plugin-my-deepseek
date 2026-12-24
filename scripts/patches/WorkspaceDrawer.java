package com.wskbuild.mydeepseek;

import com.wskbuild.mydeepseek.gateway.AgentPanelView;

import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.ConsoleMessage;
import android.webkit.WebChromeClient;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

public final class WorkspaceDrawer {
    private static volatile java.lang.ref.WeakReference<WebView> currentPreview = new java.lang.ref.WeakReference<>(null);
    private WorkspaceDrawer() {}
    public static void refreshCurrentPreview() {
        WebView view=currentPreview.get();
        if(view!=null) view.post(()->view.loadUrl("https://appassets.androidplatform.net/workspace/index.html?run="+System.currentTimeMillis()));
    }
    public static void showPreview(MainActivity activity) { show(activity, true); }\n    public static void show(MainActivity activity) { show(activity, false); }\n    private static void show(MainActivity activity, boolean openPreview) {
        Dialog dialog = new Dialog(activity);
        LinearLayout root = new LinearLayout(activity); root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(14, 12, 14, 12); root.setBackgroundColor(Color.rgb(20,24,30));
        LinearLayout header = row(activity);
        TextView title = text(activity,"Workspace",18); title.setTypeface(null,Typeface.BOLD);
        Button close = button(activity,"Close"); close.setOnClickListener(v -> dialog.dismiss());
        header.addView(title,new LinearLayout.LayoutParams(0,-2,1)); header.addView(close);
        root.addView(header);
        LinearLayout tabs = row(activity);
        Button workTab=button(activity,"Workspace"), previewTab=button(activity,"Preview"), agentTab=button(activity,"Agent");
        tabs.addView(workTab,new LinearLayout.LayoutParams(0,-2,1));tabs.addView(previewTab,new LinearLayout.LayoutParams(0,-2,1));tabs.addView(agentTab,new LinearLayout.LayoutParams(0,-2,1));root.addView(tabs);
        CheckBox contextToggle=new CheckBox(activity);contextToggle.setText("Workspace Context (include file list before sending)");contextToggle.setTextColor(Color.WHITE);contextToggle.setButtonTintList(android.content.res.ColorStateList.valueOf(0xff8ab4f8));contextToggle.setChecked(WorkspaceJavascriptBridge.isContextEnabled());contextToggle.setOnCheckedChangeListener((v,checked)->WorkspaceJavascriptBridge.setContextEnabled(checked));root.addView(contextToggle);
        FrameLayoutCompat content = new FrameLayoutCompat(activity);
        root.addView(content,new LinearLayout.LayoutParams(-1,0,1));
        File workspace = new File(activity.getFilesDir(),"workspace"); if(!workspace.exists())workspace.mkdirs();
        LinearLayout work = new LinearLayout(activity);work.setOrientation(LinearLayout.VERTICAL);
        ScrollView treeScroll=new ScrollView(activity);LinearLayout tree=new LinearLayout(activity);tree.setOrientation(LinearLayout.VERTICAL);treeScroll.addView(tree);
        work.addView(treeScroll,new LinearLayout.LayoutParams(-1,0,1));
        EditText path=new EditText(activity);path.setSingleLine(true);path.setTextColor(Color.WHITE);path.setHintTextColor(0xffaaaaaa);path.setHint("file path, e.g. index.html");work.addView(path);
        EditText editor=new EditText(activity);editor.setTextColor(Color.WHITE);editor.setHintTextColor(0xffaaaaaa);editor.setGravity(Gravity.TOP|Gravity.START);editor.setTypeface(Typeface.MONOSPACE);editor.setTextSize(12);editor.setMinLines(7);editor.setHint("File contents");work.addView(editor,new LinearLayout.LayoutParams(-1,0,3));
        LinearLayout actions=row(activity);
        Button create=button(activity,"Create"),save=button(activity,"Save"),rename=button(activity,"Rename"),delete=button(activity,"Delete");
        actions.addView(create,new LinearLayout.LayoutParams(0,-2,1));actions.addView(save,new LinearLayout.LayoutParams(0,-2,1));actions.addView(rename,new LinearLayout.LayoutParams(0,-2,1));actions.addView(delete,new LinearLayout.LayoutParams(0,-2,1));work.addView(actions);
        LinearLayout prev=new LinearLayout(activity);prev.setOrientation(LinearLayout.VERTICAL);
        Button reload=button(activity,"Run / Reload");prev.addView(reload);
        WebView web=new WebView(activity);web.getSettings().setJavaScriptEnabled(true);web.getSettings().setDomStorageEnabled(true);
        currentPreview = new java.lang.ref.WeakReference<>(web);
        web.setWebViewClient(new WebViewClient(){@Override public android.webkit.WebResourceResponse shouldInterceptRequest(WebView v,android.webkit.WebResourceRequest r){android.webkit.WebResourceResponse x=WorkspacePreviewHandler.intercept(activity,r.getUrl());return x!=null?x:super.shouldInterceptRequest(v,r);}});
        TextView logs=text(activity,"Console ready",11);logs.setTextColor(0xffdddddd);logs.setBackgroundColor(0xff090b0e);logs.setPadding(6,6,6,6);
        web.setWebChromeClient(new WebChromeClient(){@Override public boolean onConsoleMessage(ConsoleMessage m){logs.append("\n["+m.messageLevel()+"] "+m.message()+" @ "+m.lineNumber());return true;}});
        prev.addView(web,new LinearLayout.LayoutParams(-1,0,1));prev.addView(logs,new LinearLayout.LayoutParams(-1,100));
        Runnable refresh=()->{tree.removeAllViews();walk(activity,workspace,workspace,tree,path,editor);};
        create.setOnClickListener(v->{try{File f=resolve(workspace,path.getText().toString());File p=f.getParentFile();if(p!=null)p.mkdirs();if(!f.exists())Files.write(f.toPath(),new byte[0]);refresh.run();}catch(Exception e){path.setError(e.getMessage());}});
        save.setOnClickListener(v->{try{File f=resolve(workspace,path.getText().toString());File p=f.getParentFile();if(p!=null)p.mkdirs();Files.write(f.toPath(),editor.getText().toString().getBytes(StandardCharsets.UTF_8));refresh.run();}catch(Exception e){path.setError(e.getMessage());}});
        rename.setOnClickListener(v->{try{String old=(String)path.getTag();if(old==null||old.isEmpty())throw new IllegalArgumentException("Select a file first");File from=resolve(workspace,old),to=resolve(workspace,path.getText().toString());File p=to.getParentFile();if(p!=null)p.mkdirs();if(to.exists()||!from.renameTo(to))throw new IllegalStateException("Rename failed");path.setTag(path.getText().toString());refresh.run();}catch(Exception e){path.setError(e.getMessage());}});
        delete.setOnClickListener(v->{try{File f=resolve(workspace,path.getText().toString());if(!deleteTree(f))throw new IllegalStateException("Delete failed");path.setTag("");path.setText("");editor.setText("");refresh.run();}catch(Exception e){path.setError(e.getMessage());}});
        reload.setOnClickListener(v->{web.loadUrl("https://appassets.androidplatform.net/workspace/index.html?run="+System.currentTimeMillis());logs.setText("Preview reloaded");});
        AgentPanelView agent=new AgentPanelView(activity);
        workTab.setOnClickListener(v->show(content,work));previewTab.setOnClickListener(v->{show(content,prev);refreshCurrentPreview();});
        agentTab.setOnClickListener(v->show(content,agent));
        refresh.run();show(content,openPreview?prev:work);if(openPreview)refreshCurrentPreview();
        dialog.setContentView(root);android.view.Window w=dialog.getWindow();if(w!=null){w.setBackgroundDrawableResource(android.R.color.transparent);w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT);}dialog.show();if(dialog.getWindow()!=null)dialog.getWindow().setLayout(-1,-1);
    }
    private static void walk(MainActivity a,File root,File dir,LinearLayout list,EditText path,EditText editor){File[] files=dir.listFiles();if(files==null)return;java.util.Arrays.sort(files,(x,y)->x.getName().compareToIgnoreCase(y.getName()));for(File f:files){String rel=root.toURI().relativize(f.toURI()).getPath();Button b=button(a,(f.isDirectory()?"📁 ":"📄 ")+rel);list.addView(b);if(f.isFile())b.setOnClickListener(v->{try{path.setText(rel);path.setTag(rel);editor.setText(new String(Files.readAllBytes(f.toPath()),StandardCharsets.UTF_8));}catch(Exception ignored){}});else walk(a,root,f,list,path,editor);}}
    private static File resolve(File root,String raw)throws Exception{if(raw==null||raw.trim().isEmpty())throw new IllegalArgumentException("Path is empty");String p=raw.replace('\\','/');if(p.startsWith("/")||p.indexOf(0)>=0)throw new IllegalArgumentException("Invalid path");File f=new File(root,p).getCanonicalFile();if(!f.getPath().startsWith(root.getCanonicalPath()+File.separator))throw new SecurityException("Path escapes workspace");return f;}
    private static boolean deleteTree(File f){if(f.isDirectory()){File[] a=f.listFiles();if(a!=null)for(File x:a)if(!deleteTree(x))return false;}return f.delete();}
    private static LinearLayout row(MainActivity a){LinearLayout l=new LinearLayout(a);l.setOrientation(LinearLayout.HORIZONTAL);l.setGravity(Gravity.CENTER_VERTICAL);return l;}
    private static Button button(MainActivity a,String s){Button b=new Button(a);b.setText(s);b.setAllCaps(false);b.setTextSize(12);return b;}
    private static TextView text(MainActivity a,String s,int size){TextView t=new TextView(a);t.setText(s);t.setTextColor(Color.WHITE);t.setTextSize(size);return t;}
    private static void show(FrameLayoutCompat frame,View v){frame.removeAllViews();frame.addView(v,new ViewGroup.LayoutParams(-1,-1));}
    private static final class FrameLayoutCompat extends android.widget.FrameLayout {FrameLayoutCompat(MainActivity a){super(a);}}
}
