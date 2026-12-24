package com.wskbuild.mydeepseek.gateway;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Persistent provider configuration, encrypted keys, per-model usage and rate metadata. */
public final class GatewayStore {
    private static final String PREFS = "local_gateway_store";
    private static final String PROVIDERS = "providers";
    private static final String USAGE = "usage";
    private static final String RUNTIME = "runtime";
    private static final String ALIAS = "deepseek_gateway_provider_keys_v1";
    private final SharedPreferences prefs;

    public GatewayStore(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        synchronized (this) {
            if (!prefs.contains(PROVIDERS)) seed();
            enforceAgentProviderPolicy();
            ensureUsage();
        }
    }

    private void seed() {
        JSONArray a = new JSONArray();
        preset(a,"groq","Groq","https://api.groq.com/openai/v1","openai/gpt-oss-120b",100,10,10,true,"Free-plan base cap; provider headers are authoritative.");
        preset(a,"mistral","Mistral","https://api.mistral.ai/v1","mistral-large-latest",0,0,20,false,"Disabled: Mistral Free mode excludes API usage.");
        preset(a,"cerebras","Cerebras","https://api.cerebras.ai/v1","gpt-oss-120b",0,0,30,false,"Disabled: trial eligibility requires account verification.");
        preset(a,"gemini","Google Gemini","https://generativelanguage.googleapis.com/v1beta/openai","gemini-2.5-flash",20,5,40,true,"Project-specific free quota; verify model availability with GET /models.");
        preset(a,"nvidia-nim","NVIDIA NIM","https://integrate.api.nvidia.com/v1","meta/llama-3.3-70b-instruct",0,0,50,false,"Disabled legacy model preset; verify current endpoint access.");
        preset(a,"cloudflare","Cloudflare Workers AI","https://api.cloudflare.com/client/v4/accounts/ACCOUNT_ID/ai/v1","@cf/meta/llama-3.3-70b-instruct-fp8-fast",0,0,60,true,"Replace ACCOUNT_ID; 10,000 Neurons/day is compute, not request count.");
        preset(a,"openrouter","OpenRouter","https://openrouter.ai/api/v1","deepseek/deepseek-r1:free",50,20,70,true,"Free variants: limits depend on account credit history and model.");
        preset(a,"github-models","GitHub Models","https://models.github.ai/inference","openai/gpt-4o-mini",0,0,80,false,"Disabled legacy preset; retired July 30, 2026.");
        preset(a,"cohere","Cohere","https://api.cohere.com/compatibility/v1","command-r-plus",0,20,90,true,"Trial access and monthly request caps vary.");
        preset(a,"siliconflow","SiliconFlow","https://api.siliconflow.cn/v1","Qwen/Qwen3-8B",0,0,100,false,"Disabled until a current free model is selected.");
        preset(a,"zai","Z.AI","https://api.z.ai/api/paas/v4","glm-4.7-flash",0,0,110,true,"Free eligibility depends on account and region.");
        preset(a,"modelscope","ModelScope","https://api-inference.modelscope.ai/v1","Qwen/Qwen3-8B",200,0,120,true,"200/day conservative local cap; upstream quota varies.");
        preset(a,"custom","Custom provider","","",0,0,999,false,"Add an OpenAI-compatible endpoint.");
        prefs.edit().putString(PROVIDERS,a.toString()).apply();
    }

    private static void preset(JSONArray a,String id,String name,String url,String model,int daily,int rpm,int priority,boolean enabled,String note) {
        try { a.put(new JSONObject().put("id",id).put("name",name).put("baseUrl",url).put("apiKeyRef",id)
            .put("model",model).put("dailyRequestCap",daily).put("rpmCap",rpm).put("priority",priority)
            .put("enabled",enabled).put("maxTokens",4096).put("freeTierEligible",enabled).put("freeNote",note)); }
        catch (JSONException ignored) { }
    }

    public static boolean isDeepSeekWebHost(String value) {
        try {
            String host=new java.net.URL(value).getHost().toLowerCase(Locale.ROOT);
            return host.equals("deepseek.com")||host.endsWith(".deepseek.com");
        } catch(Exception e) { return true; }
    }

    private static boolean agentProviderAllowed(String id){return "openrouter".equals(id)||"groq".equals(id)||"cohere".equals(id)||"modelscope".equals(id)||"cloudflare".equals(id)||"gemini".equals(id);}
    private void enforceAgentProviderPolicy(){JSONArray old=providers(),out=new JSONArray();for(int i=0;i<old.length();i++){JSONObject p=old.optJSONObject(i);if(p==null)continue;try{JSONObject c=new JSONObject(p.toString());String id=c.optString("id","");c.put("agentAllowed",agentProviderAllowed(id));if(agentProviderAllowed(id)){c.put("freeTierEligible",true);int priority="openrouter".equals(id)?10:"groq".equals(id)?20:"cohere".equals(id)?30:"modelscope".equals(id)?40:"cloudflare".equals(id)?50:60;c.put("priority",priority);}else c.put("freeTierEligible",false);out.put(c);}catch(Exception ignored){}}prefs.edit().putString(PROVIDERS,out.toString()).apply();}

