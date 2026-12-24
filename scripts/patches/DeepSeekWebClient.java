package com.wskbuild.mydeepseek.gateway;

import android.content.Context;
import android.content.SharedPreferences;
import android.webkit.CookieManager;
import com.wskbuild.mydeepseek.auth.DeepSeekUserTokenVault;
import okhttp3.Call;
import okhttp3.Headers;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Native authenticated DeepSeek web API client. Secrets remain in the encrypted token vault. */
public final class DeepSeekWebClient {
    private static final String BASE="https://chat.deepseek.com/api/v0";
    private static final MediaType JSON=MediaType.parse("application/json; charset=utf-8");
    private static final long HEADER_MAX_AGE=55L*60L*1000L;
    private final DeepSeekUserTokenVault vault;
    private final SharedPreferences state;
    private final OkHttpClient http=new OkHttpClient.Builder().connectTimeout(25,TimeUnit.SECONDS)
            .readTimeout(0,TimeUnit.MILLISECONDS).writeTimeout(40,TimeUnit.SECONDS).retryOnConnectionFailure(false).build();
    private final AtomicReference<Call> currentCall=new AtomicReference<>();
    private volatile String lastResponseMessageId;

    public DeepSeekWebClient(Context context) {
        Context app=context.getApplicationContext();vault=new DeepSeekUserTokenVault(app);
        state=app.getSharedPreferences("deepseek_web_self_test",Context.MODE_PRIVATE);
    }
    public void cancelCurrent(){Call c=currentCall.getAndSet(null);if(c!=null)c.cancel();}
    public String getLastResponseMessageId(){return lastResponseMessageId;}
    public synchronized JSONObject status() {
        String current=vault.getSessionHeadersUpdatedAt(),tested=state.getString("tested_headers_at","");
        String tokenUpdated=vault.getUpdatedAt(),testedToken=state.getString("tested_token_at","");
        String saved=state.getString("state","untested");
        if((current!=null&&!current.equals(tested))||!same(tokenUpdated,testedToken)
                ||("passed".equals(saved)&&!vault.hasFreshSessionHeaders(HEADER_MAX_AGE)))saved="untested";
        JSONObject out=new JSONObject();
        try{out.put("state",saved).put("enabled","passed".equals(saved))
                .put("message",state.getString("message","Re-open DeepSeek Web to refresh headers"))
                .put("headersUpdatedAt",current==null?"":current).put("testedAt",state.getString("tested_at",""));}catch(Exception ignored){}
        return out;
    }
    public synchronized boolean ensureSelfTest() {
        String saved=status().optString("state");
        if("passed".equals(saved))return true;
        if("failed".equals(saved))return false;
        String token=vault.getDeepSeekUserToken();
        if(token==null||token.isEmpty()||!vault.hasFreshSessionHeaders(HEADER_MAX_AGE)){
            saveTest(false,"Missing or expired DeepSeek token/session headers. Re-open DeepSeek Web to refresh headers.");return false;
        }
        try {
            String session=createSession(token);
            String output=complete(token,session,null,"Reply with exactly OK.",null);
            if(output==null||output.trim().isEmpty())throw new IllegalStateException("Self-test returned an empty completion");
            saveTest(true,"DeepSeek Web passed its first-use self-test");return true;
        }catch(Exception e){saveTest(false,"DeepSeek Web self-test failed: "+clip(e.getMessage(),300)+". Re-open DeepSeek Web to refresh headers.");return false;}
    }
    public synchronized void markUnavailable(String message){saveTest(false,(message==null?"DeepSeek Web unavailable":message)+". Re-open DeepSeek Web to refresh headers.");}
    private void saveTest(boolean ok,String message) {
        String at=vault.getSessionHeadersUpdatedAt();
        state.edit().putString("state",ok?"passed":"failed").putString("message",message)
                .putString("tested_headers_at",at==null?"":at)
                .putString("tested_token_at",vault.getUpdatedAt()==null?"":vault.getUpdatedAt())
                .putString("tested_at",java.time.Instant.now().toString()).apply();
    }
    public synchronized String createSession(String token)throws Exception {
        try {
            Request req=new Request.Builder().url(BASE+"/chat_session/create").headers(headers(token))
                    .post(RequestBody.create(new JSONObject().toString(),JSON)).build();
            try(Response response=execute(req)) {
                String raw=response.body()==null?"":response.body().string();
                if(!response.isSuccessful())throw new IllegalStateException("create session HTTP "+response.code()+": "+clip(raw,350));
                JSONObject obj=new JSONObject(raw),data=obj.optJSONObject("data"),biz=data==null?null:data.optJSONObject("biz_data");
                String id=biz==null?"":biz.optString("id","");
                if(id.isEmpty()&&data!=null){JSONObject session=data.optJSONObject("chat_session");if(session!=null)id=session.optString("id","");}
                if(id.isEmpty())throw new IllegalStateException("No session id in create-session response");
                return id;
            }
        } finally {currentCall.set(null);}
    }
    public synchronized String complete(String token,String sessionId,String parentMessageId,String prompt,java.util.function.Consumer<String> onDelta)throws Exception {
        try {
            String pow=fetchPow(token);
            JSONObject body=new JSONObject().put("chat_session_id",sessionId)
                    .put("parent_message_id",parentMessageId==null?JSONObject.NULL:parentMessageId)
                    .put("model","deepseek-chat").put("prompt",prompt).put("ref_file_ids",new JSONArray())
                    .put("thinking_enabled",false).put("search_enabled",false);
            Request req=new Request.Builder().url(BASE+"/chat/completion").headers(headers(token))
                    .header("x-ds-pow-response",pow).post(RequestBody.create(body.toString(),JSON)).build();
            StringBuilder output=new StringBuilder();
            try(Response response=execute(req)) {
                if(!response.isSuccessful()){String raw=response.body()==null?"":response.body().string();throw new IllegalStateException("DeepSeek completion HTTP "+response.code()+": "+clip(raw,500));}
                if(response.body()==null)throw new IllegalStateException("DeepSeek completion returned an empty body");
                DeepSeekStreamParser parser=new DeepSeekStreamParser(chunk->{output.append(chunk);if(onDelta!=null)onDelta.accept(chunk);});
                BufferedReader reader=new BufferedReader(new InputStreamReader(response.body().byteStream(),StandardCharsets.UTF_8));
                String line;while((line=reader.readLine())!=null){if(Thread.currentThread().isInterrupted())throw new InterruptedException("Agent stopped");parser.line(line);}
                lastResponseMessageId=parser.responseId();
                return output.toString();
            }
        } finally {currentCall.set(null);}
    }
    private String fetchPow(String token)throws Exception {
        try {
            JSONObject body=new JSONObject().put("target_path","/api/v0/chat/completion");
            Request req=new Request.Builder().url(BASE+"/chat/create_pow_challenge").headers(headers(token)).post(RequestBody.create(body.toString(),JSON)).build();
            try(Response response=execute(req)) {
                String raw=response.body()==null?"":response.body().string();
                if(!response.isSuccessful())throw new IllegalStateException("PoW challenge HTTP "+response.code()+": "+clip(raw,350));
                JSONObject root=new JSONObject(raw),data=root.optJSONObject("data"),biz=data==null?null:data.optJSONObject("biz_data");
                if(biz==null)throw new IllegalStateException("PoW challenge payload is missing");
                Object challengeValue=biz.opt("challenge");
                JSONObject challenge;
                if(challengeValue instanceof JSONObject) challenge=(JSONObject)challengeValue;
                else if(challengeValue instanceof String) challenge=new JSONObject((String)challengeValue);
                else throw new IllegalStateException("PoW challenge payload is missing or malformed");
                challenge.put("target_path","/api/v0/chat/completion");
                return DeepSeekHashV1.solveHeader(challenge);
            }
        } finally {currentCall.set(null);}
    }
    private Headers headers(String token) {
        Headers.Builder b=new Headers.Builder().add("Authorization","Bearer "+token).add("Content-Type","application/json")
                .add("Accept","application/json, text/event-stream").add("Origin","https://chat.deepseek.com")
                .add("Referer","https://chat.deepseek.com/")
                .add("User-Agent","Mozilla/5.0 (Linux; Android 11; Mobile) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36");
        JSONObject captured=vault.getSessionHeaders();Iterator<String> keys=captured.keys();
        while(keys.hasNext()) {
            String key=keys.next(),value=captured.optString(key,"");if(value.isEmpty())continue;
            String lower=key.toLowerCase(Locale.ROOT);
            if(lower.equals("authorization")||lower.equals("host")||lower.equals("content-length")||lower.equals("connection")||
               lower.equals("origin")||lower.equals("referer")||lower.equals("content-type")||lower.equals("x-ds-pow-response"))continue;
            try{b.set(key,value);}catch(Exception ignored){}
        }
        String cookie=captured.optString("Cookie",captured.optString("cookie",""));
        if(cookie.isEmpty())cookie=CookieManager.getInstance().getCookie("https://chat.deepseek.com/");
        if(cookie!=null&&!cookie.isEmpty())b.set("Cookie",cookie);
        return b.build();
    }
    private Response execute(Request request)throws Exception {
        Call call=http.newCall(request);currentCall.set(call);return call.execute();
    }
    private static boolean same(String a,String b){return (a==null?"":a).equals(b==null?"":b);}
    private static String clip(String s,int max){if(s==null)return "";return s.length()>max?s.substring(0,max):s;}
}