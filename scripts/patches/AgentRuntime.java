package com.wskbuild.mydeepseek.gateway;

import android.content.Context;
import okhttp3.Call;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.json.JSONArray;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** Bounded Chat/Expert/Master runtime using only AgentTools' explicit allow-list. */
public final class AgentRuntime {
    private static final MediaType JSON=MediaType.parse("application/json; charset=utf-8");
    private final Context context;
    private final GatewayStore store;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final OkHttpClient http=new OkHttpClient.Builder().connectTimeout(20,TimeUnit.SECONDS).readTimeout(70,TimeUnit.SECONDS).build();
    private final AtomicBoolean stopped=new AtomicBoolean(false);
    private final AtomicReference<Call> currentCall=new AtomicReference<>();
    private final Object lock=new Object();
    private JSONObject state=new JSONObject();
    private CountDownLatch approvalLatch;
    private String pendingApprovalId="";
    private boolean approvalGranted;
    private Future<?> future;

    public AgentRuntime(Context context,GatewayStore store) {
        this.context=context.getApplicationContext();this.store=store;setBaseState();
    }
    private void setBaseState() {
        state=new JSONObject();
        try{state.put("running",false).put("state","idle").put("step",0).put("maxSteps",0).put("toolSteps",0).put("tokenUsage",0).put("tokenCap",0).put("output","").put("provider","").put("message","Ready");}catch(Exception ignored){}
    }
    public JSONObject start(JSONObject request) {
        synchronized(lock) {
            if(state.optBoolean("running"))return error("An agent task is already running");
            String prompt=request.optString("prompt","").trim();if(prompt.isEmpty())return error("Enter a task prompt first");
            if(prompt.length()>12000)return error("Task prompt exceeds 12,000 characters");
            String mode=request.optString("mode","chat").toLowerCase(Locale.ROOT);
            if(!mode.equals("chat")&&!mode.equals("expert")&&!mode.equals("master"))return error("Mode must be Chat, Expert, or Master");
            String provider=request.optString("provider","auto").toLowerCase(Locale.ROOT);
            if(!"auto".equals(provider)&&!isAgentProvider(provider))return error("Agent provider must be Auto or one of the six official free APIs. DeepSeek Web is manual-only.");
            stopped.set(false);pendingApprovalId="";approvalLatch=null;
            state=new JSONObject();
            try {
                int cap=mode.equals("chat")?2048:(mode.equals("expert")?4096:8192);
                int max=mode.equals("chat")?1:(mode.equals("expert")?3:8);
                state.put("running",true).put("state","starting").put("mode",mode).put("provider",provider)
                        .put("step",0).put("maxSteps",max).put("toolSteps",0).put("tokenUsage",0).put("tokenCap",cap)
                        .put("output","").put("message","Starting agent");
            }catch(Exception ignored){}
            future=worker.submit(()->run(prompt,mode,provider,request.optJSONArray("skills")));
            return snapshot();
        }
    }
    public JSONObject status() {
        synchronized(lock){return snapshot();}
    }
    public JSONObject stop() {
        stopped.set(true);Call c=currentCall.getAndSet(null);if(c!=null)c.cancel();
        synchronized(lock){if(approvalLatch!=null)approvalLatch.countDown();update("stopped","Stopped by user");return snapshot();}
    }
    public JSONObject approve(JSONObject request) {
        String id=request.optString("id","");boolean accepted=request.optBoolean("approved",false);
        synchronized(lock){if(approvalLatch==null||!id.equals(pendingApprovalId))return error("No matching approval is pending");
            approvalGranted=accepted;approvalLatch.countDown();update("running",accepted?"Approval granted":"Approval rejected");return snapshot();}
    }
    private void run(String prompt,String mode,String provider,JSONArray skills) {
        try {
            String system=systemPrompt(mode,loadSkills(skills));
            java.util.Set<String> skillTools=skillAllowedTools(skills);
            int skillCap=skillMaxSteps(skills);
            String transcript="[SYSTEM]\n"+system+"\n\n[USER]\n"+prompt;
            if("chat".equals(mode)){String answer=callModel(transcript,provider,2048);incrementStep();append("\n"+answer);finish("completed","Chat complete");return;}
            int maxTools="expert".equals(mode)?3:8, maxSteps=Math.min("expert".equals(mode)?3:8,skillCap), tools=0;
            synchronized(lock){try{state.put("maxSteps",maxSteps);}catch(Exception ignored){}}
            while(!stopped.get()&&tools<maxTools&&stepCount()<maxSteps) {
                if("master".equals(mode)&&stepCount()>=maxSteps-1)break;
                update("thinking","Model is planning the next action");
                String answer=callModel(transcript,provider,Math.max(256,tokenCap()-tokenUsage()));
                incrementStep();
                String visible=stripTool(answer);if(!visible.trim().isEmpty())append("\n"+visible);
                JSONObject call=parseTool(answer);if(call==null)break;
                String tool=call.optString("tool","");
                if(!AgentTools.allowed(tool)||!skillTools.contains(tool)){append("\nBlocked tool by the active allow-list or skill policy: "+tool);break;}
                JSONObject args=call.optJSONObject("args");if(args==null)args=new JSONObject();
                if(AgentTools.needsApproval(mode,tool)&&!requestApproval(tool,args)){append("\nApproval rejected or timed out; stopped before "+tool+".");break;}
                if(stopped.get())break;
                update("executing","Executing "+tool);
                String result=AgentTools.execute(context,tool,args);
                tools++;incrementToolStep();
                transcript+="\n\n[ASSISTANT TOOL CALL]\n"+call+"\n[TOOL OUTPUT]\n"+clip(result,9000);
                append("\n["+tool+"] "+clip(result,1200));
            }
            if("master".equals(mode)&&!stopped.get()&&stepCount()<maxSteps) {
                update("verifying","Verifier is checking the result");
                String finalText=callModel(transcript+"\n\n[VERIFIER]\nReview the plan, tool outputs and result. Identify errors or missing requirements. Give the final answer; do not request more tools.",provider,Math.max(256,tokenCap()-tokenUsage()));
                incrementStep();append("\n\n"+finalText);
            }
            finish(stopped.get()?"stopped":"completed",stopped.get()?"Stopped by user":"Agent task complete");
        } catch(Exception e){finish(stopped.get()?"stopped":"failed",clip(e.getMessage(),350));}
        finally{synchronized(lock){approvalLatch=null;pendingApprovalId="";}}
    }
    private String systemPrompt(String mode,String skills) {
        StringBuilder b=new StringBuilder();
        b.append("You are a phone-first Android/web agent. Be accurate and concise. Use only the explicitly listed tools. Never invent results. Never request or emit shell, terminal, exec, process, package install, arbitrary code execution, or unrestricted file access. When a tool is needed, return exactly one JSON object: {\"tool\":\"name\",\"args\":{...}}. Otherwise answer normally. One tool call per turn; wait for its result.\n")
         .append("Tools: workspace_read {path}; workspace_write {path,content}; workspace_list {path?}; web_fetch {url}; open_url {url}; clipboard_read {}; clipboard_write {text}; preview_refresh {}.\n")
         .append("Use relative workspace paths only. Mode: ").append(mode).append(". ");
        if("chat".equals(mode))b.append("Chat mode: do not call tools; answer directly.");
        if("expert".equals(mode))b.append("Complete the task using at most 3 tool actions.");
        if("master".equals(mode))b.append("Use planner, executor and verifier phases. At most 8 tool actions and 8 total steps. Request approval for every tool action.");
        if(!skills.isEmpty())b.append("\nEnabled skill packs:\n").append(skills);
        return b.toString();
    }
    private String loadSkills(JSONArray selected) {
        if(selected==null)return "";StringBuilder b=new StringBuilder();
        for(int i=0;i<selected.length();i++) {
            String name=selected.optString(i,"");if(!name.matches("[a-z0-9-]{2,40}"))continue;
            try(java.io.InputStream in=context.getAssets().open("skills/"+name+".md");java.io.ByteArrayOutputStream out=new java.io.ByteArrayOutputStream()) {
                byte[] buf=new byte[4096];int n;while((n=in.read(buf))>0)out.write(buf,0,n);
                b.append("\n--- ").append(name).append(" ---\n").append(new String(out.toByteArray(),StandardCharsets.UTF_8)).append('\n');
            }catch(Exception ignored){}
        }return b.toString();
    }
    private java.util.Set<String> skillAllowedTools(JSONArray selected) {
        java.util.Set<String> result=new java.util.HashSet<>();
        String[] all={"workspace_read","workspace_write","workspace_list","web_fetch","open_url","clipboard_read","clipboard_write","preview_refresh"};
        if(selected==null||selected.length()==0){java.util.Collections.addAll(result,all);return result;}
        for(int i=0;i<selected.length();i++){
            String id=selected.optString(i,"");if(!id.matches("[a-z0-9-]{2,40}"))continue;
            try(java.io.InputStream in=context.getAssets().open("skills/"+id+".md");java.io.ByteArrayOutputStream out=new java.io.ByteArrayOutputStream()){
                byte[] buf=new byte[2048];int n;while((n=in.read(buf))>0)out.write(buf,0,n);
                String front=new String(out.toByteArray(),StandardCharsets.UTF_8);
                java.util.regex.Matcher m=java.util.regex.Pattern.compile("(?m)^allowedTools:\\s*\\[([^]]*)\\]").matcher(front);
                if(m.find())for(String tool:m.group(1).split(",")){String t=tool.trim();if(AgentTools.allowed(t))result.add(t);}
            }catch(Exception ignored){}
        }return result;
    }
    private int skillMaxSteps(JSONArray selected) {
        int cap=8;if(selected==null)return cap;
        for(int i=0;i<selected.length();i++){
            String id=selected.optString(i,"");if(!id.matches("[a-z0-9-]{2,40}"))continue;
            try(java.io.InputStream in=context.getAssets().open("skills/"+id+".md");java.io.ByteArrayOutputStream out=new java.io.ByteArrayOutputStream()){
                byte[] buf=new byte[1024];int n;while((n=in.read(buf))>0)out.write(buf,0,n);
                String front=new String(out.toByteArray(),StandardCharsets.UTF_8);
                java.util.regex.Matcher m=java.util.regex.Pattern.compile("(?m)^maxSteps:\\s*(\\d+)").matcher(front);
                if(m.find())cap=Math.min(cap,Math.max(1,Math.min(8,Integer.parseInt(m.group(1)))));
            }catch(Exception ignored){}
        }return cap;
    }
    private static final String[] AGENT_PROVIDERS={"openrouter","groq","cohere","modelscope","cloudflare","gemini"};
    private boolean isAgentProvider(String id){for(String p:AGENT_PROVIDERS)if(p.equals(id))return true;return false;}
    private boolean officialEndpoint(JSONObject p)throws Exception{
        java.net.URL u=new java.net.URL(p.optString("baseUrl",""));String host=u.getHost().toLowerCase(Locale.ROOT),id=p.optString("id","");
        String expected="openrouter".equals(id)?"openrouter.ai":"groq".equals(id)?"api.groq.com":"cohere".equals(id)?"api.cohere.com":"modelscope".equals(id)?"api-inference.modelscope.ai":"cloudflare".equals(id)?"api.cloudflare.com":"gemini".equals(id)?"generativelanguage.googleapis.com":"";
        return "https".equalsIgnoreCase(u.getProtocol())&&!expected.isEmpty()&&expected.equals(host);
    }
    private String callModel(String prompt,String provider,int ignoredRemaining)throws Exception {
        if(stopped.get())throw new InterruptedException("Stopped");
        int remaining=tokenCap()-tokenUsage(),promptTokens=Math.max(1,(prompt.length()+3)/4);
        if(remaining-promptTokens<32)throw new IllegalStateException("Agent token cap reached. Start a new run or reduce the prompt.");
        JSONArray candidates=new JSONArray();
        if("auto".equals(provider)){JSONArray all=store.candidates("auto");for(int i=0;i<all.length();i++){JSONObject p=all.optJSONObject(i);if(p!=null&&isAgentProvider(p.optString("id"))&&p.optBoolean("freeTierEligible",false)&&officialEndpoint(p))candidates.put(p);}}
        else{if(!isAgentProvider(provider))throw new IllegalArgumentException("DeepSeek Web is manual-only and cannot be used by agents.");JSONObject p=store.getProvider(provider);if(p==null||p.length()==0||!p.optBoolean("enabled",false)||!p.optBoolean("freeTierEligible",false)||!officialEndpoint(p))throw new IllegalStateException("Selected provider is not enabled at its official free API endpoint: "+provider);candidates.put(p);}
        if(candidates.length()==0)throw new IllegalStateException("No enabled official free API provider has a saved key. Configure OpenRouter, Groq, Cohere, ModelScope, Cloudflare Workers AI or Gemini in Models.");
        String last="No eligible provider succeeded.";
        for(int i=0;i<candidates.length();i++){
            JSONObject p=candidates.optJSONObject(i);if(p==null)continue;String id=p.optString("id","");
            if(!isAgentProvider(id)||!officialEndpoint(p))continue;
            String key=store.keyFor(p);if(key.isEmpty()){last=id+" has no saved API key.";if(!"auto".equals(provider))throw new IllegalStateException(last);continue;}
            int localWait=store.reserveRequest(p);if(localWait>0){store.recordLocalRetry(id,localWait);last=id+" local quota reset in "+localWait+" seconds.";if(!"auto".equals(provider))throw new IllegalStateException(last);continue;}
            String model=p.optString("model","");int outputCap=Math.max(32,Math.min(4096,Math.min(remaining-promptTokens,p.optInt("maxTokens",4096))));
            JSONObject payload=new JSONObject().put("model",model).put("stream",false).put("max_tokens",outputCap).put("messages",new JSONArray().put(new JSONObject().put("role","user").put("content",prompt)));
            for(int retry=0;retry<3;retry++){
                if(stopped.get())throw new InterruptedException("Stopped");
                Request req=new Request.Builder().url(trimSlash(p.getString("baseUrl"))+"/chat/completions").header("Authorization","Bearer "+key).header("Content-Type","application/json").post(RequestBody.create(payload.toString(),JSON)).build();
                try{Call call=http.newCall(req);currentCall.set(call);try(Response response=call.execute()){
                    store.recordRateHeaders(id,model,response);String raw=response.body()==null?"":response.body().string();
                    if(response.code()==429){int delay=Math.max(retryAfterSeconds(response.header("retry-after")),1<<retry);store.recordLocalRetry(id,delay);last=id+" HTTP 429; retrying after "+delay+" seconds.";if(retry<2){waitBackoff(delay);continue;}break;}
                    if(!response.isSuccessful()){last=id+" HTTP "+response.code()+": "+clip(raw,350);break;}
                    JSONObject data=new JSONObject(raw);JSONArray choices=data.optJSONArray("choices");JSONObject choice=choices==null?null:choices.optJSONObject(0),message=choice==null?null:choice.optJSONObject("message");String answer=message==null?"":message.optString("content","");
                    if(answer.isEmpty()){last=id+" returned an empty completion.";break;}
                    JSONObject usage=data.optJSONObject("usage");int usedPrompt=usage==null?promptTokens:usage.optInt("prompt_tokens",promptTokens);int usedCompletion=usage==null?Math.max(1,(answer.length()+3)/4):usage.optInt("completion_tokens",Math.max(1,(answer.length()+3)/4));int used=Math.max(1,usedPrompt+usedCompletion);
                    if(used>remaining){int chars=Math.max(0,remaining-usedPrompt)*4;answer=answer.substring(0,Math.min(answer.length(),chars))+"\n[Stopped at token budget]";used=remaining;}
                    synchronized(lock){state.put("tokenUsage",Math.min(tokenCap(),tokenUsage()+used));}
                    store.recordTokens(id,model,usedPrompt,usedCompletion,usedPrompt+usedCompletion);store.recordLastProvider(id,p.optString("name",id));updateProvider(id);append("\n\n["+p.optString("name",id)+" · "+id+"]");return answer;
                }}catch(Exception e){if(stopped.get())throw new InterruptedException("Stopped");last=id+" failed: "+clip(e.getMessage(),250);break;}finally{currentCall.set(null);}
            }
            if(!"auto".equals(provider))throw new IllegalStateException(last);
        }
        throw new IllegalStateException(last);
    }
    private int retryAfterSeconds(String value){if(value==null||value.trim().isEmpty())return 0;try{return Math.max(0,Integer.parseInt(value.trim()));}catch(Exception ignored){try{return (int)Math.max(0,java.time.ZonedDateTime.parse(value.trim(),java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toEpochSecond()-System.currentTimeMillis()/1000L);}catch(Exception e){return 0;}}}
    private void waitBackoff(int seconds)throws InterruptedException{long until=System.currentTimeMillis()+Math.max(1,seconds)*1000L;while(!stopped.get()&&System.currentTimeMillis()<until)Thread.sleep(Math.min(250,Math.max(1,until-System.currentTimeMillis())));if(stopped.get())throw new InterruptedException("Stopped");}
    private boolean requestApproval(String tool,JSONObject args)throws Exception {
        String id=UUID.randomUUID().toString();CountDownLatch latch=new CountDownLatch(1);
        synchronized(lock){pendingApprovalId=id;approvalLatch=latch;approvalGranted=false;
            state.put("pendingApproval",new JSONObject().put("id",id).put("tool",tool).put("args",args).put("description",describe(tool,args)));
            update("approval","Waiting for approval: "+tool);}
        boolean answered=latch.await(120,TimeUnit.SECONDS);
        synchronized(lock){state.remove("pendingApproval");approvalLatch=null;pendingApprovalId="";}
        return answered&&approvalGranted&&!stopped.get();
    }
    private String describe(String tool,JSONObject args) {
        switch(tool) {
            case "workspace_write":return "Write workspace file "+args.optString("path","");
            case "open_url":return "Open external URL "+args.optString("url","");
            case "clipboard_read":return "Read current clipboard text";
            case "clipboard_write":return "Replace clipboard text";
            default:return "Allow "+tool;
        }
    }
    private JSONObject parseTool(String text) {
        if(text==null)return null;int start=text.indexOf("{");
        while(start>=0){int depth=0;boolean inString=false,escape=false;
            for(int i=start;i<text.length();i++){char c=text.charAt(i);
                if(inString){if(escape)escape=false;else if(c=='\\')escape=true;else if(c=='"')inString=false;continue;}
                if(c=='"'){inString=true;continue;}if(c=='{')depth++;if(c=='}')depth--;
                if(depth==0){try{JSONObject o=new JSONObject(text.substring(start,i+1));if(o.has("tool")&&o.opt("args") instanceof JSONObject)return o;}catch(Exception ignored){}break;}
            }start=text.indexOf("{",start+1);
        }return null;
    }
    private String stripTool(String text) {
        if(text==null)return "";JSONObject tool=parseTool(text);if(tool==null)return text;
        String fence=""+(char)96+(char)96+(char)96;
        return text.replace(tool.toString(),"").replace(fence+"json","").replace(fence,"").trim();
    }
    private int tokenUsage(){return state.optInt("tokenUsage",0);}
    private int tokenCap(){return state.optInt("tokenCap",2048);}
    private int stepCount(){return state.optInt("step",0);}
    private void incrementStep(){synchronized(lock){try{state.put("step",state.optInt("step",0)+1);}catch(Exception ignored){}}}
    private void incrementToolStep(){synchronized(lock){try{state.put("toolSteps",state.optInt("toolSteps",0)+1);}catch(Exception ignored){}}}
    private void append(String text){synchronized(lock){try{state.put("output",clip(state.optString("output","")+text,24000));}catch(Exception ignored){}}}
    private void updateProvider(String id){synchronized(lock){try{state.put("provider",id);}catch(Exception ignored){}}}
    private void update(String phase,String message){synchronized(lock){try{state.put("state",phase).put("message",message);}catch(Exception ignored){}}}
    private void finish(String phase,String message){synchronized(lock){try{state.put("running",false).put("state",phase).put("message",message);}catch(Exception ignored){}}}
    private JSONObject snapshot(){try{return new JSONObject(state.toString());}catch(Exception e){return new JSONObject();}}
    private JSONObject error(String message){try{return new JSONObject().put("ok",false).put("error",message);}catch(Exception e){return new JSONObject();}}
    private static String trimSlash(String value){if(value==null)return "";String s=value.trim();while(s.endsWith("/"))s=s.substring(0,s.length()-1);return s;}
    private String clip(String s,int max){if(s==null)return "";return s.length()>max?s.substring(0,max):s;}
    public void shutdown(){stop();worker.shutdownNow();}
}