    private JSONArray providers() {
        try { return new JSONArray(prefs.getString(PROVIDERS,"[]")); }
        catch (Exception e) { return new JSONArray(); }
    }

    private JSONObject usage() {
        try { return new JSONObject(prefs.getString(USAGE,"{}")); }
        catch (Exception e) { return new JSONObject(); }
    }

    private JSONObject ensureUsage() {
        JSONObject u=usage();
        String day=LocalDate.now(ZoneOffset.UTC).toString();
        if (!day.equals(u.optString("day"))) {
            u=new JSONObject();
            try { u.put("day",day).put("providers",new JSONObject()).put("rateHeaders",new JSONObject()); }
            catch (JSONException ignored) { }
            prefs.edit().putString(USAGE,u.toString()).apply();
        }
        if (u.optJSONObject("providers")==null) try { u.put("providers",new JSONObject()); } catch (JSONException ignored) { }
        if (u.optJSONObject("rateHeaders")==null) try { u.put("rateHeaders",new JSONObject()); } catch (JSONException ignored) { }
        return u;
    }

    public synchronized JSONArray providersJson() {
        JSONArray src=providers(), out=new JSONArray();
        for(int i=0;i<src.length();i++) {
            JSONObject p=src.optJSONObject(i);
            if(p==null) continue;
            try { JSONObject copy=new JSONObject(p.toString()); copy.put("hasKey",!keyFor(p).isEmpty()); copy.put("agentAllowed",agentProviderAllowed(p.optString("id",""))); out.put(copy); }
            catch(Exception ignored) { }
        }
        return out;
    }

    public synchronized JSONObject saveProvider(JSONObject input) throws Exception {
        String id=input.optString("id","").trim().toLowerCase(Locale.ROOT);
        String name=input.optString("name",id).trim(), url=input.optString("baseUrl","").trim(), model=input.optString("model","").trim();
        if(!id.matches("[a-z0-9][a-z0-9-]{0,47}")) throw new IllegalArgumentException("Invalid provider id");
        if(name.isEmpty()||model.isEmpty()) throw new IllegalArgumentException("Provider name and model are required");
        if(!(url.startsWith("https://")||url.startsWith("http://127.0.0.1"))) throw new IllegalArgumentException("Provider base URL must use HTTPS");
        while(url.endsWith("/")) url=url.substring(0,url.length()-1);
        if(isDeepSeekWebHost(url)) throw new SecurityException("DeepSeek Web is manual-only; it cannot be configured as a gateway API provider.");
        JSONObject next=new JSONObject().put("id",id).put("name",name).put("baseUrl",url).put("apiKeyRef",id).put("model",model)
            .put("dailyRequestCap",Math.max(0,input.optInt("dailyRequestCap",0)))
            .put("rpmCap",Math.max(0,input.optInt("rpmCap",0))).put("priority",Math.max(1,input.optInt("priority",50)))
            .put("enabled",input.optBoolean("enabled",true)).put("maxTokens",Math.max(256,Math.min(32768,input.optInt("maxTokens",4096))))
            .put("freeTierEligible",input.optBoolean("freeTierEligible",true)).put("freeNote",input.optString("freeNote","Custom OpenAI-compatible provider."));
        JSONArray old=providers(), out=new JSONArray(); boolean replaced=false;
        for(int i=0;i<old.length();i++){JSONObject p=old.optJSONObject(i);if(p==null)continue;if(id.equals(p.optString("id"))){out.put(next);replaced=true;}else out.put(p);}
        if(!replaced)out.put(next);
        prefs.edit().putString(PROVIDERS,out.toString()).apply();
        next.put("hasKey",!keyFor(next).isEmpty()); return next;
    }

    public synchronized JSONObject getProvider(String id) {
        JSONArray a=providers();
        for(int i=0;i<a.length();i++){JSONObject p=a.optJSONObject(i);if(p!=null&&id.equals(p.optString("id")))return p;}
        return new JSONObject();
    }

    public synchronized void removeProvider(String id) {
        JSONArray a=providers(), out=new JSONArray();
        for(int i=0;i<a.length();i++){JSONObject p=a.optJSONObject(i);if(p!=null&&!id.equals(p.optString("id")))out.put(p);}
        prefs.edit().putString(PROVIDERS,out.toString()).apply();
    }

