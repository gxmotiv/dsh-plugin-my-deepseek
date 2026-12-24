package com.wskbuild.mydeepseek.gateway;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import com.wskbuild.mydeepseek.MainActivity;

/** Native Agent panel; communicates only with the loopback gateway. */
public final class AgentPanelView extends ScrollView {
    private final Activity activity;
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final AtomicBoolean polling=new AtomicBoolean(false);
    private final EditText prompt;
    private final Spinner provider,mode;
    private final Map<String,CheckBox> skills=new LinkedHashMap<>();
    private final Button run,stop;
    private final TextView status,steps,usage,quota,output;
    private long lastQuotaAt=0;
    private boolean providerSpinnerInitialized=false;
    private String lastApproval="";
    private final Runnable poller=new Runnable(){@Override public void run(){poll();handler.postDelayed(this,1400);}};

    public AgentPanelView(Activity activity) {
        super(activity);this.activity=activity;setFillViewport(true);setBackgroundColor(Color.rgb(20,24,30));
        LinearLayout root=new LinearLayout(activity);root.setOrientation(LinearLayout.VERTICAL);root.setPadding(12,10,12,16);addView(root);
        TextView heading=label("Agent Runtime",18);heading.setTextColor(Color.WHITE);root.addView(heading);
        status=label("Gateway status: checking…",12);root.addView(status);
        LinearLayout selectors=row();provider=new Spinner(activity);mode=new Spinner(activity);
        provider.setAdapter(new ArrayAdapter<>(activity,android.R.layout.simple_spinner_dropdown_item,new String[]{"Auto · Free APIs only","OpenRouter","Groq","Cohere","ModelScope","Cloudflare Workers AI","Gemini","DeepSeek Web · manual only"}));
        provider.setSelection(0,false);
        provider.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            @Override public void onNothingSelected(AdapterView<?> parent){}
            @Override public void onItemSelected(AdapterView<?> parent,View view,int position,long id){
                if(!providerSpinnerInitialized){providerSpinnerInitialized=true;return;}
                if(position==7){provider.setSelection(0,false);showManualDeepSeekWarning();}
            }
        });
        mode.setAdapter(new ArrayAdapter<>(activity,android.R.layout.simple_spinner_dropdown_item,new String[]{"Chat","Expert · max 3 tool steps","Master · max 8 steps"}));
        selectors.addView(provider,new LinearLayout.LayoutParams(0,-2,1));selectors.addView(mode,new LinearLayout.LayoutParams(0,-2,1));root.addView(selectors);
        root.addView(label("Auto uses free official APIs only: OpenRouter → Groq → Cohere → ModelScope → Cloudflare → Gemini. DeepSeek Web is separate manual WebView chat; it is never an agent provider.",11));
        prompt=new EditText(activity);prompt.setTextColor(Color.WHITE);prompt.setHintTextColor(0xffaaaaaa);prompt.setHint("Describe the task for the agent…");prompt.setGravity(48);prompt.setMinLines(3);prompt.setMaxLines(6);root.addView(prompt,new LinearLayout.LayoutParams(-1,-2));
        TextView skillTitle=label("Skill packs",13);root.addView(skillTitle);
        LinearLayout skillGrid=new LinearLayout(activity);skillGrid.setOrientation(LinearLayout.VERTICAL);
        addSkill(skillGrid,"brainstorming","Brainstorming");
        addSkill(skillGrid,"writing-plans","Writing plans");
        addSkill(skillGrid,"systematic-debugging","Systematic debugging");
        addSkill(skillGrid,"tdd","Test-driven development");
        addSkill(skillGrid,"code-review","Code review");
        addSkill(skillGrid,"verification","Verification");
        addSkill(skillGrid,"research","Research");
        addSkill(skillGrid,"grill-me","Grill me");
        addSkill(skillGrid,"to-spec","To spec");
        addSkill(skillGrid,"website-builder","Website builder");
        addSkill(skillGrid,"android-debug","Android debug");
        addSkill(skillGrid,"web-research","Web research");
        addSkill(skillGrid,"prompt-engineer","Prompt engineer");
        addSkill(skillGrid,"sql-helper","SQL helper");
        root.addView(skillGrid);
        LinearLayout actions=row();run=button("Start");stop=button("Stop");
        actions.addView(run,new LinearLayout.LayoutParams(0,-2,1));actions.addView(stop,new LinearLayout.LayoutParams(0,-2,1));root.addView(actions);
        steps=label("Steps: 0 · Tool actions: 0",13);usage=label("Tokens: 0 / 0",13);quota=label("Free-tier usage: loading…",11);root.addView(steps);root.addView(usage);root.addView(quota);
        output=label("Agent output will appear here.",12);output.setTextColor(0xffe8edf4);output.setBackgroundColor(0xff090b0e);output.setPadding(9,9,9,9);root.addView(output);
        run.setOnClickListener(v->startAgent());stop.setOnClickListener(v->post("/v1/agent/stop",new JSONObject(),false));
        stop.setEnabled(false);
    }
    private void addSkill(LinearLayout parent,String key,String title) {
        CheckBox box=new CheckBox(activity);box.setText(title);box.setTextColor(Color.WHITE);box.setButtonTintList(android.content.res.ColorStateList.valueOf(0xff8ab4f8));parent.addView(box);skills.put(key,box);
    }
    private void showManualDeepSeekWarning(){
        new AlertDialog.Builder(activity).setTitle("DeepSeek Web — manual only")
                .setMessage("DeepSeek Web cannot be used by Agent or Auto routing. Web session automation risks DeepSeek account suspension — use a throwaway account only.\n\nNo agent, probe, or gateway request will be sent to DeepSeek Web. To chat, open the WebView and tap Send yourself. The WebView keeps its own signed-in session; errors are shown there and never trigger an automatic provider switch.")
                .setCancelable(false)
                .setPositiveButton("Open manual WebView",(d,w)->{if(activity instanceof MainActivity)((MainActivity)activity).openDeepSeekWebManually();})
                .setNegativeButton("Cancel",null).show();
    }
    private void startAgent() {
        int selected=provider.getSelectedItemPosition();if(selected==7){provider.setSelection(0,false);showManualDeepSeekWarning();return;}
        String task=prompt.getText().toString().trim();if(task.isEmpty()){prompt.setError("Enter a task");return;}
        JSONArray chosen=new JSONArray();for(Map.Entry<String,CheckBox> e:skills.entrySet())if(e.getValue().isChecked())chosen.put(e.getKey());
        int p=provider.getSelectedItemPosition();int m=mode.getSelectedItemPosition();
        JSONObject body=new JSONObject();
        String[] ids={"auto","openrouter","groq","cohere","modelscope","cloudflare","gemini"};
        try{body.put("prompt",task).put("provider",ids[Math.max(0,Math.min(ids.length-1,p))]).put("mode",m==0?"chat":(m==1?"expert":"master")).put("skills",chosen);}catch(Exception ignored){}
        run.setEnabled(false);status.setText("Starting…");post("/v1/agent/start",body,true);
    }
    private void poll() {
        if(!polling.compareAndSet(false,true))return;
        io.execute(()->{try{JSONObject s=request("GET","/v1/agent/status",null);postUi(()->render(s));if(System.currentTimeMillis()-lastQuotaAt>15000){lastQuotaAt=System.currentTimeMillis();refreshQuota();}}catch(Exception e){postUi(()->status.setText("Gateway unavailable: "+e.getMessage()));}finally{polling.set(false);}});
    }
    private void render(JSONObject s) {
        boolean running=s.optBoolean("running");
        status.setText(s.optString("message",s.optString("state","Ready")));
        steps.setText("Steps: "+s.optInt("step",0)+" / "+s.optInt("maxSteps",0)+" · Tool actions: "+s.optInt("toolSteps",0));
        usage.setText("Tokens: "+s.optInt("tokenUsage",0)+" / "+s.optInt("tokenCap",0)+" · Provider: "+s.optString("provider","auto"));
        String text=s.optString("output","");if(!text.isEmpty())output.setText(text);
        run.setEnabled(!running);stop.setEnabled(running);
        JSONObject pending=s.optJSONObject("pendingApproval");
        if(pending!=null)showApproval(pending);
    }
    private void showApproval(JSONObject pending) {
        String id=pending.optString("id","");if(id.isEmpty()||id.equals(lastApproval))return;
        lastApproval=id;
        new AlertDialog.Builder(activity).setTitle("Agent approval required")
                .setMessage(pending.optString("description",pending.optString("tool","Tool action"))+"\n\n"+pending.optJSONObject("args"))
                .setCancelable(false)
                .setPositiveButton("Allow",(d,w)->approve(id,true))
                .setNegativeButton("Reject",(d,w)->approve(id,false)).show();
    }
    private void approve(String id,boolean allow) {
        JSONObject body=new JSONObject();try{body.put("id",id).put("approved",allow);}catch(Exception ignored){}
        post("/v1/agent/approve",body,false);
    }
    private void post(String path,JSONObject body,boolean renderResponse) {
        io.execute(()->{try{JSONObject value=request("POST",path,body);if(renderResponse)postUi(()->render(value));}
            catch(Exception e){postUi(()->{status.setText("Agent request failed: "+e.getMessage());run.setEnabled(true);});}});
    }
    private JSONObject request(String method,String path,JSONObject body)throws Exception{return new JSONObject(requestText(method,path,body));}
    private JSONArray requestArray(String path)throws Exception{return new JSONArray(requestText("GET",path,null));}
    private String requestText(String method,String path,JSONObject body)throws Exception{
        HttpURLConnection c=(HttpURLConnection)new URL("http://127.0.0.1:8787"+path).openConnection();c.setRequestMethod(method);c.setConnectTimeout(4000);c.setReadTimeout(8000);
        if(body!=null){c.setDoOutput(true);c.setRequestProperty("Content-Type","application/json");byte[] b=body.toString().getBytes(StandardCharsets.UTF_8);try(OutputStream out=c.getOutputStream()){out.write(b);}}
        int code=c.getResponseCode();InputStream in=code>=400?c.getErrorStream():c.getInputStream();if(in==null)throw new IllegalStateException("HTTP "+code);
        ByteArrayOutputStream out=new ByteArrayOutputStream();byte[] buf=new byte[4096];int n;while((n=in.read(buf))>0){if(out.size()+n>512000)break;out.write(buf,0,n);}
        c.disconnect();String text=new String(out.toByteArray(),StandardCharsets.UTF_8);if(code>=400)throw new IllegalStateException(text);return text;
    }
    private void refreshQuota(){
        try{JSONArray configs=requestArray("/v1/providers");JSONObject usageData=request("GET","/v1/usage",null);JSONObject counters=usageData.optJSONObject("providers");
            StringBuilder b=new StringBuilder("Local free-tier usage (provider dashboards are authoritative):\n");String[] ids={"openrouter","groq","cohere","modelscope","cloudflare","gemini"};
            for(String id:ids)for(int i=0;i<configs.length();i++){JSONObject p=configs.optJSONObject(i);if(p==null||!id.equals(p.optString("id")))continue;
                JSONObject used=counters==null?null:counters.optJSONObject(id);int count=used==null?0:used.optInt("requests",0),cap=p.optInt("dailyRequestCap",0);
                b.append(p.optString("name",id)).append(": ").append(count).append(" used");
                if(cap>0)b.append(" · ").append(Math.max(0,cap-count)).append(" local requests remaining");else b.append(" · upstream quota varies");
                if(!p.optBoolean("hasKey",false))b.append(" · key not set");b.append('\n');
            }postUi(()->quota.setText(b.toString().trim()));
        }catch(Exception e){postUi(()->quota.setText("Free-tier usage unavailable: "+e.getMessage()));}
    }
    private void postUi(Runnable r){handler.post(r);}
    private LinearLayout row(){LinearLayout l=new LinearLayout(activity);l.setOrientation(LinearLayout.HORIZONTAL);l.setGravity(16);return l;}
    private Button button(String s){Button b=new Button(activity);b.setText(s);b.setAllCaps(false);return b;}
    private TextView label(String s,int size){TextView t=new TextView(activity);t.setText(s);t.setTextColor(Color.WHITE);t.setTextSize(size);t.setPadding(2,5,2,5);return t;}
    @Override protected void onAttachedToWindow(){super.onAttachedToWindow();handler.removeCallbacks(poller);handler.post(poller);}
    @Override protected void onDetachedFromWindow(){handler.removeCallbacks(poller);super.onDetachedFromWindow();}
}