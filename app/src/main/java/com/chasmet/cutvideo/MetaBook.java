package com.chasmet.cutvideo;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/** App-owned metadata. Uses the same JSON project format as Sync 30 Meta Studio. */
final class MetaBook {
    static final int MAX_BYTES=2_000_000;
    static final String[] SHARE_KEYS={"youtubeQG","youtubeCHK","instagram","tiktok"};
    static final String[] SHARE_LABELS={"YouTube QG","YouTube CHK Noir Shadow","Instagram","TikTok"};
    static final String[] PLATFORMS={"YouTube","TikTok","Instagram","Facebook","X"};
    record Entry(String id, String platform, String title, String description, String tags,
                 String date, String status, JSONObject shared) {
        String text() {
            List<String> bits=new ArrayList<>();
            for(String part:java.util.Arrays.asList(title,description,tags)) if(!part.trim().isEmpty()) bits.add(part.trim());
            return String.join(description.trim().isEmpty()?" ":"\n",bits);
        }
        boolean validated() { return !"à préparer".equals(status); }
        Entry validation(boolean checked) {
            return new Entry(id,platform,title,description,tags,date,
                    checked ? (validated()?status:"validé") : "à préparer",shared);
        }
        Entry shared(String key,boolean checked,String time) throws JSONException {
            if(!java.util.Arrays.asList(SHARE_KEYS).contains(key))throw new JSONException("Compte inconnu");
            JSONObject copy=new JSONObject(shared.toString());
            if(checked){if(!copy.has(key))copy.put(key,time);}else copy.remove(key);
            return new Entry(id,platform,title,description,tags,date,status,copy);
        }
    }
    record Folder(String id, String name, String topic, int limit, List<Entry> items) {}
    final List<Folder> folders=new ArrayList<>();
    static String uid(){return UUID.randomUUID().toString();}
    static int count(String text){return text.codePointCount(0,text.length());}
    static boolean dateValid(String stamp){
        if(stamp.isEmpty())return true;
        if(!stamp.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}"))return false;
        try{LocalDateTime.parse(stamp);return true;}catch(Exception ex){return false;}
    }
    private static String value(JSONObject obj,String key,int max) throws JSONException {
        Object v=obj.opt(key);
        if(!(v instanceof String text)||count(text)>max)throw new JSONException("Champ invalide : "+key);
        return text;
    }
    private static String identifier(JSONObject obj) throws JSONException {
        String id=value(obj,"id",100);
        if(!id.matches("[A-Za-z0-9_-]+"))throw new JSONException("Identifiant invalide");
        return id;
    }
    static MetaBook read(String json) throws JSONException {
        if(json.getBytes(StandardCharsets.UTF_8).length>MAX_BYTES)throw new JSONException("Fichier trop volumineux");
        JSONObject data=new JSONObject(json);
        if(data.optInt("version",0)!=1)throw new JSONException("Format de sauvegarde inconnu");
        MetaBook out=new MetaBook(); Set<String> ids=new HashSet<>();
        JSONArray projects=data.getJSONArray("projects");
        if(projects.length()>200)throw new JSONException("Trop de dossiers");
        for(int p=0;p<projects.length();p++){
            JSONObject row=projects.getJSONObject(p);
            String id=identifier(row), name=value(row,"name",160).trim(), topic=value(row,"topic",4000);
            if(name.isEmpty()||!ids.add(id))throw new JSONException("Dossier invalide ou dupliqué");
            int limit=row.getInt("limit");
            if(limit<1||limit>10000)throw new JSONException("Limite invalide");
            JSONArray entries=row.getJSONArray("items");
            if(entries.length()>500)throw new JSONException("Trop de métas dans un dossier");
            List<Entry> items=new ArrayList<>();Set<String> entryIds=new HashSet<>();
            for(int i=0;i<entries.length();i++){
                JSONObject m=entries.getJSONObject(i);
                String mid=identifier(m),date=value(m,"date",16),platform=value(m,"platform",40),status=value(m,"status",30);
                if(!entryIds.add(mid)||!dateValid(date)||!java.util.Arrays.asList(PLATFORMS).contains(platform)
                   ||!java.util.Arrays.asList("à préparer","validé","programmé","publié").contains(status)
                   ||("programmé".equals(status)&&date.isEmpty()))throw new JSONException("Méta invalide");
                JSONObject flags=new JSONObject(), original=m.optJSONObject("shared");
                if(original!=null)for(String key:SHARE_KEYS){
                    String flag=original.optString(key,"");
                    try{ if(!flag.isEmpty()){java.time.Instant.parse(flag);flags.put(key,flag);} }catch(Exception ignored){}
                }
                items.add(new Entry(mid,platform,value(m,"title",20000),value(m,"description",20000),value(m,"tags",20000),date,status,flags));
            }
            out.folders.add(new Folder(id,name,topic,limit,items));
        }
        return out;
    }
    static MetaBook readRemote(String text) throws Exception {
        MetaBook fine=read(text);
        if(fine.folders.isEmpty()||fine.folders.size()>8)throw new IllegalArgumentException();
        for(MetaBook.Folder folder:fine.folders){
            if(folder.limit()!=100||folder.items().isEmpty()||folder.items().size()>50)throw new IllegalArgumentException();
            for(MetaBook.Entry e:folder.items())if(e.validated()||e.shared().length()!=0||e.text().isEmpty()||MetaBook.count(e.text())>100)
                throw new IllegalArgumentException();
        }
        return fine;
    }
    String json() throws JSONException {
        JSONArray projects=new JSONArray();
        for(Folder f:folders){
            JSONArray items=new JSONArray();
            for(Entry e:f.items)items.put(new JSONObject().put("id",e.id).put("platform",e.platform).put("title",e.title)
                .put("description",e.description).put("tags",e.tags).put("date",e.date).put("status",e.status).put("shared",e.shared));
            projects.put(new JSONObject().put("id",f.id).put("name",f.name).put("topic",f.topic).put("limit",f.limit).put("items",items));
        }
        return new JSONObject().put("version",1).put("projects",projects).toString();
    }
    Folder find(String id){for(Folder f:folders)if(f.id.equals(id))return f;return null;}
    private static boolean sameName(String a,String b){
        return a.trim().toLowerCase(Locale.ROOT).equals(b.trim().toLowerCase(Locale.ROOT));
    }
    /** Reimport never replaces local text or existing statuses with an older draft. */
    void merge(MetaBook incoming) throws JSONException {
        for(Folder src:incoming.folders){
            Folder dest=find(src.id);
            if(dest==null)for(Folder possible:folders)if(sameName(possible.name,src.name)){dest=possible;break;}
            if(dest==null){folders.add(src);continue;}
            for(Entry e:src.items){
                int index=-1;
                for(int i=0;i<dest.items.size();i++){
                    Entry item=dest.items.get(i);
                    if(item.id.equals(e.id)||(item.date.equals(e.date)&&item.platform.equals(e.platform)&&item.text().equals(e.text()))){index=i;break;}
                }
                if(index==-1){dest.items.add(e);continue;}
                Entry local=dest.items.get(index);
                // A differing text with the same stable ID is a revision; retain both copies instead of claiming validation for changed text.
                if(!local.text().equals(e.text())||!local.date.equals(e.date)||!local.platform.equals(e.platform)){
                    boolean present=false;
                    for(Entry item:dest.items)if(item.text().equals(e.text())&&item.date.equals(e.date)&&item.platform.equals(e.platform)){present=true;break;}
                    if(!present)dest.items.add(new Entry(uid(),e.platform,e.title,e.description,e.tags,e.date,e.status,e.shared));
                }
                // A matching existing entry retains its local checks, including explicit unchecks.
            }
        }
    }
}