    public synchronized JSONArray candidates(String askedModel) {
        List<JSONObject> list=new ArrayList<>(); JSONArray a=providers();
        for(int i=0;i<a.length();i++){
            JSONObject p=a.optJSONObject(i); if(p==null||!p.optBoolean("enabled",false)||keyFor(p).isEmpty()||isDeepSeekWebHost(p.optString("baseUrl","")))continue;
            String id=p.optString("id"), model=p.optString("model");
            if(askedModel!=null&&!askedModel.isEmpty()&&!"auto".equalsIgnoreCase(askedModel)
                &&!askedModel.equals(model)&&!askedModel.equals(id+"/"+model)&&!askedModel.startsWith(id+"/"))continue;
            list.add(p);
        }
        Collections.sort(list,Comparator.comparingInt(p->p.optInt("priority",99)));
        JSONArray out=new JSONArray(); for(JSONObject p:list)out.put(p); return out;
    }

    public synchronized JSONObject modelsJson() {
        JSONArray data=new JSONArray(), a=candidates("");
        for(int i=0;i<a.length();i++){JSONObject p=a.optJSONObject(i);if(p==null)continue;
            try{data.put(new JSONObject().put("id",p.optString("id")+"/"+p.optString("model")).put("object","model").put("provider",p.optString("name")));}catch(JSONException ignored){}}
        try{return new JSONObject().put("object","list").put("data",data);}catch(JSONException e){return new JSONObject();}
    }

