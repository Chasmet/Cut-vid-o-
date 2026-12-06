package com.chasmet.cutvideo;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;

final class MetaInbox {
    static final Object BOOK_LOCK = new Object();
    static final String BOOK_STORE = "cutvideo_meta_book", BOOK_KEY = "book_v1";
    private static final String URL_BASE="https://cut-video-chatgpt-mcp.onrender.com/api/meta-inbox/";
    private static final String PAIR_STORE="cutvideo_meta_inbox_v1";
    private static final String TICKET="ticket";
    private static final ExecutorService IO=Executors.newSingleThreadExecutor();
    private static final Handler MAIN=new Handler(Looper.getMainLooper());
    private static final AtomicBoolean READING=new AtomicBoolean();
    private MetaInbox(){}
    interface Listener {void result(String code,String error);}
    static SharedPreferences book(Context c){return c.getSharedPreferences(BOOK_STORE,Context.MODE_PRIVATE);}
    private static SharedPreferences prefs(Context c){return c.getSharedPreferences(PAIR_STORE,Context.MODE_PRIVATE);}
    private static JSONObject ticket(Context c){
        try{
            JSONObject t=new JSONObject(prefs(c).getString(TICKET,""));
            return t.getLong("expires")>System.currentTimeMillis()?t:null;
        }catch(Exception ex){return null;}
    }
    static void enable(Context c,Listener listener){
        Context app=c.getApplicationContext();
        IO.execute(()->{
            try{
                JSONObject current=ticket(app);
                if(current!=null){String code=current.getString("code");MAIN.post(()->listener.result(code,null));return;}
                String bearer=app.getSharedPreferences("cut_video_chatgpt_sync",Context.MODE_PRIVATE).getString("device_token","");
                if(bearer==null||bearer.trim().isEmpty()){MAIN.post(()->listener.result(null,"Ouvre d’abord Assistant ChatGPT pour connecter Cut Vidéo."));return;}
                JSONObject answer=post("open",bearer,new JSONObject());
                String code=answer.getString("code"),secret=answer.getString("secret");
                int expiry=answer.getInt("ttl_seconds");
                if(!code.matches("[A-Za-z0-9_-]{22}")||!secret.matches("[A-Za-z0-9_-]{43}")||expiry<=0||expiry>600)
                    throw new IllegalStateException();
                JSONObject paired=new JSONObject().put("code",code).put("secret",secret).put("expires",System.currentTimeMillis()+expiry*1000L);
                if(!prefs(app).edit().putString(TICKET,paired.toString()).commit())throw new IllegalStateException();
                MAIN.post(()->listener.result(code,null));
            }catch(Exception ex){MAIN.post(()->listener.result(null,"Impossible d’ouvrir la réception. Vérifie la connexion et réessaie."));}
        });
    }
    static void pollAsync(Context c) {
        Context app=c.getApplicationContext();
        if(ticket(app)==null||!READING.compareAndSet(false,true))return;
        IO.execute(()->{
            try{
                JSONObject current=ticket(app);if(current==null)return;
                String code=current.getString("code"),secret=current.getString("secret");
                JSONObject request=new JSONObject().put("code",code);
                JSONObject answer=post("take",secret,request);
                if("applied".equals(answer.optString("status"))){
                    prefs(app).edit().remove(TICKET).apply();return;
                }
                if(!"queued".equals(answer.optString("status")))return;
                MetaBook incoming=MetaBook.readRemote(answer.getJSONObject("pack").toString());
                synchronized (BOOK_LOCK) {
                    SharedPreferences data=book(app);String raw=data.getString(BOOK_KEY,null);
                    MetaBook target=raw==null?new MetaBook():MetaBook.read(raw);
                    target.merge(incoming);
                    String stored=target.json();MetaBook.read(stored);
                    // Confirm only after a checked local write. A retried lot is merged idempotently.
                    if(!data.edit().putString(BOOK_KEY,stored).commit())return;
                }
                if("applied".equals(post("ack",secret,request).optString("status")))
                    prefs(app).edit().remove(TICKET).apply();
            }catch(Exception ignored){/* no local failure is acknowledged as success */}finally{READING.set(false);}
        });
    }
    private static JSONObject post(String endpoint,String secret,JSONObject body) throws Exception {
        HttpURLConnection conn=(HttpURLConnection)new URL(URL_BASE+endpoint).openConnection();
        try{
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(8000);conn.setReadTimeout(10000);conn.setRequestMethod("POST");
            conn.setRequestProperty("Authorization","Bearer "+secret);
            conn.setRequestProperty("Content-Type","application/json");
            conn.setDoOutput(true);
            try(var out=conn.getOutputStream()){out.write(body.toString().getBytes(StandardCharsets.UTF_8));}
            if(conn.getResponseCode()!=200)throw new IllegalStateException("Réception indisponible");
            try(InputStream in=conn.getInputStream()){
                ByteArrayOutputStream out=new ByteArrayOutputStream();byte[] buffer=new byte[4096];int read;
                while((read=in.read(buffer))!=-1){if(out.size()+read>70_000)throw new IllegalStateException();out.write(buffer,0,read);}
                return new JSONObject(out.toString(StandardCharsets.UTF_8.name()));
            }
        }finally{conn.disconnect();}
    }
}