    public synchronized String keyFor(JSONObject p) {
        if(p==null)return "";
        String ref=p.optString("apiKeyRef",p.optString("id")), blob=prefs.getString("key_"+ref,"");
        if(blob.isEmpty())return "";
        try{
            String[] pair=blob.split("\\.",2);
            byte[] iv=Base64.decode(pair[0],Base64.NO_WRAP), encrypted=Base64.decode(pair[1],Base64.NO_WRAP);
            Cipher c=Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.DECRYPT_MODE,secretKey(),new GCMParameterSpec(128,iv));
            return new String(c.doFinal(encrypted),java.nio.charset.StandardCharsets.UTF_8);
        }catch(Exception e){return "";}
    }

    public synchronized void saveKey(String id,String secret) throws Exception {
        if(id==null||!id.matches("[a-z0-9][a-z0-9-]{0,47}"))throw new IllegalArgumentException("Invalid provider id");
        if(secret==null||secret.trim().isEmpty())throw new IllegalArgumentException("API key is empty");
        byte[] iv=new byte[12];new SecureRandom().nextBytes(iv);
        Cipher c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.ENCRYPT_MODE,secretKey(),new GCMParameterSpec(128,iv));
        byte[] encrypted=c.doFinal(secret.trim().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        prefs.edit().putString("key_"+id,Base64.encodeToString(iv,Base64.NO_WRAP)+"."+Base64.encodeToString(encrypted,Base64.NO_WRAP)).apply();
    }

    public synchronized void deleteKey(String id) {
        if(id!=null&&id.matches("[a-z0-9][a-z0-9-]{0,47}"))prefs.edit().remove("key_"+id).apply();
    }

    private SecretKey secretKey() throws Exception {
        KeyStore ks=KeyStore.getInstance("AndroidKeyStore");ks.load(null);
        java.security.Key existing=ks.getKey(ALIAS,null);if(existing instanceof SecretKey)return (SecretKey)existing;
        KeyGenerator g=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).setRandomizedEncryptionRequired(true).build());
        return g.generateKey();
    }

    private JSONArray stamps(String id){try{return new JSONArray(prefs.getString("rpm_"+id,"[]"));}catch(Exception e){return new JSONArray();}}

    public synchronized int reserveRequest(JSONObject p) {
        String id=p.optString("id"), model=p.optString("model");
        JSONObject u=ensureUsage(), all=u.optJSONObject("providers"), item=all.optJSONObject(id);
        if(item==null)item=new JSONObject();
        int daily=p.optInt("dailyRequestCap",0);
        if(daily>0&&item.optInt("requests",0)>=daily)return secondsToUtcReset();
        JSONArray old=stamps(id), recent=new JSONArray();long now=System.currentTimeMillis();
        for(int i=0;i<old.length();i++){long v=old.optLong(i);if(now-v<60000L)recent.put(v);}
        int rpm=p.optInt("rpmCap",0);
        if(rpm>0&&recent.length()>=rpm)return Math.max(1,(int)Math.ceil((60000L-(now-recent.optLong(0,now)))/1000.0));
        recent.put(now);prefs.edit().putString("rpm_"+id,recent.toString()).apply();
        try{
            item.put("requests",item.optInt("requests",0)+1);
            JSONObject models=item.optJSONObject("models");if(models==null)models=new JSONObject();
            JSONObject m=models.optJSONObject(model);if(m==null)m=new JSONObject();
            m.put("requests",m.optInt("requests",0)+1);models.put(model,m);item.put("models",models);
            all.put(id,item);u.put("providers",all);prefs.edit().putString(USAGE,u.toString()).apply();
        }catch(JSONException ignored){}
        return 0;
    }

    public synchronized void recordTokens(String id,String model,int prompt,int completion,int total) {
        JSONObject u=ensureUsage(), all=u.optJSONObject("providers"), item=all.optJSONObject(id);if(item==null)item=new JSONObject();
        try{
            item.put("prompt_tokens",item.optInt("prompt_tokens",0)+Math.max(0,prompt));
            item.put("completion_tokens",item.optInt("completion_tokens",0)+Math.max(0,completion));
            item.put("total_tokens",item.optInt("total_tokens",0)+Math.max(0,total));
            JSONObject models=item.optJSONObject("models");if(models==null)models=new JSONObject();
            JSONObject m=models.optJSONObject(model);if(m==null)m=new JSONObject();
            m.put("prompt_tokens",m.optInt("prompt_tokens",0)+Math.max(0,prompt));
            m.put("completion_tokens",m.optInt("completion_tokens",0)+Math.max(0,completion));
            m.put("total_tokens",m.optInt("total_tokens",0)+Math.max(0,total));
            models.put(model,m);item.put("models",models);all.put(id,item);u.put("providers",all);
            prefs.edit().putString(USAGE,u.toString()).apply();
        }catch(JSONException ignored){}
    }

    public synchronized void recordRateHeaders(String id,String model,okhttp3.Response response) {
        if(response==null)return;
        JSONObject u=ensureUsage(), all=u.optJSONObject("rateHeaders"), h=all.optJSONObject(id);if(h==null)h=new JSONObject();
        for(String name:response.headers().names()){
            String lower=name.toLowerCase(Locale.ROOT);
            if(lower.startsWith("x-ratelimit-")||lower.equals("retry-after"))try{h.put(lower,response.header(name));}catch(JSONException ignored){}
        }
        String retry=response.header("retry-after");
        if(retry!=null)try{long seconds=Long.parseLong(retry.trim());h.put("retry_at_epoch",System.currentTimeMillis()/1000L+Math.max(0,seconds));}catch(Exception ignored){}
        try{all.put(id,h);u.put("rateHeaders",all);prefs.edit().putString(USAGE,u.toString()).apply();}catch(JSONException ignored){}
    }

    public synchronized void recordLocalRetry(String id,int seconds) {
        JSONObject u=ensureUsage(), all=u.optJSONObject("rateHeaders"), h=all.optJSONObject(id);if(h==null)h=new JSONObject();
        try{h.put("local_retry_seconds",seconds).put("retry_at_epoch",System.currentTimeMillis()/1000L+Math.max(1,seconds));all.put(id,h);u.put("rateHeaders",all);prefs.edit().putString(USAGE,u.toString()).apply();}catch(JSONException ignored){}
    }

    public synchronized void recordLastProvider(String id,String name) {
        JSONObject u=ensureUsage();try{u.put("lastProvider",new JSONObject().put("id",id).put("name",name));prefs.edit().putString(USAGE,u.toString()).apply();}catch(JSONException ignored){}
    }

    public synchronized JSONObject usageJson() {
        JSONObject u=ensureUsage();
        try{u.put("resetAt",LocalDate.now(ZoneOffset.UTC).plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC).toString());return new JSONObject(u.toString());}
        catch(Exception e){return new JSONObject();}
    }

    public synchronized JSONObject saveRuntime(JSONObject input) {
        JSONObject out=new JSONObject();
        try{out.put("mode","high".equals(input.optString("mode"))?"high":"low").put("maxTokens",Math.max(4096,Math.min(8192,input.optInt("maxTokens",4096))));prefs.edit().putString(RUNTIME,out.toString()).apply();}
        catch(JSONException ignored){}
        return out;
    }

    public synchronized JSONObject runtimeJson() {
        try{return new JSONObject(prefs.getString(RUNTIME,"{\"mode\":\"low\",\"maxTokens\":4096}"));}
        catch(Exception e){return new JSONObject();}
    }

    private static int secondsToUtcReset() {
        long next=LocalDate.now(ZoneOffset.UTC).plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli();
        return Math.max(1,(int)((next-System.currentTimeMillis()+999)/1000));
    }
}